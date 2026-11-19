// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.touch

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.hongguotv.core.Series
import com.hongguotv.nativeapp.ArtworkLoader

/**
 * Poster grid for touch screens: 2:3 covers, paging, pull-to-refresh and
 * empty/error states. Television keeps using [com.hongguotv.nativeapp.ContinuousCatalogView].
 */
internal class PosterGridView(context: Context, private val host: TouchHost) : FrameLayout(context) {
    var onOpen: (Series) -> Unit = {}
    var onLongPress: (Series, View) -> Unit = { _, _ -> }
    var onNearEnd: () -> Unit = {}
    var onRefresh: () -> Unit = {}
    var onRetry: () -> Unit = {}

    private val items = mutableListOf<Series>()
    private var hasMore = false
    private var badge: (Series) -> String? = { null }
    private var nearEndFired = false
    private var stateView: View? = null
    private var lastFirst = -1
    private var lastTop = 0
    private var direction = 0
    private var stationaryCheck = false
    private var checkPosted = false
    private val pageStatus = TextView(context).apply {
        contentDescription = "分页状态"
        gravity = Gravity.CENTER
        setTextColor(TouchTheme.muted)
        setBackgroundColor(TouchTheme.surface)
        textSize = TouchTheme.TEXT_SECONDARY
        minHeight = TouchTheme.dp(context, 48)
        setPadding(TouchTheme.dp(context, 12), TouchTheme.dp(context, 8), TouchTheme.dp(context, 12), TouchTheme.dp(context, 8))
        visibility = View.GONE
        setOnClickListener { onRetry() }
    }

    internal val itemCount: Int get() = items.size

    internal val scrollListener =
        object : AbsListView.OnScrollListener {
            override fun onScroll(
                view: AbsListView?,
                firstVisibleItem: Int,
                visibleItemCount: Int,
                totalItemCount: Int,
            ) {
                val list = view ?: return
                if (list.childCount == 0 || visibleItemCount <= 0 || totalItemCount <= 0) return
                val top = list.getChildAt(0).top
                direction = when {
                    lastFirst < 0 -> 0
                    firstVisibleItem > lastFirst || firstVisibleItem == lastFirst && top < lastTop -> 1
                    firstVisibleItem < lastFirst || firstVisibleItem == lastFirst && top > lastTop -> -1
                    else -> direction
                }
                lastFirst = firstVisibleItem
                lastTop = top
                scheduleEndCheck()
            }

            override fun onScrollStateChanged(view: AbsListView?, state: Int) = Unit
        }

