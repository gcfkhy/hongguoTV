// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import android.os.SystemClock
import android.util.AtomicFile
import androidx.compose.runtime.*
import com.hongguo.account.protocol.*
import com.hongguo.android.comments.*
import dev.openhongguo.EpisodeOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import com.kadaliao.kaixinguo.model.SyncJournal.Section

internal class Identity(val credentials: AccountCredentials, val profile: CloudProfile)

internal interface AccountApi {
    fun verify(credentials: AccountCredentials): Identity
    fun history(owner: Identity): List<CloudProgress>
    fun favorites(owner: Identity): List<CloudFavorite>
    fun favoriteIds(owner: Identity): List<CloudFavorite> = favorites(owner)
    fun likes(owner: Identity): List<CloudLike> = emptyList()
    fun reservations(owner: Identity, online: Boolean): List<CloudReservation> = emptyList()
    fun favorite(owner: Identity, id: String)
    fun progress(owner: Identity, item: CloudProgress)
    fun comments(owner: Identity, series: String, ep: String, next: String?, check: () -> Unit): EpisodeCommentPage
    fun send(owner: Identity, series: String, ep: String, text: String, check: () -> Unit): EpisodeComment?
    fun cancel()
}

private class NetworkAccountApi(http: OkHttpClient) : AccountApi {
    private val client = CloudAccountClient(http)
    private val discussion = EpisodeCommentClient(http)
    override fun verify(credentials: AccountCredentials): Identity {
        val ready = client.prepareCredentials(credentials)
        return Identity(ready, client.profile(ready))
    }
    override fun history(owner: Identity) = client.history(owner.credentials)
    override fun favorites(owner: Identity) = client.favorites(owner.credentials)
    override fun favoriteIds(owner: Identity) = client.favoriteShelf(owner.credentials)
    override fun likes(owner: Identity) = client.likes(owner.credentials)
    override fun reservations(owner: Identity, online: Boolean) = client.reservations(owner.credentials, online)
    override fun favorite(owner: Identity, id: String) = client.setFavorite(owner.credentials, id, true)
    override fun progress(owner: Identity, item: CloudProgress) = client.upload(owner.credentials, item, item.episodeCount)
    override fun comments(owner: Identity, series: String, ep: String, next: String?, check: () -> Unit) =
        discussion.page(series, ep, next, owner.credentials, check)
    override fun send(owner: Identity, series: String, ep: String, text: String, check: () -> Unit) =
        discussion.send(series, ep, text, owner.credentials, check)
    override fun cancel() { client.cancelAll(); discussion.cancelAll() }
}

internal fun normalizedTime(t: Long): Instant =
    Instant.ofEpochMilli((if (t in 1..9999999999L) t * 1000 else t).coerceIn(0, System.currentTimeMillis()))

internal fun fromCloud(history: List<CloudProgress>, favorites: List<CloudFavorite>,
                       likes: List<CloudLike> = emptyList()): CollectionBackup {
    val watches = history.filter { validIdentifier(it.series.id) && it.episodeIndex in 0..99999 }.map { h ->
        val s = h.series
        val duration = h.duration.coerceAtLeast(0) / 1000.0
        val done = h.duration > 0 && h.position >= h.duration
        val n = h.episodeIndex + 1
        val pos = if (done) 0.0 else h.position.coerceAtLeast(0) / 1000.0
        val total = maxOf(h.episodeCount, EpisodeSummary.total(s.badge)).takeIf { it >= n } ?: 0
        Watch(s.id, s.title, s.cover, n, pos, duration, total,
            done, normalizedTime(h.updatedAt), if (watchedEnough(pos, duration, done)) listOf(n) else emptyList())
    }
    val favs = favorites.filter { validIdentifier(it.series.id) }.map {
        Fav(it.series.id, it.series.title, it.series.cover, EpisodeSummary.total(it.series.badge), normalizedTime(it.collectedAt))
    }
    val liked = likes.filter { validIdentifier(it.series.id) }.map {
        Fav(it.series.id, it.series.title, it.series.cover, EpisodeSummary.total(it.series.badge), normalizedTime(it.likedAt))
    }
    return CollectionBackup(watches, favs, liked, emptyList())
}

