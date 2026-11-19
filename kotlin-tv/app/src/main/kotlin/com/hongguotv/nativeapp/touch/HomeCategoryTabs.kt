// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.touch

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Paint
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Home-only fine text tabs. Other screens retain their segmented controls. */
@SuppressLint("ViewConstructor") // Programmatic-only: requires live selection state and callback.
internal class HomeCategoryTabs(
    context: Context,
    private val labels: List<String>,
    selected: Int,
    private val onSelect: (Int) -> Unit,
) : LinearLayout(context) {
    private val measuringPaint = Paint()
    private var selectedIndex = selected.coerceIn(labels.indices)
    private val texts = mutableListOf<TextView>()
    private val indicators = mutableListOf<View>()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(TouchTheme.dp(context, 12), 0, TouchTheme.dp(context, 12), TouchTheme.dp(context, 4))
        labels.forEachIndexed { index, label ->
            val column = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            val text = TextView(context).apply {
                this.text = label
                contentDescription = label
                gravity = Gravity.CENTER
                minimumHeight = TouchTheme.dp(context, TouchTheme.MIN_TARGET_DP)
                setPadding(TouchTheme.dp(context, 4), 0, TouchTheme.dp(context, 4), 0)
                setOnClickListener { select(index) }
            }
            val underline = View(context).apply { setBackgroundColor(TouchTheme.accent) }
            column.addView(text, LayoutParams(-1, -2))
            column.addView(underline, LayoutParams(TouchTheme.dp(context, 24), TouchTheme.dp(context, 2)))
            column.setOnClickListener { select(index) }
            texts += text
            indicators += underline
            addView(column, LayoutParams(0, -2, 1f))
        }
        render()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val cellWidth = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight) / labels.size
        texts.forEach { text ->
            val preferred = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TouchTheme.TEXT_BODY, resources.displayMetrics)
            val minimum = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TouchTheme.TEXT_MIN, resources.displayMetrics)
            measuringPaint.set(text.paint)
            measuringPaint.textSize = preferred
            val available = (cellWidth - text.paddingLeft - text.paddingRight).coerceAtLeast(1)
            val required = measuringPaint.measureText(text.text.toString()).coerceAtLeast(1f)
            val fitted = (preferred * available / required).coerceIn(minimum, preferred)
            text.setTextSize(TypedValue.COMPLEX_UNIT_PX, fitted)
            // At extreme font scales/narrow multi-windows, wrap instead of clipping
            // or making the user's accessibility font arbitrarily tiny.
            text.maxLines = if (text.paint.measureText(text.text.toString()) > available) Int.MAX_VALUE else 1
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun select(index: Int) {
        if (index !in labels.indices) return
        val changed = selectedIndex != index
        selectedIndex = index
        render()
        if (changed) onSelect(index)
    }

    private fun render() {
        texts.forEachIndexed { index, text ->
            val selected = index == selectedIndex
            text.isSelected = selected
            text.setTextColor(if (selected) TouchTheme.accent else TouchTheme.muted)
            indicators[index].visibility = if (selected) View.VISIBLE else View.INVISIBLE
        }
    }
}
