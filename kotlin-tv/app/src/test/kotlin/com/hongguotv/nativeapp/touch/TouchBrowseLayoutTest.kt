package com.hongguotv.nativeapp.touch

import android.app.Activity
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.hongguotv.core.*
import com.hongguotv.nativeapp.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26], qualifiers = "w411dp-h891dp-port-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class TouchBrowseLayoutTest {
    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun layout(v: View, width: Int, height: Int) {
        v.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, width, height)
    }
    private fun cases(check: (Activity, Int, Int) -> Unit) {
        val windows = buildList {
            for (width in listOf(360, 411, 600, 800)) {
                for (scale in listOf(1f, 1.3f, 2f)) {
                    add(Triple(width, maxOf(800, width * 8 / 5), scale)) // portrait
                    add(Triple(width, maxOf(240, width * 3 / 5), scale)) // landscape/multi-window
                }
            }
            addAll(listOf(Triple(960, 600, 1.3f), Triple(320, 640, 2f), Triple(240, 600, 2.5f)))
        }
        for ((w, h, scale) in windows) {
            RuntimeEnvironment.setQualifiers("w${w}dp-h${h}dp-${if(w < h) "port" else "land"}-mdpi")
            val controller = Robolectric.buildActivity(Activity::class.java).setup()
            val activity = controller.get()
            val config = android.content.res.Configuration(activity.resources.configuration).apply { fontScale = scale }
            activity.resources.updateConfiguration(config, activity.resources.displayMetrics.apply { scaledDensity = density * scale })
            assertEquals(scale, activity.resources.configuration.fontScale, 0.001f)
            try { check(activity, w, h) } catch (e: AssertionError) { throw AssertionError("${w}x${h}dp font=$scale: ${e.message}", e) }
            finally { controller.pause().stop().destroy() }
        }
    }
    @Test fun navigationIsBottomHorizontalWithNoSidebarSpaceAtEveryWidth() = cases { activity, width, height ->
        val host = FakeTouchHost(activity)
        val root = FrameLayout(activity).apply { fitsSystemWindows = true }
        activity.setContentView(root)
        val shell = TouchShell(host, root) { _, _ -> object : TouchPage {
            override val view = FrameLayout(activity)
            override fun onShow() = Unit
            override fun onHide() = Unit
            override fun onBack() = false
            override fun close() = Unit
        } }
        try {
            shell.show(TouchTab.Home)
            root.dispatchApplyWindowInsets(WindowInsets::class.java.getConstructor(Rect::class.java).newInstance(Rect(0, 24, 0, 24)))
            layout(root, width, height)
            val bar = root.getChildAt(1) as LinearLayout
            val content = root.getChildAt(0)
            assertEquals("navigation must stay horizontal, including tablets", LinearLayout.HORIZONTAL, bar.orientation)
            assertEquals(4, bar.childCount)
            assertEquals(root.paddingLeft, bar.left)
            assertEquals(width - root.paddingRight, bar.right)
            assertEquals(height - root.paddingBottom, bar.bottom)
            assertTrue("system gesture inset must be reserved", root.paddingBottom >= 24)
            assertEquals("no old80dp rail gutter", root.paddingLeft, content.left)
            assertEquals(width - root.paddingRight, content.right)
            assertEquals("content must stop above navigation", bar.top, content.bottom)
            for (label in views(bar).filterIsInstance<TextView>()) {
                assertTrue(label.layout.getLineWidth(0) <= label.width + 1)
                assertEquals(0, label.layout.getEllipsisCount(0))
                assertTrue("label is not vertically clipped", label.top >= 0 && label.bottom <= (label.parent as View).height)
                assertTrue("icon+label fit within bar height", (label.parent as View).height <= bar.height - bar.paddingTop - bar.paddingBottom)
            }
            for (name in listOf("找剧", "追剧", "我的", "首页")) assertTrue(views(bar).single { it.contentDescription == name }.performClick())
            assertEquals(TouchTab.Home, shell.currentTab)
        } finally { shell.close(); host.destroy() }
    }
    private class Backend : FeedBackend {
        override fun catalog(category: DramaCategory, page: Int) = CatalogPage(emptyList(), false)
        override fun detail(series: Series) = Detail(series, listOf("1"))
        override fun prepare(detail: Detail): TrialClip = error("No live playback in layout test")
        override fun close() = Unit
    }
    private class Playback(activity: Activity) : TrialPlayback {
        override val view = View(activity)
        override var status: ((TrialStatus) -> Unit)? = null
        override fun load(clip: TrialClip, position: Long, autoplay: Boolean) = Unit
        override fun pause() = Unit
        override fun resume() = Unit
        override fun restart() = Unit
        override fun position() = 0L
        override fun clear() = Unit
        override fun release() = Unit
    }
    @Test fun categoryTextHasSpaceNoEllipsisAndSwitchesUsingRealClicks() = cases { activity, width, height ->
        val host = FakeTouchHost(activity)
        val state = DramaFeedState()
        val page = HomePage(host, state, Backend(), Playback(activity), autoPreview = false)
        try {
            activity.setContentView(page.view)
            layout(page.view, width, height)
            val categories = views(page.view).filterIsInstance<TextView>().filter { it.text.toString() in listOf("推荐", "漫剧", "真人剧") }
            assertEquals(3, categories.size)
            val row = generateSequence(categories.first().parent as? View) { it.parent as? View }.first { v -> categories.all { category -> generateSequence(category as View?) { it.parent as? View }.any { it === v } } }
            assertTrue("home category row must use available width, not shrink to text pill", row.width >= width - 48)
            assertNull("home tabs have no pill background", row.background)
            for (label in categories) {
                val textLayout = label.layout
                assertNotNull(textLayout)
                for (line in 0 until textLayout.lineCount) {
                    assertEquals("category must not ellipsize", 0, textLayout.getEllipsisCount(line))
                    assertTrue("category glyphs must fit allocated width", textLayout.getLineWidth(line) <= label.width - label.compoundPaddingLeft - label.compoundPaddingRight + 1)
                }
                assertEquals(label.text.length, textLayout.getLineEnd(textLayout.lineCount - 1))
                assertTrue(label.right <= (label.parent as View).width)
                val column = label.parent as ViewGroup
                assertEquals("each category has a fine underline rather than a capsule", 2, column.childCount)
                val underline = column.getChildAt(1)
                assertTrue(underline.height > 0 && underline.height <= 3)
                assertEquals(column.width / 2f, (underline.left + underline.right) / 2f, 1f)
                assertEquals(if (label.isSelected) View.VISIBLE else View.INVISIBLE, underline.visibility)
            }
            categories.single { it.text == "漫剧" }.performClick()
            assertTrue(categories.single { it.text == "漫剧" }.isSelected)
            assertEquals(View.VISIBLE, (categories.single { it.text == "漫剧" }.parent as ViewGroup).getChildAt(1).visibility)
            assertFalse(categories.single { it.text == "推荐" }.isSelected)
            assertEquals(DramaCategory.COMIC, state.category)
            assertFalse(state.recommendation)
            categories.single { it.text == "真人剧" }.performClick()
            assertEquals(DramaCategory.REAL, state.category)
            categories.single { it.text == "推荐" }.performClick()
            assertTrue(state.recommendation)
        } finally { page.close(); host.destroy() }
    }
}
