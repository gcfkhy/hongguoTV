package com.hongguotv.nativeapp.touch

import android.app.Activity
import android.graphics.Rect
import android.view.*
import android.widget.TextView
import com.hongguotv.core.*
import com.hongguotv.nativeapp.*
import java.util.concurrent.*
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import org.robolectric.shadows.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26],qualifiers="w411dp-h891dp-port-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class HomeQuickSettingsTest {
    private class Backend:FeedBackend {
        var catalogGate:CountDownLatch?=null;val catalogStarted=CountDownLatch(1)
        var cap=1080;var fail=false;val requested=mutableListOf<Pair<Int,Int>>()
        override fun setMaxQuality(value:Int){ cap=value }
        override fun catalog(category:DramaCategory,page:Int):CatalogPage {
            val gate=catalogGate;catalogGate=null
            if(gate!=null){catalogStarted.countDown();gate.await(5,TimeUnit.SECONDS)}
            return CatalogPage(listOf(Series("q","快捷剧")),false)
        }
        override fun detail(series:Series)=Detail(series,listOf("q-1","q-2","q-3"))
        fun clip(index:Int)=TrialClip(Detail(Series("q","快捷剧"),listOf("q-${index+1}")),RemoteVideo(OkHttpClient(),StreamInfo("https://example.com/video",null,"480P")),3,trialEpisodeIndex=index+1)
        override fun prepare(detail:Detail)=clip(0)
        override fun trial(series:Series)=clip(0)
        override fun episode(series:Series,index:Int):TrialClip{requested+=index to cap;if(fail)throw java.io.IOException("quality fixture failure");return clip(index)}
        override fun close()=Unit
    }
    private class Playback(a:Activity):TrialPlayback {
        override val view=View(a);override var status:((TrialStatus)->Unit)?=null
        var currentSpeed=1f;var currentFrame=VideoFrameMode.FIT;var pos=0L;var playing=false;var loaded:TrialClip?=null;var loads=0
        override fun setSpeed(value:Float){currentSpeed=value}
        override fun setFrameMode(value:VideoFrameMode){currentFrame=value}
        override fun load(clip:TrialClip,position:Long,autoplay:Boolean){loaded=clip;pos=position;playing=autoplay;loads++;status?.invoke(TrialStatus.READY)}
        override fun pause(){playing=false};override fun resume(){playing=true};override fun restart(){pos=0;playing=true}
        override fun position()=pos;override fun clear(){loaded=null};override fun release()=Unit
    }
    private fun field(t:Any,n:String):Any?=t.javaClass.getDeclaredField(n).apply{isAccessible=true}.get(t)
    private fun all(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))}else emptyList()
    private fun find(v:View,n:String)=all(v).firstOrNull{it.contentDescription?.toString()==n}?:throw AssertionError("missing $n")
    private fun layout(v:View,w:Int=411,h:Int=891){v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));v.layout(0,0,w,h)}
    private fun bounds(r:View,c:View)=Rect(0,0,c.width,c.height).also{(r as ViewGroup).offsetDescendantRectToMyCoords(c,it)}
    private fun pump(page:HomePage){repeat(4){(field(page.controller,"job")as?Future<*>)?.get(5,TimeUnit.SECONDS);val inline=field(page,"inlineEpisodes")!!;(field(inline,"job")as?Future<*>)?.get(5,TimeUnit.SECONDS);(field(inline,"worker")as ExecutorService).submit{}.get(5,TimeUnit.SECONDS);ShadowLooper.idleMainLooper()}}
    private fun withPage(test:(HomePage,Playback,FakeTouchHost,Backend)->Unit){
        val ac=Robolectric.buildActivity(Activity::class.java).setup();val a=ac.get();val host=FakeTouchHost(a)
        host.library.playbackSpeed=1.25f;host.library.maxQuality=1080;host.library.frameMode=VideoFrameMode.FIT
        val backend=Backend();val playback=Playback(a);val page=HomePage(host,DramaFeedState(),backend,playback)
        try{a.setContentView(page.view);page.onShow();pump(page);layout(page.view);test(page,playback,host,backend)}finally{page.close();host.destroy();ac.pause().stop().destroy()}
    }
    private fun pick(page:HomePage,setting:String,value:String){
        find(page.view,setting).performClick();val dialog=ShadowDialog.getLatestDialog();assertTrue(dialog.isShowing)
        val option=all(dialog.window!!.decorView).filterIsInstance<TextView>().first{it.text.toString().removePrefix("✓ ")==value}
        assertTrue(option.performClick());assertFalse(dialog.isShowing)
    }
    @Test fun actualPreferenceValuesAreBelowVideoAboveDetailsAcrossWindowsAndInlineEpisodes()=withPage{page,p,host,_->
        val quick=find(page.view,"视频快捷设置")
        assertEquals(1.25f,p.currentSpeed,0f)
        for((w,h)in listOf(360 to 800,411 to 891,600 to 960,800 to 480,960 to 600)){
            layout(page.view,w,h)
            val vb=bounds(page.view,page.stage);val qb=bounds(page.view,quick);val title=all(page.view).filterIsInstance<TextView>().first{it.text=="快捷剧"}
            assertTrue(vb.height()>0&&vb.bottom<=qb.top);assertTrue(qb.bottom<=bounds(page.view,title).top)
            for(n in listOf("默认倍速","最高清晰度","画面比例")){
                val label=find(quick,n) as TextView;assertTrue(label.text.contains(when(n){"默认倍速"->"1.25×";"最高清晰度"->"1080P";else->"完整画面"}))
                for(i in 0 until label.layout.lineCount)assertEquals(0,label.layout.getEllipsisCount(i))
            }
        }
        find(page.view,"选集").performClick();pump(page);layout(page.view)
        assertTrue(bounds(page.view,page.stage).bottom<=bounds(page.view,quick).top)
        assertTrue(bounds(page.view,quick).bottom<=bounds(page.view,find(page.view,"首页选集面板")).top)
        find(page.view,"默认倍速").performClick();assertTrue(host.sheet.showing)
        assertTrue(page.onBack());assertFalse(host.sheet.showing)
        assertEquals(View.VISIBLE,find(page.view,"首页选集面板").visibility)
        assertTrue(page.onBack());assertEquals(View.GONE,find(page.view,"首页选集面板").visibility)
    }
    @Test @Config(qualifiers="w800dp-h600dp-land-mdpi") fun tabletUsesSameCompactControlsAndExistingChoices()=withPage{page,p,host,_->
        layout(page.view,800,600);find(page.view,"视频快捷设置")
        pick(page,"默认倍速","1.75×");assertEquals(1.75f,host.library.playbackSpeed,0f);assertEquals(1.75f,p.currentSpeed,0f)
        pick(page,"画面比例","等比铺满");assertEquals(VideoFrameMode.ZOOM,host.library.frameMode);assertEquals(VideoFrameMode.ZOOM,p.currentFrame)
        assertEquals(1,p.loads)
        val me=MePage(host);me.onShow();assertTrue(all(me.view).filterIsInstance<TextView>().any{it.text.toString().contains("1.75×")});me.close()
        host.library.playbackSpeed=1.5f;host.library.frameMode=VideoFrameMode.FILL
        page.onHide();page.onShow();pump(page)
        assertEquals(1.5f,p.currentSpeed,0f);assertEquals(VideoFrameMode.FILL,p.currentFrame)
        assertTrue((find(page.view,"画面比例")as TextView).text.contains("拉伸铺满"))
    }
    @Test fun qualityRefreshUsesExistingUpperBoundPipelineAndPreservesCurrentEpisodePositionPauseAndView()=withPage{page,p,host,b->
        find(page.view,"视频快捷设置");find(page.view,"选集").performClick();pump(page);layout(page.view)
        find(page.view,"第 2 集").performClick();pump(page);page.onBack()
        p.pos=45678;page.controller.togglePause();assertFalse(p.playing)
        val video=p.view;pick(page,"最高清晰度","720P");pump(page)
        assertEquals(720,host.library.maxQuality);assertEquals(1 to 720,b.requested.last());assertEquals("q-2",p.loaded!!.episodeId)
        assertEquals(45678L,p.pos);assertFalse(p.playing);assertSame(video,page.stage.getChildAt(0))
        assertTrue((find(page.view,"最高清晰度")as TextView).text.contains("720P"))
        assertEquals("480P",p.loaded!!.video.info.quality) // cap is NOT claimed as actual stream resolution
        b.fail=true;p.pos=56789;pick(page,"最高清晰度","480P");pump(page)
        assertEquals("q-2",p.loaded!!.episodeId);assertEquals(56789L,p.pos);assertFalse(p.playing)
        assertEquals(View.VISIBLE,find(page.view,"快捷设置状态").visibility)
    }
    @Test fun asynchronousEngineFailureAfterQualityRefreshRemainsVisibleAndRetriesTheSameEpisode()=withPage{page,p,_,b->
        pick(page,"最高清晰度","720P");pump(page)
        p.pos=34567L
        p.status?.invoke(TrialStatus.ERROR)
        val message=find(page.view,"快捷设置状态")as TextView
        assertEquals(View.VISIBLE,message.visibility)
        assertTrue(message.text.contains("失败"));assertFalse(message.text.contains("保留原播放"))
        message.performClick();pump(page)
        assertEquals(0 to 720,b.requested.last());assertEquals(34567L,p.pos)
        assertEquals(View.GONE,message.visibility)
    }
    @Test fun longPressRestoresTheNewDefaultAndDoesNotTogglePause()=withPage{page,p,host,_->
        find(page.view,"视频快捷设置");val t=android.os.SystemClock.uptimeMillis()
        page.stage.dispatchTouchEvent(MotionEvent.obtain(t,t,MotionEvent.ACTION_DOWN,100f,100f,0))
        ShadowLooper.idleMainLooper(600,TimeUnit.MILLISECONDS)
        assertEquals(PlayerGestures.LONG_PRESS_SPEED,p.currentSpeed,0f)
        host.library.playbackSpeed=1.75f
        page.stage.dispatchTouchEvent(MotionEvent.obtain(t,t+650,MotionEvent.ACTION_UP,100f,100f,0))
        assertEquals(1.75f,p.currentSpeed,0f);assertTrue(p.playing)
    }
    @Test fun enlargedFontsStayUnellipsizedAndSettingsPersistIntoRecreatedLibrary()=withPage{page,p,host,_->
        val resources=host.activity.resources
        val config=android.content.res.Configuration(resources.configuration).apply{fontScale=2f}
        resources.updateConfiguration(config, resources.displayMetrics.apply{scaledDensity=density*2f})
        // New TextViews are created from the updated font scale, as on Activity recreation.
        val row=HomeQuickSettings(host.activity,host.library){}
        for(w in listOf(320,360,411,600,800)){
            layout(row,w,220)
            for(v in all(row).filterIsInstance<TextView>()){
                assertTrue(v.height>=v.layout.height+v.paddingTop+v.paddingBottom)
                for(i in 0 until v.layout.lineCount)assertEquals(0,v.layout.getEllipsisCount(i))
                assertTrue(v.left>=0 && v.right<=row.width)
            }
        }
        pick(page,"默认倍速","1.5×");pick(page,"画面比例","拉伸铺满")
        host.library.flush()
        (field(field(host.library,"writes")!!,"worker")as ExecutorService).submit{}.get(5,TimeUnit.SECONDS)
        val restored=Library(host.activity)
        try{
            var ready=false;restored.loadAsync{ready=true}
            (field(restored,"loader")as ExecutorService).submit{}.get(5,TimeUnit.SECONDS);ShadowLooper.idleMainLooper()
            assertTrue(ready);assertEquals(1.5f,restored.playbackSpeed,0f);assertEquals(VideoFrameMode.FILL,restored.frameMode)
            val recreated=HomePage(host,DramaFeedState(),Backend(),p)
            try{assertTrue((find(recreated.view,"默认倍速")as TextView).text.contains("1.5×"))}finally{recreated.close()}
        }finally{restored.close()}
    }
    @Test fun qualityRefreshMustReplaceActualMedia3SourceEvenForTheSameEpisodeKey(){
        val c=Robolectric.buildActivity(Activity::class.java).setup();val playback=Media3TrialPlayback(c.get())
        fun clip()=TrialClip(Detail(Series("same","同一剧"),listOf("same-2")),RemoteVideo(OkHttpClient(),StreamInfo("http://127.0.0.1:9/video",null,"480P")),3,trialEpisodeIndex=2)
        val old=clip();val fresh=clip()
        try{
            playback.queue(old,0)
            val items=field(playback,"items")as Map<*,*>
            val first=items.values.single()
            playback.queue(fresh,0)
            assertNotSame("same episode at a new quality must not retain the old VideoDataSource",first,items.values.single())
            playback.javaClass.getMethod("setSpeed",Float::class.javaPrimitiveType).invoke(playback,1.75f)
            playback.load(fresh,45678L,false)
            val player=field(playback,"player")as androidx.media3.exoplayer.ExoPlayer
            assertEquals(45678L,player.currentPosition);assertFalse(player.playWhenReady)
            assertEquals(1.75f,player.playbackParameters.speed,0f)
        }finally{playback.release();old.close();fresh.close();c.pause().stop().destroy()}
    }
    @Test fun changingQualityBeforeTheFirstCatalogFinishesDoesNotStrandTheHomeFeed(){
        val c=Robolectric.buildActivity(Activity::class.java).setup();val host=FakeTouchHost(c.get())
        val backend=Backend();val gate=CountDownLatch(1);backend.catalogGate=gate
        val p=Playback(c.get());val page=HomePage(host,DramaFeedState(),backend,p)
        try{
            c.get().setContentView(page.view);page.onShow()
            assertTrue(backend.catalogStarted.await(5,TimeUnit.SECONDS))
            pick(page,"最高清晰度","720P")
            gate.countDown();pump(page)
            assertNotNull("changing quality must restart canceled initial catalog preparation",p.loaded)
            assertEquals(720,backend.cap);assertTrue(p.playing)
        }finally{gate.countDown();page.close();host.destroy();c.pause().stop().destroy()}
    }
    @Test fun actualMedia3SupportsDynamicSpeedAndAspectWithoutReplacingPlayer(){
        val c=Robolectric.buildActivity(Activity::class.java).setup();val playback=Media3TrialPlayback(c.get())
        try{
            val player=field(playback,"player") as androidx.media3.exoplayer.ExoPlayer
            playback.javaClass.getMethod("setSpeed",Float::class.javaPrimitiveType).invoke(playback,1.75f)
            playback.javaClass.getMethod("setFrameMode",VideoFrameMode::class.java).invoke(playback,VideoFrameMode.ZOOM)
            assertEquals(1.75f,player.playbackParameters.speed,0f)
            assertEquals(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM,(playback.view as androidx.media3.ui.PlayerView).resizeMode)
            assertSame(player,field(playback,"player"))
        }finally{playback.release();c.pause().stop().destroy()}
    }
}
