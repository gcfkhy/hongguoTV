// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.touch

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.hongguotv.core.DramaCategory
import com.hongguotv.core.DramaFeedState
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.FeedBackend
import com.hongguotv.nativeapp.PlaybackInput
import com.hongguotv.nativeapp.R
import com.hongguotv.nativeapp.TrialClip
import com.hongguotv.nativeapp.TrialPlayback

/** Home tab: a full-screen, vertically swiped trial feed. */
internal class HomePage(
    private val host: TouchHost,
    private val state: DramaFeedState,
    private val backend: FeedBackend,
    private val playback: TrialPlayback,
    autoPreview: Boolean = true,
) : TouchPage {
    private val context = host.activity
    private val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val videoArea = FrameLayout(context)
    private val episodePanel = InlineEpisodePanel(context, ::closeEpisodes, ::selectEpisode, ::retryEpisodes)
    internal val stage = FrameLayout(context)

    private val title =
        TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            setTextColor(TouchTheme.text)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
    private val meta =
        TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, TouchTheme.TEXT_SECONDARY)
            setTextColor(TouchTheme.accent)
            setPadding(0, TouchTheme.dp(context, 6), 0, TouchTheme.dp(context, 6))
        }
    private val intro =
        TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, TouchTheme.TEXT_BODY)
            setTextColor(TouchTheme.muted)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            contentDescription = "简介"
            setOnClickListener { maxLines = if (maxLines == 2) 6 else 2 }
        }
    private val progress = HomeProgressView(context,
        begin = { controller.beginSeek() },
        commit = { session, position -> controller.seekTo(session, position) },
    )
    private val caption =
        HomeProgressCaption(context, progress, intro).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                TouchTheme.dp(context, 16),
                TouchTheme.dp(context, 8),
                TouchTheme.dp(context, 84),
                TouchTheme.dp(context, 20),
            )
            background =
                GradientDrawable(
                    GradientDrawable.Orientation.BOTTOM_TOP,
                    intArrayOf(Color.argb(238, 11, 15, 21), Color.TRANSPARENT),
                )
            addView(title)
            addView(meta)
            addView(intro)
            addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, TouchTheme.dp(context, 3)).apply {
                topMargin = TouchTheme.dp(context, 12)
            })
        }

    private val chips =
        HomeCategoryTabs(context, listOf("推荐", "漫剧", "真人剧"), if (state.recommendation) 0 else if (state.category == DramaCategory.COMIC) 1 else 2) {
            selectCategory(it)
        }

    private val favoriteButton: ImageButton =
        iconButton(context, R.drawable.touch_ic_heart, "收藏") { toggleFavorite() }
    private val episodesButton: ImageButton =
        iconButton(context, R.drawable.touch_ic_list, "选集") { openEpisodes() }
    private val commentsButton: ImageButton =
        iconButton(context, R.drawable.touch_ic_comment, "评论") { openDetail() }
    private val actions =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(favoriteButton)
            addView(episodesButton)
            addView(commentsButton)
        }

    private val pauseIcon =
        ImageView(context).apply {
            setImageResource(R.drawable.touch_ic_play)
            setColorFilter(TouchTheme.text)
            contentDescription = "播放"
            visibility = View.GONE
            setPadding(TouchTheme.dp(context, 16), TouchTheme.dp(context, 16), TouchTheme.dp(context, 16), TouchTheme.dp(context, 16))
            background = TouchTheme.pressable(context, Color.argb(140, 0, 0, 0), 40)
            setOnClickListener { controller.togglePause() }
        }

    private val statusText =
        TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, TouchTheme.TEXT_BODY)
            setTextColor(TouchTheme.text)
            gravity = Gravity.CENTER
            setPadding(TouchTheme.dp(context, 16), TouchTheme.dp(context, 12), TouchTheme.dp(context, 16), TouchTheme.dp(context, 12))
        }
    private val retryButton =
        chip(context, "重试", false) { controller.togglePause() }
    private val statusWatchButton =
        chip(context, "看全集", false) { openDetail() }
    private val statusPanel =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(TouchTheme.dp(context, 20), TouchTheme.dp(context, 16), TouchTheme.dp(context, 20), TouchTheme.dp(context, 16))
            background = TouchTheme.pressable(context, TouchTheme.raised, TouchTheme.SHEET_RADIUS_DP)
            addView(statusText)
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    addView(retryButton)
                    addView(statusWatchButton)
                },
            )
        }

    private var statusMessage: String? = null
    private var playing = false
    private var started = false

    internal val controller: FeedController =
        FeedController(state, backend, playback, autoPreview, object : FeedController.Listener {
            override fun onSeries(series: Series?, index: Int) = renderSeries()

            override fun onStatus(message: String?) {
                statusMessage = message
                renderStatus()
            }

            override fun onPlaying(playing: Boolean) {
                this@HomePage.playing = playing
                paint()
            }

            override fun onProgress(positionMs: Long, durationMs: Long) {
                progress.timeline(positionMs, durationMs, controller.beginSeek() != null)
            }

            override fun onTrial(clip: TrialClip?) = renderSeries()

            override fun onChange() = paint()

            override fun onInlineEpisodeStatus(value: com.hongguotv.nativeapp.TrialStatus) {
                inlineEpisodes.playbackStatus(value)
                if (value == com.hongguotv.nativeapp.TrialStatus.ERROR) episodePanel.visibility = View.VISIBLE
            }
        })

    private val detailsArea = HomeDetailsArea(context)
    private val quickSettings = HomeQuickSettings(context, host.library, ::chooseSetting)
    private val quickStatus = TextView(context).apply {
        contentDescription = "快捷设置状态"
        setTextColor(TouchTheme.muted)
        textSize = TouchTheme.TEXT_SECONDARY
        visibility = View.GONE
        setOnClickListener { inlineEpisodes.retry() }
    }
    private var appliedQuality = host.library.maxQuality
    private var temporarySpeed = false
    private var settingsOpen = false
    private val inlineEpisodes = InlineEpisodeController(backend, controller, ::renderEpisodes)

    private fun renderEpisodes() {
        episodePanel.render(inlineEpisodes.detail, inlineEpisodes.currentIndex, inlineEpisodes.busy, inlineEpisodes.status, inlineEpisodes.error != null)
        quickStatus.visibility = if (inlineEpisodes.qualityRefresh || inlineEpisodes.fromQuality && inlineEpisodes.error != null) View.VISIBLE else View.GONE
        quickStatus.text = if (inlineEpisodes.busy) "正在刷新清晰度上限…" else inlineEpisodes.error.orEmpty()
    }

    private fun openEpisodes() {
        if (controller.current == null) return
        episodePanel.visibility = View.VISIBLE
        detailsArea.episodesVisible = true
        detailsArea.requestLayout()
        inlineEpisodes.load()
        episodePanel.focusCurrent()
    }

    private fun closeEpisodes() {
        episodePanel.visibility = View.GONE
        detailsArea.episodesVisible = false
        detailsArea.requestLayout()
        inlineEpisodes.cancelSelection()
    }

    private fun selectEpisode(index: Int) = inlineEpisodes.select(index)
    private fun retryEpisodes() = inlineEpisodes.retry()

    private val gestures =
        GestureDetector(
            context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent) = true

                override fun onLongPress(e: MotionEvent) {
                    temporarySpeed = true
                    playback.setSpeed(PlayerGestures.LONG_PRESS_SPEED)
                }

                override fun onSingleTapUp(e: MotionEvent): Boolean {
                    controller.togglePause()
                    return true
                }

                override fun onFling(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    velocityX: Float,
                    velocityY: Float,
                ): Boolean {
                    val delta = PlaybackInput.verticalFlingDelta(velocityY)
                    if (delta == 0) return false
                    flung = true
                    if (delta < 0) controller.previous() else controller.next()
                    animateSnap(delta)
                    return true
                }
            },
        )

    private var downY = 0f
    private var flung = false

    init {
        root.setBackgroundColor(TouchTheme.background)
        root.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (oldR > oldL && (r - l != oldR - oldL || b - t != oldB - oldT)) progress.cancel()
        }
        root.addView(videoArea, LinearLayout.LayoutParams(-1, 0, .55f))
        val details = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(quickSettings, LinearLayout.LayoutParams(-1, -2))
            addView(quickStatus, LinearLayout.LayoutParams(-1, -2))
            addView(caption, LinearLayout.LayoutParams(-1, -2))
        }
        root.addView(detailsArea.apply { addView(details) }, LinearLayout.LayoutParams(-1, -2))
        root.addView(episodePanel, LinearLayout.LayoutParams(-1, 0, .45f))
        applyPreferences()
        videoArea.addView(
            stage,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        controller.attachStage(stage)
        stage.isClickable = true
        stage.contentDescription = "推荐视频"
        stage.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.y
                    flung = false
                }
                MotionEvent.ACTION_UP -> {
                    // 第一页慢速下拉换一批；快速下滑仍由 onFling 切到上一部。
                    if (!temporarySpeed && !flung && state.index == 0 && event.y - downY > TouchTheme.dp(context, 96))
                        controller.refresh()
                }
            }
            val handled = gestures.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) restoreDefaultSpeed()
            handled
        }
        videoArea.addView(
            chips,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = TouchTheme.dp(context, 12)
            },
        )
        videoArea.addView(
            actions,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                marginEnd = TouchTheme.dp(context, 12)
            },
        )
        videoArea.addView(
            pauseIcon,
            FrameLayout.LayoutParams(TouchTheme.dp(context, 88), TouchTheme.dp(context, 88), Gravity.CENTER),
        )
        videoArea.addView(
            statusPanel,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
        renderSeries()
        paint()
    }

    override val view: View get() = root

    override fun onShow() {
        applyPreferences()
        if (!started) {
            started = true
            controller.start(true)
        } else controller.setForeground(true)
        paint()
    }

    override fun onHide() {
        progress.cancel()
        restoreDefaultSpeed()
        if (settingsOpen) host.sheet.dismiss()
        settingsOpen = false
        closeEpisodes()
        inlineEpisodes.background()
        controller.setForeground(false)
    }

    override fun onBack(): Boolean {
        if (settingsOpen && host.sheet.showing) {
            host.sheet.dismiss()
            settingsOpen = false
            return true
        }
        if (episodePanel.visibility != View.VISIBLE) return false
        closeEpisodes()
        return true
    }

    override fun close() {
        progress.cancel()
        restoreDefaultSpeed()
        if (settingsOpen) host.sheet.dismiss()
        inlineEpisodes.close()
        controller.close()
    }

    private fun renderSeries() {
        val series = controller.current
        if (inlineEpisodes.bind(series)) closeEpisodes()
        renderEpisodes()
        title.text = series?.title ?: "发现下一部好剧"
        val clip = controller.clip
        progress.bind(clip)
        meta.text =
            when {
                series == null -> "第一集试播"
                clip != null -> "${if (clip.trialEpisodeIndex == 1) "第一集试播" else "第 ${clip.trialEpisodeIndex} 集"} · 共 ${clip.episodeCount} 集"
                else -> listOf("第一集试播", series.badge, series.tags).filter(String::isNotBlank).joinToString(" · ")
            }
        intro.text =
            series?.description?.ifBlank { "喜欢就看全集，上滑换下一部。" }
                ?: "上滑刷下一部，点画面暂停，点看全集开始追。"
        paint()
    }

    private fun paint() {
        val series = controller.current
        val collected = series != null && host.library.favorite(series.id)
        favoriteButton.setImageResource(
            if (collected) R.drawable.touch_ic_heart_filled else R.drawable.touch_ic_heart,
        )
        favoriteButton.setColorFilter(if (collected) TouchTheme.accent else TouchTheme.text)
        favoriteButton.contentDescription = if (collected) "取消收藏" else "收藏"
        episodesButton.alpha = if (series != null) 1f else .4f
        commentsButton.alpha = if (series != null) 1f else .4f
        chips.select(
            when {
                state.recommendation -> 0
                state.category == DramaCategory.COMIC -> 1
                else -> 2
            },
        )
        pauseIcon.visibility =
            if (!playing && controller.clip != null) View.VISIBLE else View.GONE
        root.keepScreenOn = controller.active && controller.clip != null && playing
        renderStatus()
    }

    private fun renderStatus() {
        val message = statusMessage
        statusPanel.visibility = if (message.isNullOrBlank()) View.GONE else View.VISIBLE
        statusText.text = message ?: ""
        val failed = controller.isFailed
        retryButton.visibility = if (failed) View.VISIBLE else View.GONE
        statusWatchButton.visibility = if (failed) View.VISIBLE else View.GONE
    }

    private fun restoreDefaultSpeed() {
        if (!temporarySpeed) return
        temporarySpeed = false
        playback.setSpeed(host.library.playbackSpeed)
    }

    private fun applyPreferences() {
        val library = host.library
        if (!temporarySpeed) playback.setSpeed(library.playbackSpeed)
        playback.setFrameMode(library.frameMode)
        quickSettings.refresh()
        if (appliedQuality != library.maxQuality) {
            appliedQuality = library.maxQuality
            controller.changeQuality(appliedQuality)
            inlineEpisodes.refreshQuality()
        } else if (inlineEpisodes.qualityRefresh && !inlineEpisodes.busy && inlineEpisodes.error == null) {
            inlineEpisodes.refreshQuality()
        }
    }

    private fun chooseSetting(index: Int) {
        val library = host.library
        settingsOpen = true
        when (index) {
            0 -> host.sheet.choose("默认倍速", com.hongguotv.core.PlaybackSpeed.options.map(com.hongguotv.core.PlaybackSpeed::label), com.hongguotv.core.PlaybackSpeed.options.indexOf(library.playbackSpeed)) {
                settingsOpen = false
                library.playbackSpeed = com.hongguotv.core.PlaybackSpeed.options[it]
                applyPreferences()
            }
            1 -> host.sheet.choose("最高清晰度", com.hongguotv.core.PlaybackQuality.options.map { "${it}P" }, com.hongguotv.core.PlaybackQuality.options.indexOf(library.maxQuality)) {
                settingsOpen = false
                library.maxQuality = com.hongguotv.core.PlaybackQuality.options[it]
                applyPreferences()
            }
            2 -> host.sheet.choose("画面比例", com.hongguotv.core.VideoFrameMode.entries.map { it.label }, library.frameMode.ordinal) {
                settingsOpen = false
                library.frameMode = com.hongguotv.core.VideoFrameMode.entries[it]
                applyPreferences()
            }
        }
    }

    private fun selectCategory(index: Int) {
        controller.setCategory(
            when (index) {
                1 -> DramaCategory.COMIC
                2 -> DramaCategory.REAL
                else -> null
            },
        )
    }

    private fun toggleFavorite() {
        val series = controller.current ?: return
        host.toggleLocalFavorite(series)
        paint()
    }

    private fun openDetail() {
        val series = controller.current ?: return
        host.openDetail(series)
    }

    private fun animateSnap(direction: Int) {
        val offset = -direction * TouchTheme.dp(context, 28)
        caption.animate().translationY(offset.toFloat()).alpha(0.5f).setDuration(125).withEndAction {
            caption.animate().translationY(0f).alpha(1f).setDuration(125).start()
        }.start()
    }
}
