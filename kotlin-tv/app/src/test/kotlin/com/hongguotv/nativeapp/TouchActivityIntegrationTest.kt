package com.hongguotv.nativeapp

import android.graphics.Color
import android.widget.TextView
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.Gravity
import org.robolectric.shadows.ShadowDialog
import android.view.View
import android.view.ViewGroup
import com.hongguotv.core.Detail
import com.hongguotv.core.Series
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26], qualifiers = "w411dp-h891dp-port-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class TouchActivityIntegrationTest {
    private fun get(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
    private fun set(target: Any, name: String, value: Any) = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
    private fun find(root: View, description: String): View? {
        if (root.contentDescription?.toString() == description) return root
        if (root is ViewGroup) for (i in 0 until root.childCount) find(root.getChildAt(i), description)?.let { return it }
        return null
    }
    private fun showCatalog(activity: MainActivity) = MainActivity::class.java.getDeclaredMethod("showCatalog", Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(activity, false, false, false)
    private fun exercise(initialWide: Boolean) {
        val expectedNavigation = "底部导航"
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val activity = controller.get()
        try {
            val library = get(activity, "library") as Library
            (get(library, "loader") as ExecutorService).submit {}.get(5, TimeUnit.SECONDS)
            (get(get(activity, "cloudAccount")!!, "worker") as ExecutorService).submit {}.get(5, TimeUnit.SECONDS)
            ShadowLooper.idleMainLooper()
            library.homeAutoplay = false
            set(activity, "tab", 6)
            showCatalog(activity)
            val root = get(activity, "root") as View
            val navigation = find(root, expectedNavigation)
            assertNotNull("non-TV must mount complete touch navigation, not legacy TV patches", navigation)
            assertEquals(4, (navigation as ViewGroup).childCount)
            fun labels(v: View): List<TextView> = if (v is ViewGroup) (0 until v.childCount).flatMap { labels(v.getChildAt(it)) } else if (v is TextView) listOf(v) else emptyList()
            assertEquals("touch selected tab must retain its original accent", Color.rgb(255, 120, 68), labels(navigation).single { it.text.toString() == "我的" }.currentTextColor)
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR, activity.requestedOrientation)
            assertEquals("touch status bar must retain original background", Color.rgb(11, 15, 21), activity.window.statusBarColor)
            assertEquals(Color.rgb(11, 15, 21), activity.window.navigationBarColor)
            for (label in listOf("追剧", "找剧", "我的", "首页")) {
                assertTrue("tab $label must accept a real click", find(root, label)!!.performClick())
                assertNotNull(find(root, expectedNavigation))
            }
            set(activity, "homeFeedIdentity", "integration-stale-account")
            val accountGeneration = get(activity, "generation") as Int
            (get(activity, "cloudAccount") as AccountController).onHistoryChanged!!.invoke()
            assertTrue("account recommendation change must refresh touch Home (legacy tab 0), not TV-only tab 8", (get(activity, "generation") as Int) > accountGeneration)
            val shell = get(activity, "touchShell")
            val playerBefore = get(activity, "player")
            RuntimeEnvironment.setQualifiers(if (!initialWide) "w1280dp-h800dp-land-mdpi" else "w411dp-h891dp-port-mdpi")
            activity.onConfigurationChanged(Configuration(activity.resources.configuration))
            assertSame(shell, get(activity, "touchShell"))
            assertSame(playerBefore, get(activity, "player"))
            assertNotNull(find(root, "底部导航"))
            set(activity, "detail", Detail(Series("integration-fixture", "触控集成验证"), listOf("episode-1", "episode-2")))
            MainActivity::class.java.getDeclaredMethod("showDetail", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(activity, false)
            assertNotNull("detail must be the touch DetailPage", find(root, "开始观看"))
            root.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1280, 1600)
            assertNotNull(find(root, "第 1 集"))
            MainActivity::class.java.getDeclaredMethod("playEpisode", Int::class.javaPrimitiveType, Long::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(activity, 0, 12345L, true, false, false, false, false)
            assertNotNull("formal playback must install touch chrome", get(activity, "playerChrome"))
            val videoView = get(activity, "playerView")
            assertNotNull(videoView)
            val generationBefore = get(activity, "generation")
            val autoplayBefore = get(activity, "requestedAutoplay")
            assertTrue(find(root, "选集")!!.performClick())
            val dialog = ShadowDialog.getLatestDialog()
            assertTrue(dialog.isShowing)
            assertEquals("opening touch episodes must not pause playback", autoplayBefore, get(activity, "requestedAutoplay"))
            val gravity = dialog.window!!.attributes.gravity
            assertTrue(if (!initialWide) gravity and Gravity.CENTER != 0 else gravity and Gravity.BOTTOM != 0)
            dialog.onBackPressed()
            assertFalse(dialog.isShowing)
            RuntimeEnvironment.setQualifiers(if (!initialWide) "w411dp-h891dp-port-mdpi" else "w1280dp-h800dp-land-mdpi")
            activity.onConfigurationChanged(Configuration(activity.resources.configuration))
            assertSame("rotation must not reconstruct the video view", videoView, get(activity, "playerView"))
            assertEquals("rotation must not restart preparation", generationBefore, get(activity, "generation"))
            assertEquals(12345L, get(activity, "startPosition"))
            assertEquals(autoplayBefore, get(activity, "requestedAutoplay"))
            activity.onBackPressed()
            assertEquals("detail", get(activity, "screen"))
            assertNotNull(find(root, "开始观看"))
        } finally { controller.destroy() }
    }
    @Test fun phoneDispatchesCompleteTouchPagesAndRotatesWithBottomBar() = exercise(false)
    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun tabletDispatchesCompleteTouchPagesAndResizesWithBottomBar() = exercise(true)
}
