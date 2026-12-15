package com.kadaliao.kaixinguo.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.openhongguo.DanmakuOptions
import dev.openhongguo.Episode
import dev.openhongguo.Playback
import dev.openhongguo.PlaybackResult
import dev.openhongguo.Stream
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException

/** What the video is doing, as the player hears it. */
enum class TimeControl { PAUSED, WAITING, PLAYING }

/** VideoListener hears what the video does. */
interface VideoListener {
    fun statusChanged()

    /** The episode played to its end. */
    fun ended()

    /** The episode can't go on; `message` says why, in the viewer's words. */
    fun failed(message: String)

    /** The episode's picture, as width over height, once the video knows it. */
    fun aspectChanged(aspect: Float)
}

/** VideoItem is an episode as the video plays it, with what the lock screen shows. */
class VideoItem(
    val uri: String,
    val episodeId: String,
    val title: String,
    val subtitle: String,
    val artwork: ByteArray?,
    val artworkUri: String,
)

/**
 * Video is what shows the episodes: ExoPlayer in the app, a fake in the
 * tests. It belongs to the main thread.
 */
interface Video {
    val hasItem: Boolean

    /** Seconds into the episode; NaN without one. */
    val position: Double

    /** The episode's length in seconds; NaN until known. */
    val duration: Double

    /** Whether it plays, or waits to, rather than being paused. */
    val wantsToPlay: Boolean
    val status: TimeControl

    /** The speed it plays at, now and for the episodes after. */
    var speed: Float
    var listener: VideoListener?

    fun load(item: VideoItem, start: Double)
    fun clear()
    fun play()
    fun pause()
    fun seek(seconds: Double)

    /**
     * How far the sound is turned up past the system's loudest, from 1 to
     * [Player.BOOST_LIMIT]; 1 plays it as loud as the system does.
     */
    var boost: Float

    /** Whether the episode plays somewhere else, as on a television it was cast to, so leaving the app leaves it playing. */
    val remote: Boolean get() = false
}

/** Streams makes an episode's file on the CDN playable, decrypting it with its key, and returns its URI. */
fun interface Streams {
    fun register(sources: List<String>, key: ByteArray?): String

    /**
     * Registers the file like [register], and reads its first `bytes`
     * ahead in the background, decrypted, so that it starts at once when
     * it plays. A read ahead that fails leaves the file to try again as it
     * plays.
     */
    fun preload(sources: List<String>, key: ByteArray?, bytes: Long): String = register(sources, key)

    /** Whether the URI still plays: only the last few files are kept. */
    fun has(uri: String): Boolean = true

    /** Lets the file go, and what was read ahead of it. */
    fun drop(uri: String) {}
}

sealed interface PlayerState {
    data object Idle : PlayerState
    data object Resolving : PlayerState // finding the episode's file
    data object Buffering : PlayerState // the video loads
    data object Playing : PlayerState
    data class Failed(val message: String) : PlayerState
}

/** What a press and hold on the video has done to its speed. */
enum class DoubleSpeed {
    OFF,
    HELD, // until the finger lifts
    LOCKED, // until the viewer turns it off
}

/** When playback stops by itself: never, at the end of the episode playing, or some minutes from now. */
sealed interface Sleep {
    data object Off : Sleep
    data object EndOfEpisode : Sleep
    data class Minutes(val minutes: Int) : Sleep
}

