// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.touch

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import com.hongguotv.core.Detail

/** Only the episode picker: the whole region scrolls even in a short landscape window. */
@SuppressLint("ViewConstructor") // Programmatic selection callbacks, never XML-inflated.
internal class InlineEpisodePanel(
    context: Context,
    private val onClose: () -> Unit,
    private val onSelect: (Int) -> Unit,
    private val onRetry: () -> Unit,
) : ScrollView(context) {
    private val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private var detail: Detail? = null
    private var current = 0
    private var group = 0
    private var busy = false
    private var status: String? = null
    private var error = false

    init {
        contentDescription = "首页选集面板"
        visibility = View.GONE
        setBackgroundColor(TouchTheme.surface)
        addView(column, LayoutParams(-1, -2))
    }

    fun render(detail: Detail?, current: Int, busy: Boolean, status: String?, error: Boolean) {
        if (detail?.series?.id != this.detail?.series?.id || current != this.current) group = current / 20
        this.detail = detail
        this.current = current
        this.busy = busy
        this.status = status
        this.error = error
        renderContent()
    }

    fun focusCurrent() { group = current / 20; renderContent(); scrollTo(0, 0) }

    private fun renderContent() {
        column.removeAllViews()
        column.setPadding(dp(context, 12), dp(context, 4), dp(context, 12), dp(context, 12))
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(context).apply {
            text = "选集"
            setTextColor(TouchTheme.text)
            textSize = TouchTheme.TEXT_BODY
            gravity = Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(chip(context, "关闭选集", false, onClose))
        column.addView(header)
        val message = TextView(context).apply {
            text = status ?: ""
            contentDescription = "选集状态"
            textSize = TouchTheme.TEXT_SECONDARY
            setTextColor(TouchTheme.muted)
            visibility = if (status == null) View.GONE else View.VISIBLE
        }
        column.addView(message)
        if (error) column.addView(chip(context, "重试选集", false, onRetry))
        val full = detail ?: return
        // Same Detail.episodes indices and20-item groups as the touch DetailPage.
        val groups = full.episodes.indices.step(20).map { it to minOf(it + 19, full.episodes.lastIndex) }
        if (groups.isEmpty()) return
        group = group.coerceIn(groups.indices)
        val strip = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        groups.forEachIndexed { index, range ->
            strip.addView(chip(context, "${range.first + 1}–${range.second + 1}", index == group) {
                group = index
                renderContent()
            }.apply { contentDescription = "第 ${range.first + 1} 至 ${range.second + 1} 集分组" })
        }
        column.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
        }, LinearLayout.LayoutParams(-1, -2))
        (groups[group].first..groups[group].second).toList().chunked(5).forEach { indices ->
            val row = LinearLayout(context)
            indices.forEach { index ->
                val selected = index == current
                val available = full.episodes[index].isNotBlank()
                val cell = TextView(context).apply {
                    text = "${index + 1}" + if (selected) "\n当前" else ""
                    contentDescription = "第 ${index + 1} 集"
                    gravity = Gravity.CENTER
                    textSize = TouchTheme.TEXT_BODY
                    minimumHeight = dp(context, TouchTheme.MIN_TARGET_DP)
                    setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4))
                    isSelected = selected
                    isEnabled = available && !busy
                    alpha = if (available) 1f else .4f
                    setTextColor(if (selected) TouchTheme.accent else TouchTheme.text)
                    background = TouchTheme.pressable(context, if (selected) Color.argb(50, 255, 120, 68) else TouchTheme.raised, 8)
                    setOnClickListener { if (available && !this@InlineEpisodePanel.busy) onSelect(index) }
                }
                row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3)) })
            }
            repeat(5 - indices.size) { row.addView(Space(context), LinearLayout.LayoutParams(0, 1, 1f)) }
            column.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
    }
}
