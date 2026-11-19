// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.touch

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.hongguotv.core.PlaybackSpeed
import com.hongguotv.nativeapp.Library

/** Three existing preferences, not a claim about the actual stream's resolution. */
internal class HomeQuickSettings(context: Context, private val library: Library, choose: (Int) -> Unit) : LinearLayout(context) {
    private val labels = listOf("默认倍速", "最高清晰度", "画面比例")
    private val controls = labels.mapIndexed { index, label ->
        TextView(context).apply {
            contentDescription = label
            gravity = Gravity.CENTER
            setTextColor(TouchTheme.text)
            textSize = 12f
            minHeight = TouchTheme.dp(context, 48)
            setPadding(TouchTheme.dp(context, 3), TouchTheme.dp(context, 4), TouchTheme.dp(context, 3), TouchTheme.dp(context, 4))
            background = TouchTheme.pressable(context, TouchTheme.background)
            setOnClickListener { choose(index) }
        }
    }
    init {
        orientation = HORIZONTAL
        contentDescription = "视频快捷设置"
        controls.forEach { addView(it, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)) }
        refresh()
    }
    fun refresh() {
        val values = listOf(PlaybackSpeed.label(library.playbackSpeed), "${library.maxQuality}P", library.frameMode.label)
        controls.forEachIndexed { index, view -> view.text = context.getString(com.hongguotv.nativeapp.R.string.home_quick_setting_value, labels[index], values[index]) }
    }
}

/** Scroll large fonts/expanded synopsis rather than collapse the remaining video. */
internal class HomeDetailsArea(context: Context) : ScrollView(context) {
    var episodesVisible = false
    init { isFillViewport = false }
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = View.MeasureSpec.getSize(heightMeasureSpec)
        val cap = if (episodesVisible) available / 5 else maxOf(available / 3, minOf(TouchTheme.dp(context, 64), available / 2))
        super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST))
    }
}