/** Player is the episode the player shows, and the video that plays it. It belongs to the main thread. */
class Player internal constructor(
    private val app: AppModel,
    val video: Video,
    private val streams: Streams,
) {
    companion object {
        /** Presets in display order. The independent danmaku slider keeps its original steps. */
        val speeds = listOf(3f, 2.5f, 2f, 1.75f, 1.6f, 1.5f, 1.4f, 1.3f, 1.25f, 1.2f, 1.1f, 1f, 0.75f, 0.5f)
        val danmakuSpeeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
        val speedRange = 0.25f..4f
        private val ratePattern = Regex("""(?:[0-9](?:\.[0-9]{1,2})?|\.[0-9]{1,2})""")

        fun customSpeed(text: String): Float? {
            val decimal = text.trim().replace(',', '.').replace('，', '.').replace('。', '.').replace('．', '.')
            if (!ratePattern.matches(decimal)) return null
            return decimal.toFloatOrNull()?.takeIf { it in speedRange }
        }

        /** The speed a press and hold on the video plays at. */
        const val DOUBLE_RATE = 2f

        /** The most the sound goes past the system's loudest, as a gain. */
        const val BOOST_LIMIT = 1.5f

        /**
         * How long an episode plays before the next one's start is read
         * ahead, in ticks of 3 seconds; and how much of it, in seconds of
         * video.
         */
        const val PRELOAD_AFTER = 3
        const val PRELOAD_SECONDS = 20
        private const val BROWSE_BACK_WINDOW_MS = 1_500L
    }

    var seriesID by mutableStateOf<String?>(null)
        private set
    var number by mutableIntStateOf(0)
        private set
    var state by mutableStateOf<PlayerState>(PlayerState.Idle)
        private set

    /** Whether the player's screen shows. */
    var isPresented by mutableStateOf(false)

    /** Whether picture in picture shows the video, so leaving the screen keeps it playing. */
    var inPictureInPicture by mutableStateOf(false)

    /**
     * Whether the video is paused, rather than playing or waiting to. The
     * video only tells of changes, so this starts as the video does.
     */
    var paused by mutableStateOf(video.status == TimeControl.PAUSED)
        private set

    /**
     * The speed the viewer chose, from the speed menu or by locking double
     * speed on; the episodes after play at it too.
     */
    var speed by mutableFloatStateOf(1f)
        private set
    var doubleSpeed by mutableStateOf(DoubleSpeed.OFF)
        private set

    /** The speed before double speed, which it goes back to. */
    var baseRate by mutableFloatStateOf(1f)
        private set

    /** A hold must never slow down a custom rate above the usual 2x boost. */
    val holdRate: Float get() = if (speed > DOUBLE_RATE) speedRange.endInclusive else DOUBLE_RATE

    /** The definitions the episode comes in, as lines, best first: 1080, 720, …; and the one playing. */
    var qualities by mutableStateOf(emptyList<Int>())
        private set
    var quality by mutableIntStateOf(0)
        private set

    /** The definition the viewer picked, which later episodes keep to as near as they can; null for the best. */
    var preferredQuality by mutableStateOf<Int?>(null)
        private set
    var sleep by mutableStateOf<Sleep>(Sleep.Off)
        private set

    /** When a sleep in minutes pauses the video. */
    var sleepAt by mutableStateOf<Instant?>(null)
        private set

    /** Whether the episode's picture is wider than it is tall: from its stream at first, then from the video itself. */
    var wide by mutableStateOf(false)
        private set

    /** Whether the viewer has left the app, the episode paused until they come back. */
    var away by mutableStateOf(false)
        private set
    private var playOnReturn by mutableStateOf(false) // it played as they left
    private var startPaused by mutableStateOf(false) // the episode starting shows without playing

    /** Whether comments fly over the video: on unless the viewer turned them off. */
    var showDanmaku by mutableStateOf(true)
        private set

    /** How fast comments cross the video, relative to their normal speed on the episode's clock. */
    var danmakuSpeed by mutableFloatStateOf(1f)

    /** The comments on the episode starting or playing, as many as have come, in the order they came. */
    var danmaku by mutableStateOf(emptyList<Comment>())
        private set

    /** How far the sound is turned up past the system's loudest, from 1 to [BOOST_LIMIT]. */
    var boost by mutableFloatStateOf(video.boost)
        private set

    private var start = 0.0 // where to start, in seconds
    private var gen = 0 // tells this start from later ones
    private enum class PendingStart { NUMBER, SEASON_END }
    private var pending: PendingStart? = null
    private var episodeID = "" // the episode the video plays
    private var hasPlayed = false
    private val futures = HashMap<String, Future>()
    private var sleepJob: Job? = null
    private var ticker: Job? = null
    private var danmakuFor = "" // the episode whose comments are here, or on their way
    private var danmakuJob: Job? = null
    private var played = 0 // ticks of 3 seconds the episode has played

    /** The next episode's file, its start read ahead as this one plays. */
    private class Preloaded(val episodeID: String, val url: String, val uri: String)

    private var preloaded: Preloaded? = null

    /** Future is an episode's playback model being resolved, shared by the start of the episode and the prefetch before it. */
    private class Future {
        lateinit var result: Deferred<Result<PlaybackResult>>
        var outcome: Result<PlaybackResult>? = null
    }

    init {
        video.listener = object : VideoListener {
            override fun statusChanged() = timeControlChanged()
            override fun ended() = this@Player.ended()
            override fun failed(message: String) = itemFailed(message)
            override fun aspectChanged(aspect: Float) {
                if (episodeID.isNotEmpty()) wide = aspect > 1f
            }
        }
    }

    /** The series playing, once its page has loaded. */
    private var savedPage by mutableStateOf<SeriesPage?>(null)
    var offline by mutableStateOf(false)
        private set
    val page: SeriesPage? get() = savedPage ?: seriesID?.let { app.seriesEntry(it) }

    fun playOnline() {
        val id = seriesID ?: return
        val position = video.position.takeIf { it.isFinite() && it >= 0 } ?: start
        play(id, number, position, paused = !playing, onlineOnly = true)
    }

    fun playSaved(e: SavedEpisode) {
        endBrowse()
        val w = app.history.get(e.seriesId)?.takeIf { it.episode == e.number && !it.finished }
        play(e.seriesId, e.number, w?.position ?: 0.0, localOnly = true)
    }

    // MARK: - Starting an episode

    /**
     * Opens the player on episode n of the series, from start seconds in;
     * `paused`, it shows the episode there without playing it.
     */
    fun play(seriesID: String, n: Int, start: Double = 0.0, paused: Boolean = false, localOnly: Boolean = false,
             onlineOnly: Boolean = false, seasonEnd: Boolean = false) {
        val keepOfflineList = isPresented && savedPage?.id == seriesID
        gen++
        if (browsing && (this.seriesID != seriesID || number != n)) {
            // Keep episode gestures through season boundaries, even when that season isn't in the feed.
            swipesChangeShows = false
            if (seriesID != browseAnchor && app.seriesEntry(browseAnchor).seasons.orEmpty().none { it.seriesId == seriesID }) {
                endBrowse()
            }
        }
        if (seriesID != this.seriesID) wide = false // another series may be shot the other way
        this.seriesID = seriesID
        number = n
        this.start = start
        startPaused = paused
        away = false // one asked for while away, as from the notification, plays there
        pending = null
        state = PlayerState.Resolving
        isPresented = true
        // In picture in picture the old episode stays in the window until the next replaces it.
        stopItem(keep = inPictureInPicture)
        val normal = app.seriesEntry(seriesID)
        val entry = if (video.remote || onlineOnly) null else app.downloads.get(seriesID, n)
        val only = localOnly || keepOfflineList
        savedPage = if (entry != null && (only || normal.series == null)) offlinePage(app.downloads.completed, entry) else null
        offline = savedPage != null
        if (localOnly && entry == null) {
            state = PlayerState.Failed("请先停止投屏并检查离线有效期")
            return
        }
        val sp = savedPage ?: normal
        pending = if (seasonEnd) PendingStart.SEASON_END else PendingStart.NUMBER
        if (sp.series == null) {
            if (!sp.loading) app.loadSeries(sp)
            return
        }
        fillPending(sp)
    }

    /** Starts the episode that waited for its series, or says why it can't. */
    internal fun fillPending(sp: SeriesPage) {
        val target = pending ?: return
        if (seriesID != sp.id || state != PlayerState.Resolving) return
        if (sp.series == null) {
            // Keep the requested destination for a retry, without starting on a background refresh.
            state = PlayerState.Failed(friendly(sp.error))
            return
        }
        pending = null
        // The album's episode count can lag the actual list when starting in a later season.
        if (target == PendingStart.SEASON_END) sp.lastEpisode()?.let { number = it.number }
        startEpisode(sp)
    }

    private fun startEpisode(sp: SeriesPage) {
        val ep = sp.episode(number)
        if (ep == null) {
            state = PlayerState.Failed("没有第 $number 集")
            return
        }
        if (!ep.playable) {
            state = PlayerState.Failed("这一集需要登录才能观看")
            return
        }
        if (sp.isBook) {
            state = PlayerState.Failed("这是小说或有声书，不能播放")
            return
        }
        state = PlayerState.Resolving
        played = 0
        sp.reveal(number)
        watch(sp, 0.0, 0.0, finished = false)?.let(app.history::noteOpened)
        val saved = if (savedPage == null) null else app.downloads.get(sp.id, number)?.takeIf { !video.remote && it.episodeId == ep.id }
        if (savedPage != null && saved == null) {
            state = PlayerState.Failed("下载已移除或过期，请联网重新下载")
            return
        }
        offline = saved != null
        if (saved != null) {
            dropDanmaku()
            qualities = emptyList()
            quality = saved.quality
            try {
                state = PlayerState.Buffering
                episodeID = ep.id
                video.load(VideoItem(saved.uri, ep.id, saved.title, "离线 · 第 $number 集", app.artwork(saved.cover), ""), start)
                if (!startPaused) {
                    if (away) playOnReturn = true else video.play()
                }
            } catch (error: Exception) {
                state = PlayerState.Failed("离线视频无法打开，请重新下载")
            }
            return
        }
        loadDanmaku(sp.id, ep.id)
        val gen = gen
        val start = start
        val paused = startPaused
        val f = resolve(ep)
        app.scope.launch {
            val result = f.result.await()
            if (this@Player.gen != gen) return@launch
            try {
                val item = makeItem(result.getOrThrow(), sp, ep)
                state = PlayerState.Buffering
                episodeID = ep.id
                video.load(item, start)
                when {
                    paused -> {}
                    away -> playOnReturn = true // the viewer left while it was on its way
                    else -> video.play()
                }
                if (doubleSpeed == DoubleSpeed.HELD) video.speed = holdRate // a finger still down, from the episode before
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = PlayerState.Failed(friendly(e))
                futures.remove(ep.id) // try afresh next time
            }
        }
    }

    /** The episode's playback model, resolving it unless a prefetch did or is doing it. */
    private fun resolve(ep: Episode): Future {
        futures[ep.id]?.let { f ->
            val o = f.outcome ?: return f
            val r = o.getOrNull()
            if (r != null && !expired(r.playback)) return f
        }
        val f = Future()
        val id = ep.id
        f.result = app.scope.async {
            attempt { app.catalog.resolvePlayback(id) }.also { f.outcome = it }
        }
        futures[id] = f
        return f
    }

    /**
     * The item that plays the stream of the model nearest the definition
     * the viewer picked, decrypting it with its key.
     */
    private fun makeItem(r: PlaybackResult, sp: SeriesPage, ep: Episode): VideoItem {
        val pb = r.playback
        val (s, sources, key) = stream(r)
        val p = preloaded
        val uri = if (p != null && p.episodeID == ep.id && p.url == s.url && streams.has(p.uri)) {
            preloaded = null
            p.uri // its start read ahead as the episode before played
        } else {
            streams.register(sources, key)
        }
        debugLog { "play: ${ep.id} ${s.definition} ${s.codec} encrypted=${key != null} preloaded=${p?.uri == uri}" }
        qualities = playable(pb.streams).map(::lines).toSortedSet().sortedDescending()
        quality = lines(s)
        if (s.width > 0 && s.height > 0) wide = s.width > s.height
        val series = sp.series
        val cover = series?.coverUrl.orEmpty()
        return VideoItem(uri, ep.id, series?.title.orEmpty(), "第 ${ep.number} 集", app.artwork(cover), cover)
    }

    /**
     * The stream of the model to play, nearest the definition the viewer
     * picked: where to fetch it, and the key that decrypts it.
     */
    private fun stream(r: PlaybackResult) = playbackStream(r, preferredQuality)

    /** Lets the episode go, as another starts; `keep` leaves it on screen, paused, until the next replaces it. */
    private fun stopItem(keep: Boolean = false) {
        episodeID = "" // what the old item does no longer counts
        hasPlayed = false
        video.pause()
        if (!keep) video.clear()
    }

    // MARK: - Moving between episodes

    private var browse by mutableStateOf<Feed?>(null)
    private var browseAnchor = ""
    private var browseBackTimer by mutableStateOf<Job?>(null)
    // A slow page may arrive after the double-press window. Only an intervening action cancels it.
    private var browseBackRequest = 0
    internal val backReturnsHome: Boolean get() = browseBackTimer != null
    val browsing: Boolean get() = browse != null
    var swipesChangeShows by mutableStateOf(false)
        private set
    private val hidden get() = app.library.hiddenShows

    /** Keep the feed available even when the viewer switches to episode gestures. */
    fun browseShows(feed: Feed) {
        val first = feed.cards.firstOrNull { !hidden.has(it.id) }
        if (first == null) {
            if (feed.wantsMore) feed.loadMore()
            return
        }
        cancelBrowseBack()
        browse = feed
        playCard(feed, first)
    }

    fun endBrowse() {
        cancelBrowseBack()
        browse = null
        browseAnchor = ""
        swipesChangeShows = false
    }

    fun useShowSwipes(enabled: Boolean) {
        cancelBrowseBack()
        swipesChangeShows = browsing && enabled
    }

    internal fun cancelBrowseBack() {
        browseBackRequest++
        browseBackTimer?.cancel()
        browseBackTimer = null
    }

    /** Keep the second press available across a show change, including a suspended page fetch. */
    internal suspend fun backFromPlayback(toolbar: Boolean): String? {
        val feed = browse
        if (feed == null || backReturnsHome || (!toolbar && swipesChangeShows)) {
            leave()
            return null
        }
        if (!isPresented || away || inPictureInPicture) return null
        val request = ++browseBackRequest
        browseBackTimer = app.scope.launch {
            delay(BROWSE_BACK_WINDOW_MS)
            browseBackTimer = null
        }
        // Hiding the last visible card already started a replacement. Allow Back again to exit.
        if (seriesID == null) return null
        var next = feed.adjacent(1)
        if (next == null && feed.wantsMore) {
            val episode = gen
            feed.loadBrowsePages(episode)
            if (request != browseBackRequest || episode != gen || browse !== feed ||
                !isPresented || away || inPictureInPicture) return null
            next = feed.adjacent(1)
        }
        if (next == null) {
            return if (feed.wantsMore) "暂时无法加载下一部，请稍后再试" else "已经是最后一部了"
        }
        progress()
        playCard(feed, next)
        return null
    }

    // Keep the original order and cursor even after the current card itself has been hidden.
    private fun Feed.adjacent(direction: Int): Card? {
        val index = cards.indexOfFirst { it.id == browseAnchor }
        val range = if (direction > 0) (index + 1)..cards.lastIndex else (index - 1) downTo 0
        return range.firstOrNull { cards[it].id != seriesID && !hidden.has(cards[it].id) }?.let { cards[it] }
    }

    private fun playCard(feed: Feed, card: Card) {
        browseAnchor = card.id
        app.playSeason(card.id)
        // Only a first-episode preview starts in show mode. A saved episode is already a continuation.
        swipesChangeShows = browsing && number == 1 && seriesID == card.id
        if (!feed.wantsMore) return
        val index = feed.cards.indexOfFirst { it.id == card.id }
        val ahead = feed.cards.asSequence().drop(index + 1).filterNot { hidden.has(it.id) }.take(4)
        if (ahead.count() < 4) {
            val request = gen
            app.scope.launch { feed.loadBrowsePages(request) }
        }
    }

    /** Read ahead through fully hidden pages, bounded even if the server keeps repeating results. */
    private suspend fun Feed.loadBrowsePages(request: Int) {
        repeat(3) {
            if (!wantsMore || gen != request || browse !== this || !isPresented) return
            val before = cards.size
            awaitMore()
            if (cards.size <= before || error != null || adjacent(1) != null) return
        }
    }

    fun canSwipe(direction: Int): Boolean {
        val feed = browse?.takeIf { swipesChangeShows } ?: return if (direction > 0) hasNext else hasPrevious
        return feed.adjacent(direction) != null
    }

    fun swipe(direction: Int) {
        val feed = browse?.takeIf { swipesChangeShows } ?: return step(direction)
        cancelBrowseBack()
        val pick = feed.adjacent(direction)
        if (pick != null) playCard(feed, pick)
        else if (direction > 0 && feed.wantsMore) feed.loadMore()
    }

    /** The confirmation belongs to the original show, even if playback moved while it was open. */
    internal fun hideFromBrowse(id: String, allSeasons: Boolean, reason: String): Boolean {
        val feed = browse ?: return false
        if (!isPresented || seriesID != id || hidden.has(id)) return false
        val current = page?.series?.let(Card::of) ?: feed.cards.firstOrNull { it.id == id } ?: return false
        val seasons = page?.seasons.orEmpty()
        val note = reason.trim().take(240)
        val excluded = buildList {
            add(HiddenShow(id, current.title, note))
            if (allSeasons && seasons.any { it.seriesId == id }) {
                for (season in seasons) {
                    add(HiddenShow(season.seriesId, season.title.ifBlank { current.title + " · " + seasonLabel(season) }, note))
                }
            }
        }
        hidden.hide(excluded)
        advanceInBrowse(feed)
        return true
    }

    private fun advanceInBrowse(feed: Feed) {
        feed.adjacent(1)?.let { return playCard(feed, it) }
        // At the end of a page, stop the excluded item while awaiting new recommendations.
        // Leaving, selecting an episode or swiping away invalidates this pending move.
        val request = ++gen
        pending = null
        stopItem()
        // A session saved during this wait must not reopen the rejected show.
        seriesID = null
        savedPage = null
        state = PlayerState.Resolving
        app.scope.launch {
            feed.loadBrowsePages(request)
            if (gen != request || !isPresented) return@launch
            val pick = feed.adjacent(1) ?: feed.adjacent(-1)
            if (browse !== feed || pick == null || away) leave() else playCard(feed, pick)
        }
    }

    private fun adjacentEpisode(direction: Int): Pair<String, Int>? {
        val sp = page ?: return null
        val target = if (direction > 0) app.following(sp, number) else app.preceding(sp, number)
        return target?.takeUnless { browsing && hidden.has(it.first) }
    }

    fun step(d: Int) {
        if (d == 0) return
        cancelBrowseBack()
        val (id, n) = adjacentEpisode(d) ?: return
        // Resolve the actual last episode instead of a completed season's resume point.
        play(id, n, seasonEnd = d < 0 && id != seriesID)
    }

    val hasNext: Boolean get() = adjacentEpisode(1) != null
    val hasPrevious: Boolean get() = adjacentEpisode(-1) != null

    // MARK: - Pausing and speed

    /** Pauses the video, or plays it on; from the start again if it had ended. */
    fun togglePause() {
        if (!video.hasItem) return
        if (video.wantsToPlay && video.status != TimeControl.PAUSED) {
            video.pause()
            return
        }
        val d = video.duration
        if (d.isFinite() && video.position >= d - 0.5) video.seek(0.0)
        video.play()
    }

    /**
     * What a TV remote's OK does to the video: tries the episode again after
     * a failure, as the remote can't easily reach the button that says so,
     * and otherwise pauses it or plays it on.
     */
    fun ok() {
        if (state is PlayerState.Failed) retry() else togglePause()
    }

    /** Moves d seconds on through the episode, or back when d is negative. */
    fun skip(d: Double) {
        if (!video.hasItem) return
        var t = maxOf(0.0, video.position + d)
        val end = video.duration
        if (end.isFinite()) t = minOf(t, maxOf(0.0, end - 1))
        video.seek(t)
    }

    /** Plays at r from now on, for the episodes after too. */
    fun chooseSpeed(r: Float) {
        if (r !in speedRange) return
        doubleSpeed = DoubleSpeed.OFF
        speed = r
        video.speed = r
    }

    /** Plays the episode on in the definition nearest q, and the episodes after in it too. */
    fun chooseQuality(q: Int) {
        preferredQuality = q
        val id = seriesID ?: return
        if (q == quality || !(state == PlayerState.Playing || state == PlayerState.Buffering)) return
        val t = video.position
        play(id, number, if (t.isFinite()) t else 0.0)
    }

    fun chooseSleep(s: Sleep) {
        sleep = s
        sleepJob?.cancel()
        sleepJob = null
        sleepAt = null
        val m = (s as? Sleep.Minutes)?.minutes ?: return
        sleepAt = Instant.now().plusSeconds(m * 60L)
        sleepJob = app.scope.launch {
            delay(m * 60_000L)
            video.pause()
            sleep = Sleep.Off
            sleepAt = null
        }
    }

    /** Tries the episode again, afresh, from where the viewer got to. */
    fun retry() {
        val id = seriesID ?: return
        if (pending == PendingStart.SEASON_END) {
            play(id, number, seasonEnd = true)
            return
        }
        var from = start
        val w = app.history.get(id)
        if (w != null && w.episode == number && !w.finished) from = maxOf(from, w.position - 3)
        play(id, number, from)
    }

    /**
     * Pauses, as the viewer leaves the player, unless picture in picture
     * goes on showing it. An episode still on its way won't start.
     */
    fun leave() {
        endBrowse()
        isPresented = false
        if (inPictureInPicture) return
        video.pause()
        if (state == PlayerState.Resolving) {
            gen++
            pending = null
            state = PlayerState.Idle
        }
    }

    // MARK: - Leaving the app

    /**
     * Whether the episode plays, or is on its way to, rather than paused:
     * what the viewer coming back to the app, or the next launch, goes on with.
     */
    val playing: Boolean
        get() = when {
            away -> playOnReturn
            state == PlayerState.Resolving -> !startPaused
            state == PlayerState.Buffering || state == PlayerState.Playing -> !paused
            else -> false
        }

    /**
     * Pauses the episode as the viewer leaves the app, noting where they got
     * to and whether it played, so that coming back plays it on. Cast to a
     * television, it plays on there.
     */
    fun leaveApp() {
        cancelBrowseBack()
        if (!isPresented || away || video.remote) return
        playOnReturn = playing
        away = true
        video.pause()
        progress()
    }

    /** Plays the episode on as the viewer comes back to the app, if it played as they left. */
    fun returnToApp() {
        if (!away) return
        val play = playOnReturn
        away = false
        playOnReturn = false
        if (play && isPresented && video.hasItem && (state == PlayerState.Buffering || state == PlayerState.Playing)) video.play()
    }

    // MARK: - Double speed while held

    /** Starts a press and hold on the video: double speed until it ends, unless double speed is locked on already. */
    fun beginHold() {
        if (speed == holdRate) { // locked here, or picked from the speed menu
            doubleSpeed = DoubleSpeed.LOCKED
            return
        }
        doubleSpeed = DoubleSpeed.HELD
        baseRate = speed
        video.speed = holdRate
        video.play()
    }

    /**
     * Ends a press and hold. A swipe during it flips the lock: down while
     * held locks double speed on, for the episodes after too; up while
     * locked goes back to the speed before.
     */
    fun endHold(swiped: Boolean) {
        when {
            doubleSpeed == DoubleSpeed.HELD && swiped -> {
                chooseSpeed(holdRate)
                doubleSpeed = DoubleSpeed.LOCKED
            }
            (doubleSpeed == DoubleSpeed.HELD && !swiped) || (doubleSpeed == DoubleSpeed.LOCKED && swiped) -> {
                chooseSpeed(baseRate)
            }
        }
    }

    // MARK: - Comments over the video

    /** Shows the comments over the video, the episode's own, or hides them; the episodes after follow suit. */
    fun chooseDanmaku(on: Boolean) {
        showDanmaku = on
        if (!on) {
            dropDanmaku()
            return
        }
        val sp = page ?: return
        sp.episode(number)?.let { loadDanmaku(sp.id, it.id) }
    }

    /**
     * Fetches the episode's comments unless they are here or on their way;
     * another episode's go. They come a stretch of the episode at a time,
     * and a stretch may have none with more to come after. A failure leaves
     * those that came, and the episode's next start tries afresh.
     */
    private fun loadDanmaku(seriesID: String, episode: String) {
        if (offline || !showDanmaku || episode == danmakuFor) return
        dropDanmaku()
        danmakuFor = episode
        danmakuJob = app.scope.launch {
            val seen = HashSet<String>()
            var cursor: String? = null
            repeat(100) { // short of a server that never says it is done
                val r = attempt { app.catalog.listDanmaku(seriesID, episode, DanmakuOptions(cursor = cursor)) }.getOrElse {
                    debugLog { "danmaku: $episode: $it" }
                    danmakuFor = ""
                    return@launch
                }
                val got = r.items.filter { seen.add(it.id) }.mapNotNull(::comment)
                if (got.isNotEmpty()) danmaku = danmaku + got
                val next = r.cursor
                if (!r.hasMore || next.isNullOrEmpty() || next == cursor) return@launch
                cursor = next
            }
        }
    }

    private fun dropDanmaku() {
        danmakuJob?.cancel()
        danmakuJob = null
        danmakuFor = ""
        danmaku = emptyList()
    }

    // MARK: - What the video does

    private fun timeControlChanged() {
        val status = video.status
        paused = status == TimeControl.PAUSED
        if (away && status != TimeControl.PAUSED) {
            // Played from the notification or a headset: the viewer has it in hand from there.
            away = false
            playOnReturn = false
        }
        tick(status == TimeControl.PLAYING)
        if (episodeID.isEmpty()) return
        val sp = page ?: return
        when (status) {
            TimeControl.PLAYING -> if (state != PlayerState.Playing) {
                state = PlayerState.Playing
                hasPlayed = true
                prefetch(sp)
            }
            TimeControl.WAITING -> if (state == PlayerState.Playing) state = PlayerState.Buffering
            TimeControl.PAUSED -> progress()
        }
    }

    /**
     * Records where the viewer is every 3 seconds while the video plays,
     * and once the episode has played a while, reads the start of the next
     * one ahead.
     */
    private fun tick(on: Boolean) {
        if (!on) {
            ticker?.cancel()
            ticker = null
            return
        }
        if (ticker != null) return
        ticker = app.scope.launch {
            while (isActive) {
                delay(3000)
                progress()
                if (state == PlayerState.Playing && video.status == TimeControl.PLAYING && ++played >= PRELOAD_AFTER) preloadNext()
            }
        }
    }

    /**
     * Reads the start of the episode after this one ahead, decrypted, so
     * that it starts at once: the next season's first only once its page
     * has loaded. Its playback model is the one the prefetch resolved; still
     * on its way, the next tick tries again.
     */
    private fun preloadNext() {
        if (offline) return
        val (id, n) = adjacentEpisode(1) ?: return
        val nsp = app.seriesEntry(id)
        if (nsp.series == null || nsp.isBook) return
        val ep = nsp.episode(n)?.takeIf { it.playable } ?: return
        if (preloaded?.episodeID == ep.id) return
        val r = resolve(ep).outcome?.getOrNull() ?: return
        val (s, sources, key) = runCatching { stream(r) }.getOrNull() ?: return
        preloaded?.let { streams.drop(it.uri) }
        preloaded = Preloaded(ep.id, s.url, streams.preload(sources, key, preloadBytes(s)))
        debugLog { "play: reading ${ep.id} ahead" }
    }

    // MARK: - Louder than loud

    /** Turns the sound up past the system's loudest, up to [BOOST_LIMIT]; 1 for as loud as the system plays it. */
    fun chooseBoost(b: Float) {
        video.boost = b.coerceIn(1f, BOOST_LIMIT)
        boost = video.boost
    }

    private fun itemFailed(message: String) {
        if (episodeID.isEmpty()) return
        debugLog { "player: $message" }
        state = PlayerState.Failed(message)
        futures.remove(episodeID)
    }

    /** Resolves the next episode while this one plays. */
    private fun prefetch(sp: SeriesPage) {
        if (offline) return
        val next = sp.episode(number + 1)
        if (next != null && next.playable) {
            resolve(next)
        } else {
            sp.nextSeasonAfter(number)?.takeUnless { browsing && hidden.has(it.seriesId) }
                ?.let { app.seriesPage(it.seriesId) }
        }
    }

    private fun progress() {
        if (!hasPlayed || episodeID.isEmpty() || !video.hasItem) return
        val sp = page ?: return
        val t = video.position
        if (!t.isFinite() || t <= 0) return
        val d = video.duration
        watch(sp, t, if (d.isFinite()) d else 0.0, finished = false)?.let(app.history::record)
    }

    /** On to the next episode, or the next season's first, unless the sleep timer stops here. */
    internal fun ended() {
        val sp = page ?: return
        episodeID = "" // the pause that follows the end is no progress
        val endedDuration = video.duration.takeIf { it.isFinite() && it > 0 } ?: 0.0
        watch(sp, 0.0, endedDuration, finished = true)?.let(app.history::record)
        if (sleep == Sleep.EndOfEpisode) {
            chooseSleep(Sleep.Off)
            return
        }
        if (app.library.autoplay) app.following(sp, number)?.let { (id, n) ->
            val feed = browse
            if (feed != null && hidden.has(id)) {
                if (swipesChangeShows) advanceInBrowse(feed)
            } else play(id, n)
        }
    }

    private fun watch(sp: SeriesPage, position: Double, duration: Double, finished: Boolean): Watch? {
        val s = sp.series ?: return null
        return Watch(
            seriesID = sp.id, title = s.title, cover = s.coverUrl, episode = number, position = position,
            duration = duration, total = maxOf(s.episodeCount, sp.episodes.size), finished = finished,
            watched = if (watchedEnough(position, duration, finished)) listOf(number) else emptyList(),
        )
    }
}