    private val grid =
        PullGridView(context).apply {
            numColumns = WindowClass.gridColumns(context.resources.configuration.screenWidthDp)
            columnWidth = TouchTheme.dp(context, 120)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            horizontalSpacing = TouchTheme.dp(context, 12)
            verticalSpacing = TouchTheme.dp(context, 12)
            clipToPadding = false
            setPadding(
                TouchTheme.dp(context, 16),
                TouchTheme.dp(context, 8),
                TouchTheme.dp(context, 16),
                TouchTheme.dp(context, 16),
            )
            setSelector(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            adapter = CardAdapter()
            onItemClickListener =
                AdapterView.OnItemClickListener { _, _, position, _ ->
                    items.getOrNull(position)?.let(onOpen)
                }
            onItemLongClickListener =
                AdapterView.OnItemLongClickListener { _, child, position, _ ->
                    val series = items.getOrNull(position) ?: return@OnItemLongClickListener false
                    onLongPress(series, child)
                    true
                }
            setOnScrollListener(scrollListener)
            onViewportChanged = { changed ->
                if (changed) stationaryCheck = true
                scheduleEndCheck()
            }
            onPullRefresh = {
                clearOverlay()
                onRefresh()
            }
        }

    init {
        addView(grid, LayoutParams(-1, -1))
        addView(pageStatus, LayoutParams(-1, -2, Gravity.BOTTOM))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = View.MeasureSpec.getSize(widthMeasureSpec)
        val columns = WindowClass.gridColumns((width / resources.displayMetrics.density).toInt())
        if (grid.numColumns != columns) { grid.numColumns = columns; stationaryCheck = true }
        var footer = 0
        if (pageStatus.visibility == View.VISIBLE) {
            measureChild(pageStatus, widthMeasureSpec, heightMeasureSpec)
            footer = pageStatus.measuredHeight
        }
        (grid.layoutParams as LayoutParams).bottomMargin = footer
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** Defer until GridView has laid out its actual last row, not adapter counts alone. */
    private fun scheduleEndCheck() {
        if (checkPosted) return
        checkPosted = true
        post {
            checkPosted = false
            val allowStationary = stationaryCheck
            stationaryCheck = false
            if (!hasMore || nearEndFired || visibility != View.VISIBLE || grid.visibility != View.VISIBLE || grid.height <= 0 || grid.childCount == 0) return@post
            val last = grid.getChildAt(grid.childCount - 1)
            // With clipToPadding=false, the padding is part of the visible viewport.
            val viewportBottom = grid.height - if (grid.clipToPadding) grid.paddingBottom else 0
            val atEnd = grid.lastVisiblePosition == items.lastIndex && last.bottom <= viewportBottom + 1
            if (!atEnd || direction < 0 && !allowStationary) return@post
            if (direction == 0 && !allowStationary) return@post
            nearEndFired = true
            onNearEnd()
        }
    }

    fun recheck() {
        nearEndFired = false
        stationaryCheck = true
        scheduleEndCheck()
    }

    fun showMoreLoading() { showPageStatus("正在加载更多…", false) }
    fun showMoreError() { showPageStatus("加载失败，点此重试", true) }
    private fun showPageStatus(message: String, retry: Boolean) {
        pageStatus.text = message
        pageStatus.isEnabled = retry
        pageStatus.visibility = View.VISIBLE
        requestLayout()
    }

    fun showLoading() {
        hasMore = false
        nearEndFired = false
        pageStatus.visibility = View.GONE
        clearOverlay()
        grid.visibility = View.INVISIBLE
        val loading = ProgressBar(context)
        stateView = loading
        addView(loading, LayoutParams(TouchTheme.dp(context, 40), TouchTheme.dp(context, 40), Gravity.CENTER))
    }

    fun show(items: List<Series>, hasMore: Boolean, badge: (Series) -> String? = { null }) {
        clearOverlay()
        this.badge = badge
        this.items.clear()
        this.items += items.distinctBy { it.id }
        this.hasMore = hasMore && this.items.isNotEmpty()
        nearEndFired = false
        lastFirst = -1
        direction = 0
        stationaryCheck = true
        pageStatus.visibility = View.GONE
        grid.setSelection(if (this.items.isEmpty()) AdapterView.INVALID_POSITION else 0)
        grid.visibility = View.VISIBLE
        (grid.adapter as CardAdapter).notifyDataSetChanged()
    }

    fun append(items: List<Series>, hasMore: Boolean): Int {
        val ids = this.items.mapTo(mutableSetOf()) { it.id }
        val added = items.filter { ids.add(it.id) }
        this.items += added
        this.hasMore = hasMore && added.isNotEmpty()
        nearEndFired = false
        stationaryCheck = true
        pageStatus.visibility = View.GONE
        (grid.adapter as CardAdapter).notifyDataSetChanged()
        requestLayout()
        return added.size
    }

    fun showEmpty(message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        showState(emptyState(context, message, actionLabel, onAction))
    }

    fun showError(message: String) {
        showState(emptyState(context, message, "重试") { onRetry() })
    }

    fun relayout() {
        grid.numColumns = WindowClass.gridColumns(context.resources.configuration.screenWidthDp)
        grid.requestLayout()
    }

    private fun showState(state: View) {
        clearOverlay()
        hasMore = false
        pageStatus.visibility = View.GONE
        grid.visibility = View.GONE
        stateView = state
        addView(state, LayoutParams(-1, -1, Gravity.CENTER))
    }

    private fun clearOverlay() {
        stateView?.let { removeView(it) }
        stateView = null
    }

    private inner class CardAdapter : BaseAdapter() {
        override fun getCount() = items.size

        override fun getItem(position: Int): Any = items[position]

        override fun getItemId(position: Int) = items[position].id.hashCode().toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val card = (convertView as? LinearLayout) ?: newCard()
            val series = items[position]
            card.tag = series
            val image = card.getChildAt(0) as ImageView
            image.contentDescription = series.title
            host.artwork.load(image, series.cover, ArtworkLoader.PRIORITY_VISIBLE)
            (card.getChildAt(1) as TextView).text = series.title
            val subtitle = badge(series) ?: series.badge.ifBlank { series.tags }
            val caption = card.getChildAt(2) as TextView
            caption.text = subtitle
            caption.visibility = if (subtitle.isBlank()) View.GONE else View.VISIBLE
            return card
        }

        private fun newCard(): LinearLayout =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams =
                    AbsListView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                addView(PosterImage(context), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(
                    TextView(context).apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTextColor(TouchTheme.text)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, TouchTheme.dp(context, 6), 0, 0)
                    },
                )
                addView(
                    TextView(context).apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, TouchTheme.TEXT_MIN)
                        setTextColor(TouchTheme.muted)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                )
            }
    }

    /** 2:3 portrait cover, matching the short-drama poster ratio. */
    private class PosterImage(context: Context) : ImageView(context) {
        init {
            scaleType = ScaleType.CENTER_CROP
            background = TouchTheme.pressable(context, TouchTheme.raised)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            super.onMeasure(
                widthMeasureSpec,
                MeasureSpec.makeMeasureSpec(width * 3 / 2, MeasureSpec.EXACTLY),
            )
        }
    }

    /** GridView that reports a downward pull at the top instead of scrolling. */
    private class PullGridView(context: Context) : GridView(context) {
        var onPullRefresh: () -> Unit = {}
        var onViewportChanged: (Boolean) -> Unit = {}
        private var startedAtTop = false
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            onViewportChanged(changed)
        }
        private var startY = 0f
        private var pulling = false

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = event.y
                    startedAtTop = !canScrollVertically(-1)
                    pulling = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (startedAtTop && !canScrollVertically(-1) && event.y - startY > TouchTheme.dp(context, 64)) {
                        pulling = true
                        return true
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (pulling) {
                        pulling = false
                        if (event.y - startY > TouchTheme.dp(context, 64) && !canScrollVertically(-1)) onPullRefresh()
                        return true
                    }
                }
                MotionEvent.ACTION_CANCEL -> { pulling = false; startedAtTop = false }
            }
            return super.onTouchEvent(event)
        }
    }
}
