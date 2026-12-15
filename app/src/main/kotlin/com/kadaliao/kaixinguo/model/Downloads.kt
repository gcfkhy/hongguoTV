package com.kadaliao.kaixinguo.model

import androidx.compose.runtime.*
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.kadaliao.kaixinguo.playback.CencDataSource
import com.kadaliao.kaixinguo.playback.StreamRegistry
import dev.openhongguo.Episode
import dev.openhongguo.Series
import dev.openhongguo.PlatformType
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.*
import java.util.UUID

data class SavedEpisode(val seriesId: String, val title: String, val cover: String, val total: Int,
    val episodeId: String, val number: Int, val id: String = UUID.randomUUID().toString(),
    val bytes: Long = 0, val until: Long = 0, val quality: Int = 0, val savedAt: Long = 0) {
    val expired get() = until > 0 && until <= System.currentTimeMillis() / 1000
    val uri get() = "duanju-offline://media/$id"
    fun encode(): String = JSONObject().put("id", id).put("series", seriesId).put("title", title)
        .put("cover", cover).put("total", total).put("episode", episodeId).put("number", number)
        .put("size", bytes).put("until", until).put("quality", quality).put("date", savedAt).toString()
    companion object {
        fun read(dir: File, id: String): SavedEpisode {
            require(UUID.fromString(id).toString() == id)
            val data = File(dir, "$id.json")
            require(data.length() in 1..65536)
            val o = JSONObject(data.readText())
            return SavedEpisode(o.getString("series"), o.getString("title"), o.getString("cover"), o.getInt("total"),
                o.getString("episode"), o.getInt("number"), o.getString("id"), o.getLong("size"), o.getLong("until"),
                o.getInt("quality"), o.getLong("date")).also {
                require(it.id == id && it.bytes in 1..ChunkReader.MAX && it.number > 0 &&
                    it.seriesId.isNotBlank() && it.episodeId.isNotBlank() &&
                    File(dir, "$id.bin").length() == ChunkReader.diskSize(it.bytes))
            }
        }
    }
}

data class Transfer(val item: SavedEpisode, val percent: Int = -1, val failure: String? = null)

internal fun offlinePage(records: List<SavedEpisode>, focus: SavedEpisode): SeriesPage =
    SeriesPage(focus.seriesId).apply {
        series = Series(id = id, title = focus.title, episodeCount = focus.total,
            coverUrl = focus.cover, platform = PlatformType.OUTER)
        episodes = records.filter { it.seriesId == id && !it.expired }.sortedBy { it.number }
            .map { Episode(id = it.episodeId, seriesId = id, number = it.number, playable = true) }
        seasons = emptyList()
    }

/** Downloads belong to the application. No video, URL, key or account is added to a library backup. */
class Downloads(private val app: AppModel, private val dir: File, private val http: DataSource.Factory?) {
    var completed by mutableStateOf(emptyList<SavedEpisode>())
        private set
    val transfers = mutableStateMapOf<String, Transfer>()
    private val jobs = mutableMapOf<String, Job>()
    private val queue = Mutex()

    init {
        if (dir.isDirectory) {
            val files = dir.listFiles().orEmpty()
            completed = files.filter { it.extension == "json" }.mapNotNull {
                runCatching { SavedEpisode.read(dir, it.nameWithoutExtension) }.getOrNull()
            }.sortedByDescending { it.savedAt }
            val keep = completed.map { it.id }.toSet()
            val orphans = files.filter { it.extension in setOf("tmp", "bin", "json") &&
                it.nameWithoutExtension !in keep && runCatching { UUID.fromString(it.nameWithoutExtension).toString() == it.nameWithoutExtension }.getOrDefault(false) }
            if (orphans.isNotEmpty()) app.scope.launch(Dispatchers.IO) { orphans.forEach { it.delete() } }
        }
    }

    fun get(id: String, n: Int) = completed.firstOrNull { it.seriesId == id && it.number == n && !it.expired }