/**
 * The stream of a model to play: of the definitions up to q, the best, or
 * the lowest if all are above it; the best of all when q is null. Of
 * streams the same, the richest.
 */
fun pickStream(streams: List<Stream>, near: Int? = null): Stream? {
    val ok = playable(streams)
    val order = compareBy<Stream>({ lines(it) }, { it.bitrate })
    if (near == null) return ok.maxWithOrNull(order)
    return ok.filter { lines(it) <= near }.maxWithOrNull(order) ?: ok.minByOrNull { lines(it) }
}

/** The streams with somewhere to fetch them from. */
fun playable(streams: List<Stream>): List<Stream> = streams.filter { it.url.isNotBlank() }

internal fun playbackStream(r: PlaybackResult, preferredQuality: Int?): Triple<Stream, List<String>, ByteArray?> {
    val pb = r.playback
    val s = pickStream(pb.streams, preferredQuality) ?: throw AppError("这一集没有可以播放的视频")
    if (s.hls || s.dash || pb.audioUrl.isNotEmpty()) throw AppError("暂不支持这种视频格式")
    var key: ByteArray? = null
    if (pb.protected || s.protected) {
        val k = r.contentKey ?: throw (r.contentKeyError ?: AppError("无法解密这一集"))
        key = hexBytes(k.key)
        if (key.size != 16) throw AppError("无法解密这一集")
    }
    val sources = mutableListOf(s.url.trim())
    if (s.backupUrl.isNotBlank() && s.backupUrl != s.url) sources += s.backupUrl.trim()
    return Triple(s, sources, key)
}

