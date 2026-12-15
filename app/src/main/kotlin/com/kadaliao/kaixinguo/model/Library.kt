package com.kadaliao.kaixinguo.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI

private const val DETAIL_RETRY_MS = 300_000L
private const val INDIVIDUAL_LOOKUPS_PER_BATCH = 3
private val seriesIdPattern = Regex("[0-9]{1,30}")

/** Only read a series number. Received text never becomes a URL to fetch. */
fun shareId(text: String): String? {
    val s = text.take(4096)
    val own = Regex("""duanjuplayer://(?:series|play)/([0-9]{1,24})(?![0-9])""").find(s)
    if (own != null) return own.groupValues[1]
    for (m in Regex("""https?://[^\s《》]+""").findAll(s)) {
        val link = runCatching { URI(m.value) }.getOrNull() ?: continue
        val host = link.host?.lowercase() ?: continue
        if (listOf("novelquickapp.com", "hongguoduanju.com", "fanqienovel.com").none { host == it || host.endsWith("." + it) }) continue
        val match = Regex("""(?:^|&)(?:series_id|seriesId|book_id|bookId)=([0-9]{1,24})(?:&|$)""").find(link.query.orEmpty())
        if (match != null) return match.groupValues[1]
    }
    return null
}

data class CollectionBackup(
    val watches: List<Watch>, val favorites: List<Fav>, val likes: List<Fav>, val following: List<Fav>,
) {
    val size get() = watches.size + favorites.size + likes.size + following.size
    fun encode(): String = JSONObject()
        .put("format", "duanju-mobile-v1")
        .put("history", JSONArray(watches.map { it.toJson() }))
        .put("favorites", JSONArray(favorites.map { it.toJson() }))
        .put("likes", JSONArray(likes.map { it.toJson() }))
        .put("following", JSONArray(following.map { it.toJson() })).toString()

    companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
        private val numericId = Regex("[0-9]{1,24}")

        fun decode(text: String): CollectionBackup {
            require(text.length <= MAX_BYTES)
            val o = JSONObject(text)
            require(o.getString("format") == "duanju-mobile-v1")
            fun rows(key: String): List<JSONObject> {
                val rows = o.getJSONArray(key)
                require(rows.length() <= 10000)
                return (0 until rows.length()).map { index ->
                    val item = rows.getJSONObject(index)
                    require(numericId.matches(item.getString("series_id")))
                    require(item.optString("title").length <= 512)
                    val url = item.optString("cover")
                    if (url.isNotBlank()) {
                        val uri = URI(url)
                        val host = uri.host.orEmpty()
                        require(uri.scheme == "https" && uri.userInfo == null && uri.port in listOf(-1, 443) &&
                            host.contains('.') && !host.endsWith(".local") && !host.matches(Regex("[0-9.]+")) && !host.contains(':'))
                    }
                    item
                }
            }
            fun group(name: String) = rows(name).map { requireNotNull(Fav.fromJson(it)) }.onEach {
                require(it.episodes in 0..100000)
            }
            val watches = rows("history").map { requireNotNull(Watch.fromJson(it)) }.onEach {
                require(it.episode in 1..100000 && it.total in 0..100000 && it.watched.size <= 100000)
                require(it.duration in 0.0..864000.0 && it.position in 0.0..864000.0)
                require(it.watched.all { n -> n in 1..100000 })
            }
            return CollectionBackup(watches, group("favorites"), group("likes"), group("following"))
        }
    }
}

class Library(dir: File, val history: History, val favorites: Favorites) {
    internal val hiddenShows = HiddenShows(dir)
    val likes = Favorites(dir, "likes.json")
    val following = Favorites(dir, "following.json").apply {
        if (list.any { it.episodes == 0 && !it.reserved }) {
            replace(list.map { if (it.episodes == 0) it.copy(reserved = true) else it })
        }
    }
    internal val journal = SyncJournal(dir)
    private val options = JSONFile(File(dir, "preferences.json"), { it: JSONObject -> it.toString() }, { JSONObject(it) })
    private val settings = options.load() ?: JSONObject()
    var theme by mutableStateOf(settings.optString("theme", "system"))
        private set
    var autoplay by mutableStateOf(settings.optBoolean("autoplay", true))
        private set
    var autoSync by mutableStateOf(settings.optBoolean("autoSync", true))
        private set
    var autoUpload by mutableStateOf(settings.optBoolean("autoUpload", true))
        private set
    fun configure(mode: String = theme, continuous: Boolean = autoplay,
                  sync: Boolean = autoSync, upload: Boolean = autoUpload) {
        theme = mode
        autoplay = continuous
        autoSync = sync
        autoUpload = upload
        if (!sync || !upload) journal.clearPending()
        options.save(JSONObject().put("theme", mode).put("autoplay", continuous)
            .put("autoSync", sync).put("autoUpload", upload))
    }

