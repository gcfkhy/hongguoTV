// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import android.os.SystemClock
import android.util.AtomicFile
import androidx.compose.runtime.*
import com.hongguo.account.protocol.*
import com.hongguo.android.comments.*
import dev.openhongguo.EpisodeOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.time.Instant

internal class Identity(val credentials: AccountCredentials, val profile: CloudProfile)

internal interface AccountApi {
    fun verify(credentials: AccountCredentials): Identity
    fun history(owner: Identity): List<CloudProgress>
    fun favorites(owner: Identity): List<CloudFavorite>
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
    override fun favorites(owner: Identity) = client.favoriteShelf(owner.credentials)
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

internal fun fromCloud(history: List<CloudProgress>, favorites: List<CloudFavorite>): CollectionBackup {
    val watches = history.filter { validIdentifier(it.series.id) && it.episodeIndex in 0..99999 }.map { h ->
        val s = h.series
        val duration = h.duration.coerceAtLeast(0) / 1000.0
        val done = h.duration > 0 && h.position >= h.duration
        val n = h.episodeIndex + 1
        val pos = if (done) 0.0 else h.position.coerceAtLeast(0) / 1000.0
        Watch(s.id, s.title, s.cover, n, pos, duration, maxOf(h.episodeCount, EpisodeSummary.total(s.badge), n),
            done, normalizedTime(h.updatedAt), if (watchedEnough(pos, duration, done)) listOf(n) else emptyList())
    }
    val favs = favorites.filter { validIdentifier(it.series.id) }.map {
        Fav(it.series.id, it.series.title, it.series.cover, EpisodeSummary.total(it.series.badge), normalizedTime(it.collectedAt))
    }
    return CollectionBackup(watches, favs, emptyList(), emptyList())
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

/** User-initiated only. Cloud credentials never reach the guest catalog, playback service or backup. */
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
        owner = result
        website = null
        if (persist && !stored) "登录成功，本机无法保存会话" else "已连接红果账号"
    }

    suspend fun logout() {
        generation++
        owner = null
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
                    website = null
                }
                throw failure
            }
        }

    suspend fun pull(who: Identity): String {
        val snapshot = authorized(who) { account, check ->
            val watches = api.history(account)
            check()
            fromCloud(watches, api.favorites(account))
        }
        if (owner !== who) throw CancellationException()
        app.library.merge(snapshot)
        return "合并完成，云端有 " + snapshot.watches.size + " 条进度和 " + snapshot.favorites.size + " 部收藏"
    }

    suspend fun pushFavorite(who: Identity, fav: Fav): String = authorized(who) { account, check ->
        require(validIdentifier(fav.seriesID))
        if (api.favorites(account).any { it.series.id == fav.seriesID }) return@authorized "云端已收藏这部剧"
        check()
        api.favorite(account, fav.seriesID)
        "红果已接受收藏请求"
    }

    suspend fun pushWatch(who: Identity, watch: Watch): String = authorized(who) { account, check ->
        require(validIdentifier(watch.seriesID))
        val episodes = app.catalog.listEpisodes(watch.seriesID, EpisodeOptions()).items
        val ep = episodes.firstOrNull { it.number == watch.episode } ?: throw AppError("找不到对应分集")
        check()
        val remote = api.history(account).filter { it.series.id == watch.seriesID }.maxByOrNull { it.updatedAt }
        if (remote != null && normalizedTime(remote.updatedAt) >= watch.updated)
            return@authorized "云端进度相同或更新，已跳过上传"
        if (watch.finished && watch.duration <= 0) throw AppError("这条记录缺少时长，请在下集开始后同步")
        if (!watch.finished && watch.position <= 0) throw AppError("还没有有效的播放进度")
        check()
        api.progress(account, toCloud(watch, ep.id, maxOf(watch.total, episodes.size)))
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