/**
 * A stream's definition, as lines: 720 for "720p", a picture 720 wide and
 * 1280 tall included; from the short side of its picture when the label
 * doesn't say.
 */
fun lines(s: Stream): Int {
    val digits = s.definition.takeWhile { it in '0'..'9' }.toIntOrNull() ?: 0
    if (digits > 0) return digits
    val short = minOf(s.width, s.height)
    return if (short > 0) short else maxOf(s.width, s.height)
}

/**
 * Whether an episode counts as watched: played to its end, or nine tenths
 * of the way, since viewers often skip its last seconds for the next.
 */
fun watchedEnough(position: Double, duration: Double, finished: Boolean): Boolean =
    finished || (duration > 0 && position >= duration * 0.9)

/** How much of a stream's start to read ahead: some seconds of it at its bitrate, between 2 and 8 MB. */
fun preloadBytes(s: Stream): Long {
    if (s.bitrate <= 0) return 4L shl 20
    return (s.bitrate / 8 * Player.PRELOAD_SECONDS).coerceIn(2L shl 20, 8L shl 20)
}

/** Whether the model's CDN URLs expire within a minute. */
fun expired(pb: Playback): Boolean =
    pb.expiresAt > 0 && pb.expiresAt * 1000 < System.currentTimeMillis() + 60_000

fun hexBytes(s: String): ByteArray {
    val t = s.trim()
    if (t.length % 2 != 0) return ByteArray(0)
    return ByteArray(t.length / 2) { i ->
        val hi = Character.digit(t[2 * i], 16)
        val lo = Character.digit(t[2 * i + 1], 16)
        if (hi < 0 || lo < 0) return ByteArray(0)
        (hi * 16 + lo).toByte()
    }
}