    var updates by mutableStateOf(emptyMap<String, Int>())
        private set
    var checking by mutableStateOf(false)
        private set
    var updateFailed by mutableStateOf(false)
        private set
    private var lastCheck = 0L

    fun toggleFollow(fav: Fav) {
        val reservation = following.list.firstOrNull { it.seriesID == fav.seriesID && it.reserved }
        if (reservation != null && fav.episodes > 0 && !fav.reserved) {
            following.replace(listOf(fav) + following.list.filterNot { it.seriesID == fav.seriesID })
        } else {
            following.toggle(fav.copy(reserved = fav.reserved || fav.episodes == 0))
        }
        updates -= fav.seriesID
        lastCheck = 0
    }

    fun seen(id: String, count: Int) {
        if (!following.has(id)) return
        if ((updates[id] ?: 0) > count) return
        updates -= id
        val item = following.list.first { it.seriesID == id }
        if (item.episodes < count) {
            following.replace(following.list.map { if (it.seriesID == id) it.copy(episodes = count) else it })
        }
    }

    suspend fun check(catalog: Catalog, force: Boolean = false) {
        if (checking || following.list.isEmpty()) return
        if (!force && System.currentTimeMillis() - lastCheck < 900000L) return
        checking = true
        updateFailed = false
        try {
            for (batch in following.list.map { it.seriesID }.chunked(10)) {
                val data = attempt { catalog.getSeriesBatch(batch) }.getOrNull()
                if (data.isNullOrEmpty()) { updateFailed = true; continue }
                for (item in data) {
                    val show = item.series ?: continue
                    val f = following.list.firstOrNull { it.seriesID == show.id } ?: continue
                    if (f.reserved && show.episodeCount > 0) {
                        following.replace(following.list.map {
                            if (it.seriesID != show.id) it else it.withFallback(favoriteFromSeries(show))
                        })
                    } else if (!f.reserved && show.episodeCount > f.episodes) updates += show.id to show.episodeCount
                }
            }
            lastCheck = System.currentTimeMillis()
        } finally {
            checking = false
        }
    }

    var loadingDetails by mutableStateOf(false)
        private set
    private val detailLock = kotlinx.coroutines.sync.Mutex()
    private val checked = mutableMapOf<String, Long>()

    /** Repair legacy ID-only shelves even when the account is no longer connected. */
    internal suspend fun fillDetails(catalog: Catalog, rows: List<Fav>, force: Boolean = false) {
        detailLock.lock()
        try {
            reuseDetails()
            val now = System.currentTimeMillis()
            val requested = rows.asSequence()
                .filter { it.seriesID.matches(seriesIdPattern) }
                .filter { force || it.incomplete || it.episodes == 0 || it.kind.isBlank() }
                .groupBy { it.seriesID }
            // Try unvisited rows first, including on a manual refresh after a failed batch.
            val ids = requested.keys.filter { force || now - (checked[it] ?: 0L) >= DETAIL_RETRY_MS }
                .sortedBy { checked[it] ?: 0L }
            if (ids.isEmpty()) return
            loadingDetails = true
            for (batch in ids.chunked(10)) {
                val details = attempt { catalog.getSeriesBatch(batch) }.getOrNull().orEmpty()
                    .mapNotNull { it.series }.filter { it.id in batch }.associateBy { it.id }.toMutableMap()
                val missing = batch.filter { id ->
                    val extra = details[id]?.let(::favoriteFromSeries)
                    requested.getValue(id).any { it.incomplete && (extra == null || it.withFallback(extra).incomplete) }
                }
                for (id in missing.take(INDIVIDUAL_LOOKUPS_PER_BATCH)) {
                    val result = attempt { catalog.getSeries(id) }.getOrNull() ?: continue
                    if (result.id == id) details[id] = result
                }
                // Rows outside the fallback budget have not had a chance yet.
                val deferred = missing.drop(INDIVIDUAL_LOOKUPS_PER_BATCH)
                for (id in batch) if (id !in deferred) checked[id] = now
                patchDetails(details.mapValues { favoriteFromSeries(it.value) }, true)
                if (details.isEmpty() && missing.isNotEmpty()) break
            }
        } finally {
            loadingDetails = false
            detailLock.unlock()
        }
    }

    fun snapshot() = CollectionBackup(history.list, favorites.list, likes.list, following.list)
    fun merge(src: CollectionBackup) {
        history.replace(mergedWatches(history.list, src.watches))
        favorites.replace(mergedFavorites(favorites.list, src.favorites))
        likes.replace(mergedFavorites(likes.list, src.likes))
        if (src.following.isNotEmpty()) {
            following.replace(mergedFavorites(following.list, src.following.map {
                if (it.episodes == 0) it.copy(reserved = true) else it
            }))
            lastCheck = 0
        }
        reuseDetails()
    }

    fun flush() {
        journal.flush()
        hiddenShows.flush()
        likes.flush()
        following.flush()
        options.flush()
    }
}