    fun enqueue(sp: SeriesPage, ep: Episode) {
        val series = sp.series ?: return
        if (!ep.playable || ep.number < 1 || sp.isBook || sp.episode(ep.number)?.id != ep.id) return
        enqueue(SavedEpisode(sp.id, series.title, series.coverUrl, maxOf(series.episodeCount, sp.episodes.size), ep.id, ep.number))
    }

    fun retry(e: SavedEpisode) = enqueue(e.copy(id = UUID.randomUUID().toString(), bytes = 0, until = 0))
    private fun enqueue(e: SavedEpisode) {
        val eid = e.episodeId
        if (eid in jobs || get(e.seriesId, e.number) != null) return
        transfers[eid] = Transfer(e)
        val quality = app.player.preferredQuality
        val job = app.scope.launch(start = CoroutineStart.LAZY) {
            val tmp = File(dir, e.id + ".tmp")
            val data = File(dir, e.id + ".bin")
            val meta = File(dir, e.id + ".json")
            var committed = false
            try {
                queue.withLock {
                    transfers[eid] = Transfer(e, 0)
                    val result = app.catalog.resolvePlayback(eid)
                    val (s, urls, mediaKey) = playbackStream(result, quality)
                    if (expired(result.playback)) throw AppError("播放地址已过期，请重试")
                    val activeJob = coroutineContext.job
                    val ready = withContext(Dispatchers.IO) {
                        val upstream = checkNotNull(http)
                        val sources = StreamRegistry(upstream)
                        val source = CencDataSource(sources, upstream)
                        dir.mkdirs()
                        val url = sources.register(urls, mediaKey)
                        try {
                            val size = source.open(DataSpec.Builder().setUri(url).build())
                            if (size !in 1..ChunkReader.MAX) throw AppError("暂不支持这类视频离线播放")
                            if (dir.usableSpace < ChunkReader.diskSize(size) + 32L * 1024 * 1024) throw AppError("本机可用空间不足")
                            val item = e.copy(bytes = size, quality = lines(s), savedAt = System.currentTimeMillis(),
                                until = result.playback.expiresAt.coerceAtLeast(0))
                            val key = PrivateStorage.key(PrivateStorage.MEDIA)
                            var last = 0
                            ChunkReader.write(tmp, key, e.id, size, { bytes, pos, n ->
                                activeJob.ensureActive()
                                source.read(bytes, pos, n)
                            }) { written ->
                                val percent = (written * 100 / size).toInt()
                                if (percent != last) {
                                    last = percent
                                    app.scope.launch {
                                        if (jobs[eid] === activeJob && transfers[eid]?.failure == null)
                                            transfers[eid] = Transfer(item, percent)
                                    }
                                }
                            }
                            activeJob.ensureActive()
                            if (!tmp.renameTo(data)) throw IOException()
                            tmp.writeText(item.encode())
                            if (!tmp.renameTo(meta)) throw IOException()
                            item
                        } finally {
                            runCatching { source.close() }
                            sources.drop(url)
                        }
                    }
                    completed.filter { it.episodeId == eid }.forEach { remove(it) }
                    completed = listOf(ready) + completed
                    committed = true
                    transfers.remove(eid)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (jobs[eid] === coroutineContext.job) {
                    val reason = if (error is AppError) error.message else null
                    transfers[eid] = Transfer(e, failure = reason ?: "下载失败，请检查网络和剩余空间")
                }
            } finally {
                if (jobs[eid] === coroutineContext.job) jobs.remove(eid)
                if (!committed) withContext(NonCancellable + Dispatchers.IO) {
                    tmp.delete()
                    meta.delete()
                    data.delete()
                }
            }
        }
        jobs[eid] = job
        job.start()
    }

    fun cancel(e: SavedEpisode) {
        jobs.remove(e.episodeId)?.cancel()
        transfers.remove(e.episodeId)
    }

    fun remove(e: SavedEpisode) {
        completed = completed.filterNot { it.id == e.id }
        app.scope.launch(Dispatchers.IO) {
            File(dir, e.id + ".json").delete()
            File(dir, e.id + ".bin").delete()
        }
    }
}