internal fun toCloud(w: Watch, episodeId: String, count: Int): CloudProgress {
    require(validIdentifier(w.seriesID) && validIdentifier(episodeId) && w.episode in 1..count)
    val duration = (w.duration * 1000).toLong().coerceAtLeast(0)
    val position = if (w.finished && duration > 0) duration else (w.position * 1000).toLong().coerceAtLeast(0)
    return CloudProgress(Series(w.seriesID, w.title), episodeId, w.episode - 1,
        position, duration, w.updated.toEpochMilli(), count)
}

internal class AccountVault(private val file: File) {
    val available get() = file.exists()
    fun save(owner: Identity) {
        val json = JSONObject().put("id", owner.profile.id).put("account", owner.credentials.toJson())
        val bytes = PrivateStorage.seal(PrivateStorage.key(PrivateStorage.ACCOUNT), "redfruit/v1", json.toString().toByteArray())
        val target = AtomicFile(file)
        val out = target.startWrite()
        try { out.write(bytes); target.finishWrite(out) }
        catch (error: Exception) { target.failWrite(out); throw error }
    }
    fun read(): Pair<String, AccountCredentials> {
        require(file.length() in 28..262144)
        val data = PrivateStorage.open(PrivateStorage.key(PrivateStorage.ACCOUNT), "redfruit/v1", AtomicFile(file).readFully())
        val json = JSONObject(data.toString(Charsets.UTF_8))
        return json.getString("id") to AccountCredentials.fromJson(json.getString("account"))
    }
    fun clear() {
        AtomicFile(file).delete()
        runCatching { PrivateStorage.forget(PrivateStorage.ACCOUNT) }
        if (file.exists()) throw AppError("本机登录文件未能删除，请检查存储")
    }
}

