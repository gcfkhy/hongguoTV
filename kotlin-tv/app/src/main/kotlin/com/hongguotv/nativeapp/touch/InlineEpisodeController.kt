// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.touch

import android.os.Handler
import android.os.Looper
import com.hongguotv.core.Detail
import com.hongguotv.core.RequestScope
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.FeedBackend
import com.hongguotv.nativeapp.TrialStatus
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** Per-homepage metadata/selection intent. Never creates a player or navigates away. */
internal class InlineEpisodeController(
    private val backend: FeedBackend,
    private val feed: FeedController,
    private val changed: () -> Unit,
) : Closeable {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var job: Future<*>? = null
    private var scope: RequestScope? = null
    private var generation = 0
    private var closed = false
    private var series: Series? = null
    var detail: Detail? = null
        private set
    var busy = false
        private set
    var pendingIndex: Int? = null
        private set
    var error: String? = null
        private set
    private var failedIndex: Int? = null
    private var buffering = false
    var qualityRefresh = false
        private set
    var fromQuality = false
        private set

    val currentIndex: Int get() = (feed.clip?.trialEpisodeIndex ?: 1) - 1
    val status: String? get() = error ?: when {
        busy && pendingIndex != null -> "正在准备第 ${pendingIndex!! + 1} 集…"
        busy -> "正在加载选集…"
        buffering -> "正在加载本集…"
        else -> null
    }

    fun bind(next: Series?): Boolean {
        if (closed || next?.id == series?.id) return false
        cancel()
        series = next
        detail = null
        error = null
        failedIndex = null
        qualityRefresh = false
        fromQuality = false
        buffering = false
        changed()
        return true
    }

    fun load() {
        val target = series ?: return
        if (closed || busy) return
        if (detail != null) { changed(); return }
        failedIndex = null
        request({
            backend.detail(target).also {
                if (it.series.id != target.id || it.episodes.none(String::isNotBlank)) throw IOException("没有可用剧集")
            }
        }) { detail = it }
    }

    fun select(index: Int) {
        val target = series ?: return
        qualityRefresh = false
        fromQuality = false
        val full = detail ?: return
        val id = full.episodes.getOrNull(index)?.takeIf(String::isNotBlank) ?: return
        if (closed || !feed.active) return
        // Stop any pending first-episode intent, not the already playing media.
        feed.cancelPendingForEpisode()
        failedIndex = index
        request(action = {
            backend.episode(target, index).also {
                if (it.detail.series.id != target.id || it.episodeId != id || it.trialEpisodeIndex != index + 1) {
                    it.close()
                    throw IOException("该集暂不可用")
                }
            }
        }, discard = { it.close() }, selecting = index) {
            if (!feed.replaceEpisode(it)) throw IOException("无法切换本集")
            failedIndex = null
        }
    }

    /** Reload the exact currently playing episode without resetting progress or pause. */
    fun refreshQuality() {
        val target = series ?: return
        val previous = feed.clip ?: return
        val index = currentIndex
        val id = previous.episodeId
        qualityRefresh = true
        failedIndex = null
        feed.cancelPendingForEpisode()
        request(action = {
            backend.episode(target, index).also {
                if (it.detail.series.id != target.id || it.episodeId != id || it.trialEpisodeIndex != index + 1) {
                    it.close()
                    throw IOException("当前集清晰度暂不可用")
                }
            }
        }, discard = { it.close() }, selecting = index) {
            val wasFromQuality = fromQuality
            fromQuality = true
            if (!feed.replaceEpisode(it, preservePlayback = true)) {
                fromQuality = wasFromQuality
                throw IOException("无法刷新清晰度")
            }
            qualityRefresh = false
        }
    }

    fun retry() {
        if (qualityRefresh || fromQuality && error != null) { refreshQuality(); return }
        val index = failedIndex
        if (index != null) select(index) else load()
    }

    fun cancelSelection() {
        if (pendingIndex == null || qualityRefresh) return
        cancel()
        error = null
        failedIndex = null
        changed()
    }

    /** Leaving the tab cancels all pending UI intents but retains a ready episode list. */
    fun background() { cancel(); changed() }

    private fun cancel() {
        generation++
        scope?.cancel()
        scope = null
        job?.cancel(true)
        job = null
        busy = false
        pendingIndex = null
    }

    private fun <T> request(action: () -> T, discard: (T) -> Unit = {}, selecting: Int? = null, done: (T) -> Unit) {
        cancel()
        val token = generation
        val id = series?.id
        val requestScope = RequestScope()
        scope = requestScope
        busy = true
        pendingIndex = selecting
        error = null
        changed()
        job = worker.submit {
            try {
                val result = requestScope.run {
                    RequestScope.withDeadline(System.nanoTime() + TimeUnit.SECONDS.toNanos(20), action)
                }
                main.post {
                    if (closed || token != generation || id != feed.current?.id || !feed.active) discard(result)
                    else {
                        busy = false
                        pendingIndex = null
                        // Preparation is complete; the accepted clip's lifetime now
                        // belongs to FeedController, not a future picker request.
                        scope = null
                        job = null
                        try { done(result) }
                        catch (_: Exception) { discard(result); error = if (qualityRefresh) "清晰度刷新失败，保留原播放；点此重试" else "该集暂不可用，请重试或选择其它集" }
                        changed()
                    }
                }
            } catch (_: Exception) {
                main.post {
                    if (!closed && token == generation && id == feed.current?.id && feed.active) {
                        busy = false
                        pendingIndex = null
                        scope = null
                        job = null
                        error = if (qualityRefresh) "清晰度刷新失败，保留原播放；点此重试" else if (selecting == null) "选集暂不可用，请重试" else "该集暂不可用，请重试或选择其它集"
                        changed()
                    }
                }
            }
        }
    }

    fun playbackStatus(value: TrialStatus) {
        buffering = value == TrialStatus.BUFFERING
        when (value) {
            TrialStatus.READY -> { error = null; failedIndex = null }
            TrialStatus.ERROR -> { error = "本集播放失败，请重试或选择其它集"; failedIndex = currentIndex }
            else -> Unit
        }
        changed()
    }

    override fun close() { cancel(); closed = true; worker.shutdownNow() }
}
