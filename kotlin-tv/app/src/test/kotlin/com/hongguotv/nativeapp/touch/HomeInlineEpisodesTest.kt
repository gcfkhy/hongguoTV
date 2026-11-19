package com.hongguotv.nativeapp.touch

import android.app.Activity
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.hongguotv.core.*
import com.hongguotv.nativeapp.*
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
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
class HomeInlineEpisodesTest {
    private class Backend : FeedBackend {
        val requested = mutableListOf<Pair<String, Int>>()
        var detailFailure = false
        var episodeFailure = false
        var detailStarted: CountDownLatch? = null
        var detailRelease: CountDownLatch? = null
        var episodeStarted: CountDownLatch? = null
        var episodeRelease: CountDownLatch? = null
        var wrongEpisode = false
        private fun block(started: CountDownLatch?, release: CountDownLatch?) {
            started?.countDown()
            // Deliberately finish even after cancellation to exercise generation discard.
            if (release != null) while (release.count > 0) try { release.await(5, TimeUnit.SECONDS) } catch (_: InterruptedException) { }
        }
        override fun catalog(category: DramaCategory, page: Int) = CatalogPage(listOf(Series("a", "剧A"), Series("b", "剧B")), false)
        override fun detail(series: Series): Detail {
            block(detailStarted, detailRelease)
            if (detailFailure) throw IOException("fixture detail failure")
            return Detail(series, (1..45).map { if(it == 23) "" else "${series.id}-$it" })
        }
        fun clip(series: Series, index: Int) = TrialClip(Detail(series, listOf("${series.id}-${index+1}")), RemoteVideo(OkHttpClient(), StreamInfo("https://example.com/video", null, "fixture")), 45, trialEpisodeIndex = index+1)
        override fun prepare(detail: Detail) = clip(detail.series, 0)
        override fun trial(series: Series) = clip(series, 0)
        override fun episode(series: Series, index: Int): TrialClip {
            requested += series.id to index
            block(episodeStarted, episodeRelease)
            if (episodeFailure) throw IOException("fixture episode failure")
            return clip(series, if(wrongEpisode) 0 else index)
        }
        override fun close() = Unit
    }
    private class Playback(activity: Activity) : TrialPlayback {
        override val view = View(activity)
        override var status: ((TrialStatus) -> Unit)? = null
        var loaded: TrialClip? = null
        var loads = 0
        var playing = false
        var pos = 12345L
        override fun load(clip: TrialClip, position: Long, autoplay: Boolean) { loaded=clip; loads++;pos=position;playing=autoplay;status?.invoke(TrialStatus.READY) }
        override fun pause() { playing=false }
        override fun resume() { playing=true }
        override fun restart() { pos=0;playing=true }
        override fun position()=pos
        override fun clear() { loaded=null;playing=false }
        override fun release()=Unit
    }
    private fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).apply { isAccessible=true }.get(target)
    private fun all(v: View): List<View> = listOf(v) + if(v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun find(v: View, name: String): View = all(v).firstOrNull { it.contentDescription?.toString() == name } ?: throw AssertionError("missing view: $name")
    private fun pump(page: HomePage) {
        repeat(4) {
            (field(page.controller, "job") as? Future<*>)?.get(5, TimeUnit.SECONDS)
            val inline = runCatching { field(page,"inlineEpisodes") }.getOrNull()
            if(inline != null) {
                (field(inline,"job") as? Future<*>)?.get(5,TimeUnit.SECONDS)
                (field(inline,"worker") as java.util.concurrent.ExecutorService).submit {}.get(5,TimeUnit.SECONDS)
            }
            ShadowLooper.idleMainLooper()
        }
    }
    private fun layout(view: View, w: Int=411, h: Int=891) { view.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));view.layout(0,0,w,h) }
    private fun bounds(root: View, child: View): Rect = Rect(0,0,child.width,child.height).also { (root as ViewGroup).offsetDescendantRectToMyCoords(child,it) }
    private fun withPage(backend: Backend=Backend(), autoPreview: Boolean=true, test: (HomePage,Playback,FakeTouchHost,Backend)->Unit) {
        val c=Robolectric.buildActivity(Activity::class.java).setup();val a=c.get();val host=FakeTouchHost(a);val playback=Playback(a);val page=HomePage(host,DramaFeedState(),backend,playback,autoPreview)
        try { a.setContentView(page.view);layout(page.view);page.onShow();pump(page);test(page,playback,host,backend) }
        finally { backend.detailRelease?.countDown();backend.episodeRelease?.countDown();page.close();host.destroy();c.pause().stop().destroy() }
    }
    private fun open(page: HomePage, host: FakeTouchHost) {
        assertTrue(find(page.view,"选集").performClick())
        assertTrue("episodes icon must stay on Home, not route to DetailPage",host.opened.isEmpty())
        assertEquals(View.VISIBLE,find(page.view,"首页选集面板").visibility)
    }
    @Test fun phoneUsesSameVisibleVideoAbovePickerAndDirectlyPlaysExactEpisode() = withPage { page, playback, host, backend ->
        val video=playback.view;val loads=playback.loads;playback.pos=12345
        open(page,host);pump(page)
        for((w,h) in listOf(360 to 800,411 to 891,600 to 960,800 to 480,960 to 600,360 to 240)) {
            RuntimeEnvironment.setQualifiers("w${w}dp-h${h}dp-${if(w<h) "port" else "land"}-mdpi")
            layout(page.view,w,h)
            val panel=find(page.view,"首页选集面板");val b=bounds(page.view,page.stage);val p=bounds(page.view,panel)
            assertTrue("video remains visible above episodes", b.height()>0 && p.height()>0 && b.bottom<=p.top)
            assertEquals(w,p.width());assertTrue(p.bottom<=h)
            assertSame(video,(page.stage as ViewGroup).getChildAt(0))
        }
        assertEquals(loads,playback.loads);assertEquals(12345L,playback.pos);assertTrue(playback.playing)
        assertTrue(find(page.view,"第 1 集").isSelected)
        find(page.view,"第 21 至 40 集分组").performClick();layout(page.view)
        assertFalse(find(page.view,"第 23 集").isEnabled)
        find(page.view,"第 23 集").performClick();pump(page)
        assertTrue(backend.requested.isEmpty())
        find(page.view,"第 22 集").performClick();pump(page);layout(page.view)
        assertEquals(listOf("a" to 21),backend.requested)
        assertEquals("a-22",playback.loaded!!.episodeId);assertTrue(playback.playing);assertEquals(0L,playback.pos)
        assertTrue(find(page.view,"第 22 集").isSelected);assertTrue(host.opened.isEmpty())
        assertSame(video,(page.stage as ViewGroup).getChildAt(0));val selectedLoads=playback.loads;playback.pos=6789
        assertTrue(page.onBack());assertEquals(View.GONE,find(page.view,"首页选集面板").visibility)
        assertFalse(page.onBack());open(page,host);pump(page);layout(page.view)
        assertTrue(find(page.view,"第 22 集").isSelected);assertEquals(selectedLoads,playback.loads);assertEquals(6789L,playback.pos)
        find(page.view,"关闭选集").performClick();assertEquals(View.GONE,find(page.view,"首页选集面板").visibility)
        assertTrue(playback.playing)
        find(page.view,"评论").performClick();assertEquals("a",host.opened.single().first.id)
        host.opened.clear()
        page.controller.next();ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);pump(page)
        page.controller.previous();ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);pump(page)
        assertEquals("a-1",playback.loaded!!.episodeId)
        open(page,host);pump(page);layout(page.view)
        assertTrue("switching series clears the old manual episode intent",find(page.view,"第 1 集").isSelected)
    }
    @Test @Config(qualifiers="w800dp-h600dp-land-mdpi")
    fun tabletAlsoOpensBelowVideoWithoutDetailsOrCenteredDialog() = withPage { page,playback,host,_ ->
        open(page,host);pump(page);layout(page.view,800,600)
        val panel=find(page.view,"首页选集面板")
        assertTrue(bounds(page.view,page.stage).bottom<=bounds(page.view,panel).top)
        assertTrue(playback.playing)
        assertFalse(all(panel).filterIsInstance<TextView>().any { it.text.toString() in listOf("开始观看","相关作品","简介") })
        assertNull(org.robolectric.shadows.ShadowDialog.getLatestDialog())
    }
    @Test fun detailAndEpisodeFailuresStayLocalAndWrongOrUnavailableEpisodesNeverSucceed() = withPage { page,playback,host,backend ->
        backend.detailFailure=true;open(page,host);pump(page)
        val panel=find(page.view,"首页选集面板")
        assertTrue(find(panel,"选集状态").visibility==View.VISIBLE);assertEquals("a-1",playback.loaded!!.episodeId);assertTrue(playback.playing)
        backend.detailFailure=false;find(panel,"重试选集").performClick();pump(page);layout(page.view)
        backend.episodeFailure=true;find(panel,"第 2 集").performClick();pump(page)
        assertEquals("a-1",playback.loaded!!.episodeId);assertTrue(find(panel,"第 1 集").isSelected)
        assertTrue(find(panel,"选集状态").visibility==View.VISIBLE)
        backend.episodeFailure=false;backend.wrongEpisode=true;find(panel,"重试选集").performClick();pump(page)
        assertEquals("a-1",playback.loaded!!.episodeId);assertTrue(find(panel,"第 1 集").isSelected)
        backend.wrongEpisode=false;find(panel,"重试选集").performClick();pump(page)
        assertEquals("a-2",playback.loaded!!.episodeId)
        playback.status!!.invoke(TrialStatus.BUFFERING)
        assertEquals(View.VISIBLE,find(panel,"选集状态").visibility)
        assertEquals(View.GONE,(field(page,"statusPanel") as View).visibility)
        playback.status!!.invoke(TrialStatus.ERROR)
        assertEquals(View.VISIBLE,find(panel,"选集状态").visibility)
        assertEquals(View.GONE,(field(page,"statusPanel") as View).visibility)
        assertFalse(playback.playing)
        find(panel,"重试选集").performClick();pump(page);assertTrue(playback.playing)
    }
    @Test fun switchingSeriesDiscardsLateDetailsAndClearsOldPicker() = withPage { page,playback,host,backend ->
        backend.detailStarted=CountDownLatch(1);backend.detailRelease=CountDownLatch(1)
        open(page,host);assertTrue(backend.detailStarted!!.await(5,TimeUnit.SECONDS))
        assertEquals(View.VISIBLE,find(find(page.view,"首页选集面板"),"选集状态").visibility)
        assertTrue(playback.playing)
        page.controller.next();backend.detailRelease!!.countDown();pump(page)
        // Feed intentionally waits300ms before preparing an uncached new series.
        ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);pump(page)
        assertEquals("b",page.controller.current!!.id);assertEquals(View.GONE,find(page.view,"首页选集面板").visibility)
        backend.detailStarted=null;backend.detailRelease=null;open(page,host);pump(page);layout(page.view)
        find(page.view,"第 2 集").performClick();pump(page)
        assertEquals("b-2",playback.loaded!!.episodeId)
    }
    @Test fun closingOrSwitchingSeriesCancelsLateEpisodeWithoutChangingExistingPlayback() = withPage { page,playback,host,backend ->
        open(page,host);pump(page);layout(page.view);playback.pos=9876
        backend.episodeStarted=CountDownLatch(1);backend.episodeRelease=CountDownLatch(1)
        find(page.view,"第 2 集").performClick();assertTrue(backend.episodeStarted!!.await(5,TimeUnit.SECONDS))
        assertTrue(page.onBack());backend.episodeRelease!!.countDown();pump(page)
        assertEquals("a-1",playback.loaded!!.episodeId);assertEquals(9876L,playback.pos);assertTrue(playback.playing)
        backend.episodeStarted=CountDownLatch(1);backend.episodeRelease=CountDownLatch(1)
        open(page,host);pump(page);layout(page.view);find(page.view,"第 3 集").performClick()
        assertTrue(backend.episodeStarted!!.await(5,TimeUnit.SECONDS));page.controller.next();backend.episodeRelease!!.countDown();pump(page)
        ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);pump(page)
        assertEquals("b-1",playback.loaded!!.episodeId);assertTrue(host.opened.isEmpty())
    }
    @Test fun shellKeepsPickerAboveBottomNavigationAndInsetsAndBackClosesOnlyPicker() = withPage { page,playback,host,_ ->
        (page.view.parent as ViewGroup).removeView(page.view)
        val root=android.widget.FrameLayout(host.activity).apply { fitsSystemWindows=true }
        host.activity.setContentView(root)
        val shell=TouchShell(host,root) { tab,_ -> if(tab==TouchTab.Home) page else object: TouchPage {
            override val view=View(host.activity)
            override fun onShow()=Unit
            override fun onHide()=Unit
            override fun onBack()=false
            override fun close()=Unit
        } }
        try {
            shell.show(TouchTab.Home)
            root.dispatchApplyWindowInsets(android.view.WindowInsets::class.java.getConstructor(Rect::class.java).newInstance(Rect(0,24,0,24)))
            for((w,h) in listOf(360 to 800,600 to 960,800 to 480,360 to 240)) {
                layout(root,w,h);open(page,host);pump(page);layout(root,w,h)
                val panel=find(root,"首页选集面板") as android.widget.ScrollView
                val nav=find(root,"底部导航")
                val pb=bounds(root,panel);val vb=bounds(root,page.stage)
                assertTrue(vb.height()>0 && vb.bottom<=pb.top)
                assertTrue(pb.bottom<=nav.top);assertEquals(h-root.paddingBottom,nav.bottom)
                // Avoid testing an unadvanced smooth-scroll animation in PAUSED mode.
                panel.isSmoothScrollingEnabled=false
                panel.fullScroll(View.FOCUS_DOWN)
                val last=bounds(root,find(panel,"第 20 集"))
                assertTrue("${w}x$h panel=$pb last=$last scrollY=${panel.scrollY} contentHeight=${panel.getChildAt(0).height}: episode hit center stays inside scroll viewport and above navigation", last.centerY() in pb.top until pb.bottom && last.centerY()<nav.top)
                assertEquals(TouchTab.Home,shell.currentTab)
                assertTrue(shell.back());assertEquals(TouchTab.Home,shell.currentTab)
                assertEquals(View.GONE,panel.visibility)
            }
            open(page,host);pump(page);layout(root,411,891)
            val loads=playback.loads;playback.pos=5432
            shell.show(TouchTab.Discover)
            assertEquals(View.GONE,find(page.view,"首页选集面板").visibility)
            shell.show(TouchTab.Home)
            assertEquals(loads,playback.loads);assertEquals(5432L,playback.pos)
        } finally { shell.close() }
    }

    @Test fun explicitEpisodeStartsEvenWhenHomepageAutoplayIsDisabled() = withPage(autoPreview=false) { page,playback,host,_ ->
        assertFalse(playback.playing)
        open(page,host);pump(page);layout(page.view)
        assertFalse("opening the picker must preserve paused playback",playback.playing)
        find(page.view,"第 2 集").performClick();pump(page)
        assertEquals("a-2",playback.loaded!!.episodeId)
        assertTrue("an explicit episode click starts without a second start-watching button",playback.playing)
        assertTrue(host.opened.isEmpty())
    }

}
