// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.touch

import android.annotation.SuppressLint
import android.content.Context
import android.util.TypedValue
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import com.hongguotv.nativeapp.TrialClip
import kotlin.math.abs

/** Keeps the original 3dp line; preview/knob paint into the caption's existing whitespace. */
@SuppressLint("ViewConstructor") // Programmatic-only: requires the current controller callbacks.
internal class HomeProgressView(
    context: Context,
    private val begin: () -> FeedController.SeekSession?,
    private val commit: (FeedController.SeekSession, Long) -> Boolean,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bubbleBounds = RectF()
    private var previewText = ""
    private var clip: TrialClip? = null
    private var session: FeedController.SeekSession? = null
    private var positionMs = 0L
    private var durationMs = 0L
    private var targetMs = 0L
    private var seekable = false
    val dragging: Boolean get() = session != null

    init { contentDescription = "首页播放进度"; isEnabled = false }

    fun bind(value: TrialClip?) {
        if (clip === value) return
        cancel()
        clip = value
        positionMs = 0
        durationMs = 0
        seekable = false
        isEnabled = false
        invalidate()
    }

    fun timeline(position: Long, duration: Long, enabled: Boolean) {
        positionMs = position.coerceAtLeast(0)
        if (dragging && (duration != durationMs || !enabled)) cancel()
        durationMs = duration.coerceAtLeast(0)
        seekable = enabled && durationMs > 0
        isEnabled = seekable
        describe()
        invalidate()
    }

    fun start(x: Float): Boolean {
        cancel()
        if (!seekable || width <= paddingLeft + paddingRight) return false
        val next = begin() ?: return false
        if (next.durationMs != durationMs) return false
        session = next
        move(x)
        return true
    }

    fun move(x: Float) {
        val current = session ?: return
        val width = width - paddingLeft - paddingRight
        if (width <= 0) { cancel(); return }
        val fraction = ((x - paddingLeft).toDouble() / width).coerceIn(0.0, 1.0)
        targetMs = (fraction * current.durationMs).toLong().coerceIn(0, current.durationMs)
        describe()
        invalidate()
    }

    fun finish(x: Float): Boolean {
        move(x)
        val previous = session ?: return false
        val target = targetMs
        session = null
        val committed = commit(previous, target)
        if (committed) positionMs = target
        describe()
        invalidate()
        return committed
    }

    fun cancel() {
        session = null
        describe()
        invalidate()
    }

    private fun describe() {
        previewText = if (dragging) PlayerGestures.bubble(targetMs, durationMs) else ""
        contentDescription = if (dragging) "首页播放进度 · $previewText" else "首页播放进度"
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldw != 0 && (w != oldw || h != oldh)) cancel()
    }

    override fun onDetachedFromWindow() { cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = paddingLeft.toFloat()
        val right = (width - paddingRight).toFloat()
        if (right <= left) return
        val y = height / 2f
        val position = if (dragging) targetMs else positionMs
        val fraction = if (durationMs > 0) (position.toDouble() / durationMs).coerceIn(0.0, 1.0) else 0.0
        val x = left + ((right - left) * fraction).toFloat()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = TouchTheme.dp(context, if (dragging) 5 else 3).toFloat()
        paint.strokeCap = Paint.Cap.BUTT
        paint.color = TouchTheme.muted
        paint.alpha = 90
        canvas.drawLine(left, y, right, y, paint)
        paint.color = TouchTheme.accent
        paint.alpha = 255
        canvas.drawLine(left, y, x, y, paint)
        if (!dragging) return
        paint.style = Paint.Style.FILL
        canvas.drawCircle(x, y, TouchTheme.dp(context, 7).toFloat(), paint)
        val text = previewText
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        val inset = TouchTheme.dp(context, 8).toFloat()
        val bubbleWidth = (paint.measureText(text) + inset * 2).coerceAtMost(right - left)
        val bubbleLeft = (x - bubbleWidth / 2).coerceIn(left, right - bubbleWidth)
        val bottom = y - TouchTheme.dp(context, 12)
        val top = bottom - TouchTheme.dp(context, 28)
        paint.color = TouchTheme.surface
        bubbleBounds.set(bubbleLeft, top, bubbleLeft + bubbleWidth, bottom)
        canvas.drawRoundRect(bubbleBounds, inset, inset, paint)
        paint.color = TouchTheme.text
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(text, bubbleLeft + bubbleWidth / 2, (top + bottom - paint.ascent() - paint.descent()) / 2, paint)
        paint.textAlign = Paint.Align.LEFT
    }
}

/**
 * A 48dp-high gesture region, bounded by this caption (never bottom navigation).
 * Its small overlap with the description only captures a deliberate horizontal drag:
 * description taps and vertical scrolling still belong to the original child/ScrollView.
 */
@SuppressLint("ViewConstructor") // Programmatic-only: wraps the existing caption children.
internal class HomeProgressCaption(
    context: Context,
    private val progress: HomeProgressView,
    private val description: View,
) : LinearLayout(context) {
    private var downX = 0f
    private var downY = 0f
    private var armed = false
    private var tracking = false
    private var horizontal = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    init {
        clipChildren = false
        clipToPadding = false
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                progress.cancel()
                downX = event.x
                downY = event.y
                armed = progress.isEnabled && event.x >= progress.left && event.x <= progress.right &&
                    event.y >= height - TouchTheme.dp(context, TouchTheme.MIN_TARGET_DP) && event.y < height
                tracking = false
                horizontal = false
                // Decide intent here before ScrollView can grab a mostly-horizontal
                // first MOVE simply because the finger also drifted vertically.
                if (armed) parent?.requestDisallowInterceptTouchEvent(true)
                if (armed && event.y >= description.bottom) {
                    tracking = progress.start(event.x - progress.left)
                    return tracking
                }
            }
            MotionEvent.ACTION_MOVE -> if (armed) {
                val dx = event.x - downX
                val dy = event.y - downY
                if (abs(dy) > slop && abs(dy) > abs(dx)) {
                    armed = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                } else if (PlayerGestures.isHorizontalDrag(dx, dy, slop)) {
                    tracking = progress.start(downX - progress.left)
                    horizontal = tracking
                    if (tracking) return true
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_DOWN -> {
                armed = false
                progress.cancel()
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return super.onInterceptTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!tracking) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (!horizontal && abs(dy) > slop && abs(dy) > abs(dx)) {
                    progress.cancel()
                    tracking = false
                    armed = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                if (PlayerGestures.isHorizontalDrag(dx, dy, slop)) horizontal = true
                progress.move(event.x - progress.left)
            }
            MotionEvent.ACTION_UP -> {
                if (progress.finish(event.x - progress.left)) performClick()
                tracking = false
                armed = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                progress.cancel()
                tracking = false
                armed = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldw != 0 && (w != oldw || h != oldh)) progress.cancel()
    }
}