/** Only an authenticated, foreground session can schedule sync. Credentials stay outside the catalog and backups. */
internal class HongguoAccount(
    private val app: AppModel,
    file: File,
    private val http: OkHttpClient = OkHttpClient(),
    private val api: AccountApi = NetworkAccountApi(http),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val elapsedMillis: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private val vault = AccountVault(file)
    private val serial = Mutex()
    private val sendingSms = Mutex()
    private val syncLock = Mutex()
    private val lib get() = app.library
    private val journal get() = lib.journal
    var syncing by mutableStateOf(false)
        private set
    var restoring by mutableStateOf(false)
        private set
    var syncStatus by mutableStateOf("")
        private set
    var lastSync by mutableStateOf("")
        private set
    var reservations by mutableStateOf<List<CloudReservation>>(emptyList())
        private set
    private var nextPoll = 0L
    private var restoreBlocked = false
    @Volatile private var generation = 0L
    var owner by mutableStateOf<Identity?>(null)
        private set
    var saved by mutableStateOf(vault.available)
        private set
    private var website: AccountCredentials? by mutableStateOf(null)
    val needsProfile get() = website != null && owner == null
    var saveAfterVerification = true
        private set
    val name get() = owner?.profile?.nickname?.ifBlank { "红果用户" }
    var smsAvailableAt by mutableLongStateOf(0L)
        private set

    fun loginClient() = WebLogin(http)

    fun smsSecondsLeft(): Int =
        (((smsAvailableAt - elapsedMillis()).coerceAtLeast(0L) + 999L) / 1000L).toInt()

    /** Only a confirmed send starts the resend timer. Never queue a second tap for later. */
    suspend fun requestSms(login: WebLogin, number: String): PhoneLogin.Sent {
        if (!sendingSms.tryLock()) throw AppError("正在发送验证码，请稍候")
        try {
            if (smsSecondsLeft() > 0) throw AppError("请等倒计时结束后再获取验证码")
            val sent = withContext(io) { login.send(number) }
            smsAvailableAt = elapsedMillis() + sent.retrySeconds * 1000L
            return sent
        } finally {
            sendingSms.unlock()
        }
    }

    suspend fun connect(web: AccountCredentials? = null, remember: Boolean = true): String = serial.withLock {
        val rev = generation
        if (web != null) {
            saveAfterVerification = remember
            website = web
        }
        val pending = website
        val old = if (pending == null) withContext(io) {
            try { vault.read() } catch (_: Exception) { throw AppError("本机登录已失效，请退出后重新登录") }
        } else null
        val result = withContext(io) { api.verify(pending ?: checkNotNull(old).second) }
        if (generation != rev) throw CancellationException()
        if (old != null && old.first != result.profile.id) throw AppError("账号信息变化，请重新登录")
        val persist = if (pending != null) saveAfterVerification else remember
        val stored = if (persist) withContext(io) { runCatching { vault.save(result) }.isSuccess } else false
        if (generation != rev) throw CancellationException()
        saved = vault.available
        detach()
        journal.open(result.profile.id)
        if (!lib.autoUpload || !lib.autoSync) journal.clearPending()
        app.history.onRecorded = {
            journal.record(Section.HISTORY, it.seriesID, it.updated, lib.autoSync && lib.autoUpload)
        }
        app.favorites.onAdded = {
            journal.record(Section.FAVORITE, it.seriesID, it.added, lib.autoSync && lib.autoUpload)
        }
        app.favorites.onRemoved = { journal.removed(Section.FAVORITE, setOf(it)) }
        lib.likes.onRemoved = { journal.removed(Section.LIKE, setOf(it)) }
        lib.likes.onAdded = { journal.record(Section.LIKE, it.seriesID, it.added, upload = false) }
        restoreBlocked = false
        owner = result
        website = null
        if (persist && !stored) "登录成功，本机无法保存会话" else "已连接红果账号"
    }

    private fun detach() {
        app.history.onRecorded = null
        app.favorites.onAdded = null
        app.favorites.onRemoved = null
        lib.likes.onRemoved = null
        lib.likes.onAdded = null
        reservations = emptyList()
        nextPoll = 0L
        lastSync = ""
        syncStatus = ""
    }

    suspend fun logout() {
        generation++
        restoreBlocked = true
        owner = null
        detach()
        journal.close()
        website = null
        saveAfterVerification = true
        api.cancel()
        serial.withLock {
            withContext(io + NonCancellable) { vault.clear() }
            saved = false
        }
    }

    private suspend fun <T> authorized(expected: Identity, block: suspend (Identity, () -> Unit) -> T): T =
        serial.withLock {
            if (owner !== expected) throw AppError("登录账号已变化，请重新打开")
            val rev = generation
            val job = currentCoroutineContext().job
            val check = {
                job.ensureActive()
                if (generation != rev) throw CancellationException()
                Unit
            }
            try {
                withContext(io) { check(); block(expected, check).also { check() } }.also { check() }
            } catch (failure: AccountProtocolException) {
                if (failure.requiresLogin && generation == rev) {
                    generation++
                    owner = null
                    detach()
                    restoreBlocked = true
                    syncStatus = "登录已失效，请重新验证"
                    website = null
                }
                throw failure
            }
        }

    /** One activity-visible loop. Returning before the deadline does not make another request. */
    suspend fun foregroundSync() {
        snapshotFlow { Triple(owner, lib.autoSync, saved && !needsProfile) }
            .collectLatest { (who, enabled, canRestore) ->
                if (!enabled) return@collectLatest
                if (who == null) {
                    if (!canRestore || restoreBlocked || restoring) return@collectLatest
                    restoring = true
                    try {
                        connect()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        restoreBlocked = e is AccountProtocolException && e.requiresLogin
                        syncStatus = if (restoreBlocked) "登录已失效，请重新验证" else "恢复失败，可手动重试"
                    } finally {
                        restoring = false
                    }
                    return@collectLatest
                }
                while (currentCoroutineContext().isActive && owner === who && lib.autoSync) {
                    val wait = nextPoll - elapsedMillis()
                    if (wait > 0) {
                        delay(wait)
                        continue
                    }
                    if (syncing) {
                        delay(1000)
                        continue
                    }
                    attempt { pull(who) }
                    if (owner === who && nextPoll <= elapsedMillis()) delay(1000)
                }
            }
    }

    /** Optional lists may be unavailable separately. Never hide an expired login. */
    private fun <T> optional(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e is AccountProtocolException && e.requiresLogin) throw e
        null
    }

    private data class CloudLists(
        val core: CollectionBackup, val likesRead: Boolean,
        val released: List<CloudReservation>?, val upcoming: List<CloudReservation>?,
    )

    suspend fun pull(who: Identity): String {
        if (!syncLock.tryLock()) return "正在同步…"
        syncing = true
        val previousPoll = nextPoll
        try {
            if (owner !== who) throw CancellationException()
            nextPoll = elapsedMillis() + SYNC_MS
            val lists = authorized(who) { account, check ->
                val watches = api.history(account)
                check()
                val favorites = api.favorites(account)
                check()
                val likes = optional { api.likes(account) }
                check()
                val released = optional { api.reservations(account, true) }
                check()
                val upcoming = optional { api.reservations(account, false) }
                CloudLists(fromCloud(watches, favorites, likes.orEmpty()), likes != null, released, upcoming)
            }
            if (owner !== who) throw CancellationException()
            val cloud = lists.core
            lib.merge(cloud.copy(
                watches = cloud.watches.filter { journal.visible(Section.HISTORY, it.seriesID, it.updated) },
                favorites = cloud.favorites.filter { journal.visible(Section.FAVORITE, it.seriesID, it.added) },
                likes = cloud.likes.filter { journal.visible(Section.LIKE, it.seriesID, it.added) },
            ))
            val released = lists.released ?: reservations.filter { it.online }
            val upcoming = lists.upcoming ?: reservations.filterNot { it.online }
            reservations = (released + upcoming).distinctBy { it.itemId.ifBlank { it.series.id } }
                .distinctBy { it.series.id }.filter { journal.visible(Section.RESERVATION, it.series.id) }
            val notes = mutableListOf<String>()
            if (!lists.likesRead) notes += "点赞未刷新"
            if (lists.released == null || lists.upcoming == null) notes += "预约未完全刷新"
            val uploaded = uploadEdits(who, cloud, notes)
            if (owner !== who) throw CancellationException()
            lastSync = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
            if (uploaded > 0) notes.add(0, "已提交 " + uploaded + " 条")
            syncStatus = notes.distinct().joinToString(" · ")
            val gaps = (lib.favorites.list + lib.likes.list).filter { it.incomplete }
            if (gaps.isNotEmpty()) lib.fillDetails(app.catalog, gaps)
            return "已同步 " + cloud.watches.size + " 条进度、" + cloud.favorites.size + " 部收藏"
        } catch (e: CancellationException) {
            if (owner === who) nextPoll = previousPoll
            throw e
        } catch (e: Exception) {
            if (owner === who) syncStatus = "同步失败，已保留本机记录"
            throw e
        } finally {
            syncing = false
            syncLock.unlock()
        }
    }

    /** Only local user actions enqueue changes. Imports, cloud merges and edits from other accounts never qualify. */
    private suspend fun uploadEdits(who: Identity, cloud: CollectionBackup, notes: MutableList<String>): Int {
        var sent = 0
        val sentFavorites = mutableSetOf<String>()
        for (edit in journal.pending.take(12)) {
            if (!lib.autoSync || !lib.autoUpload || owner !== who) break
            currentCoroutineContext().ensureActive()
            val id = edit.id
            var ticket = edit
            var dispatched = false
            try {
                when (edit.section) {
                    Section.FAVORITE -> {
                        val local = app.favorites.list.firstOrNull { it.seriesID == id }
                        if (local?.added == edit.at && cloud.favorites.none { it.seriesID == id }) {
                            authorized(who) { account, check ->
                                check()
                                if (!lib.autoSync || !lib.autoUpload ||
                                    app.favorites.list.none { it.seriesID == id && it.added == edit.at }) return@authorized
                                dispatched = true
                                api.favorite(account, id)
                            }
                            if (dispatched) sentFavorites += id
                        }
                    }
                    Section.HISTORY -> {
                        val local = app.history.get(id)
                        val remote = cloud.watches.filter { it.seriesID == id }.maxByOrNull { it.updated }
                        if (local?.updated == edit.at && (remote == null || remote.updated < local.updated)) {
                            if (local.finished && local.duration <= 0 || !local.finished && local.position <= 0) {
                                journal.discard(edit)
                                continue
                            }
                            val episodes = app.catalog.listEpisodes(id, EpisodeOptions()).items
                            // Playback may have advanced while the episode list was loading.
                            if (owner !== who) throw CancellationException()
                            ticket = journal.current(Section.HISTORY, id) ?: continue
                            val latest = app.history.get(id)
                            if (latest?.updated != ticket.at || (remote != null && latest.updated <= remote.updated) ||
                                (latest.finished && latest.duration <= 0) || (!latest.finished && latest.position <= 0)) {
                                journal.discard(ticket)
                                continue
                            }
                            val ep = episodes.firstOrNull { it.number == latest.episode } ?: throw AppError("找不到对应分集")
                            val progress = toCloud(latest, ep.id, maxOf(latest.total, episodes.size))
                            authorized(who) { account, check ->
                                check()
                                if (!lib.autoSync || !lib.autoUpload || app.history.get(id)?.updated != ticket.at) return@authorized
                                dispatched = true
                                api.progress(account, progress)
                            }
                            if (dispatched) sent++
                        }
                    }
                    else -> Unit
                }
                journal.discard(ticket)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (owner !== who) throw e
                if (!dispatched) journal.defer(ticket)
                notes += if (dispatched) "上传未确认，请核对后手动重试" else "有记录待下次同步"
            } finally {
                // A lost write response is not permission to replay the same operation.
                if (dispatched && owner === who) journal.discard(ticket)
            }
        }
        if (sentFavorites.isNotEmpty()) {
            val confirmed = authorized(who) { account, _ -> optional { api.favoriteIds(account) }.orEmpty() }
                .map { it.series.id }.intersect(sentFavorites)
            sent += confirmed.size
            if (confirmed.size != sentFavorites.size) notes += "收藏提交后尚未确认，请核对云端"
        }
        return sent
    }

    internal fun hideReservations(ids: Set<String>) {
        journal.removed(Section.RESERVATION, ids)
        reservations = reservations.filterNot { it.series.id in ids }
    }

    companion object {
        const val SYNC_MS = 60_000L
    }

    private suspend fun manualUpload(
        who: Identity, change: SyncJournal.Change, block: suspend (Identity, () -> Unit, () -> Unit) -> String,
    ): String = syncLock.withLock {
        var dispatched = false
        try {
            val result = authorized(who) { account, check -> block(account, check) { dispatched = true } }
            journal.discard(change)
            result
        } finally {
            if (dispatched && owner === who) journal.discard(change)
        }
    }

    suspend fun pushFavorite(who: Identity, fav: Fav): String =
        manualUpload(who, SyncJournal.Change(Section.FAVORITE, fav.seriesID, fav.added)) { account, check, dispatch ->
        require(validIdentifier(fav.seriesID))
        if (api.favoriteIds(account).any { it.series.id == fav.seriesID }) return@manualUpload "云端已收藏这部剧"
        check()
        dispatch()
        api.favorite(account, fav.seriesID)
        check()
        if (api.favoriteIds(account).any { it.series.id == fav.seriesID }) "云端已收藏这部剧" else "收藏提交后尚未确认，请核对云端"
    }

    suspend fun pushWatch(who: Identity, watch: Watch): String =
        manualUpload(who, SyncJournal.Change(Section.HISTORY, watch.seriesID, watch.updated)) { account, check, dispatch ->
        require(validIdentifier(watch.seriesID))
        val episodes = app.catalog.listEpisodes(watch.seriesID, EpisodeOptions()).items
        val ep = episodes.firstOrNull { it.number == watch.episode } ?: throw AppError("找不到对应分集")
        check()
        val remote = api.history(account).filter { it.series.id == watch.seriesID }.maxByOrNull { it.updatedAt }
        if (remote != null && normalizedTime(remote.updatedAt) >= watch.updated)
            return@manualUpload "云端进度相同或更新，已跳过上传"
        if (watch.finished && watch.duration <= 0) throw AppError("这条记录缺少时长，请在下集开始后同步")
        if (!watch.finished && watch.position <= 0) throw AppError("还没有有效的播放进度")
        check()
        val progress = toCloud(watch, ep.id, maxOf(watch.total, episodes.size))
        dispatch()
        api.progress(account, progress)
        "红果已接受进度请求"
    }

    suspend fun comments(who: Identity, series: String, ep: String, next: String?) =
        authorized(who) { account, check -> api.comments(account, series, ep, next, check) }

    suspend fun send(who: Identity, series: String, ep: String, text: String): EpisodeComment? {
        val clean = text.trim()
        if (clean.isEmpty() || clean.codePointCount(0, clean.length) > 200) throw AppError("请输入 1 至 200 字评论")
        return authorized(who) { account, check -> api.send(account, series, ep, clean, check) }
    }
}
