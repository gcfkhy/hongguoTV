package com.hongguotv.nativeapp.touch

import android.app.Activity
import android.graphics.Rect
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.*
import android.widget.TextView
import android.widget.ScrollView
import android.widget.FrameLayout
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.lang.reflect.Proxy
import com.hongguotv.core.*
import com.hongguotv.nativeapp.*
import java.util.concurrent.*
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26],qualifiers="w411dp-h891dp-port-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class HomeDraggableProgressTest {
    private class Backend:FeedBackend {
        val series=Series("seek","拖动测试",description="简介内容，点击仍应展开。".repeat(12))
        override fun catalog(category:DramaCategory,page:Int)=CatalogPage(listOf(series),false)
        fun clip(index:Int=0)=TrialClip(Detail(series,listOf("e${index+1}")),RemoteVideo(OkHttpClient(),StreamInfo("https://example.invalid/seek",null,"480P")),3,trialEpisodeIndex=index+1)
        override fun detail(series:Series)=Detail(series,listOf("e1","e2","e3"))
        override fun prepare(detail:Detail)=clip()
        override fun trial(series:Series)=clip()
        override fun episode(series:Series,index:Int)=clip(index)
        override fun close()=Unit
    }
    private class Playback(a:Activity):TrialPlayback {
        override val view=View(a);override var status:((TrialStatus)->Unit)?=null
        var pos=20000L;var duration=100000L;var seekable=true;var playing=false;var loads=0
        val seeks=mutableListOf<Long>()
        override fun canSeek()=seekable
        override fun seekTo(positionMs:Long):Boolean{seeks+=positionMs;pos=positionMs;return true}
        override fun canPrefetch()=false
        override fun load(clip:TrialClip,position:Long,autoplay:Boolean){loads++;pos=position;playing=autoplay;status?.invoke(TrialStatus.READY)}
        override fun pause(){playing=false};override fun resume(){playing=true};override fun restart(){pos=0;playing=true}
        override fun position()=pos;override fun duration()=duration;override fun clear()=Unit;override fun release()=Unit
    }
    private fun field(v:Any,n:String):Any?=v.javaClass.getDeclaredField(n).apply{isAccessible=true}.get(v)
    private fun all(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))}else emptyList()
    private fun layout(v:View,w:Int=411,h:Int=891){if(v.parent!=null)v.layoutParams=v.layoutParams.apply{width=w;height=h};v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));v.layout(0,0,w,h)}
    private fun bounds(root:View,v:View)=Rect(0,0,v.width,v.height).also{(root as ViewGroup).offsetDescendantRectToMyCoords(v,it)}
    private fun pump(page:HomePage){repeat(3){(field(page.controller,"job")as?Future<*>)?.get(5,TimeUnit.SECONDS);ShadowLooper.idleMainLooper()}}
    private fun poll(){ShadowLooper.idleMainLooper(251,TimeUnit.MILLISECONDS)}
    private fun withPage(test:(HomePage,Playback,Backend)->Unit){val c=Robolectric.buildActivity(Activity::class.java).setup();val a=c.get();val host=FakeTouchHost(a);val b=Backend();val p=Playback(a);val page=HomePage(host,DramaFeedState(),b,p)
        try{a.setContentView(page.view);page.onShow();pump(page);layout(page.view);p.pos=20000;poll();test(page,p,b)}finally{page.close();host.destroy();c.pause().stop().destroy()}}
    private fun reveal(page:HomePage){
        val scroll=field(page,"detailsArea")as ScrollView
        scroll.scrollTo(0,maxOf(0,scroll.getChildAt(0).height-scroll.height))
    }
    private fun line(page:HomePage)=field(page,"progress")as View
    private fun point(page:HomePage,f:Float,dy:Float=0f):Pair<Float,Float>{val v=line(page);val r=bounds(page.view,v);return (r.left+v.paddingLeft+(v.width-v.paddingLeft-v.paddingRight)*f) to (r.exactCenterY()+dy)}
    private var down=0L
    private fun event(page:HomePage,action:Int,p:Pair<Float,Float>){if(action==MotionEvent.ACTION_DOWN)down=SystemClock.uptimeMillis();val e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,p.first,p.second,0);page.view.dispatchTouchEvent(e);e.recycle();if(action==MotionEvent.ACTION_UP)ShadowLooper.idleMainLooper()}
    private fun drag(page:HomePage,from:Float,to:Float,dy:Float=0f){event(page,MotionEvent.ACTION_DOWN,point(page,from,dy));event(page,MotionEvent.ACTION_MOVE,point(page,to,dy));event(page,MotionEvent.ACTION_UP,point(page,to,dy))}
    private fun target(expected:Long,p:Playback){assertTrue("expected seek $expected, got ${p.pos}",kotlin.math.abs(expected-p.pos)<=2)}
    @Test fun draggingFromStartMiddleAndEndActuallySeeksTheCurrentEngineBothDirections()=withPage{page,p,_->
        for((from,to)in listOf(0f to .8f,.8f to .25f,.5f to .9f,1f to .15f)){drag(page,from,to);target((to*100000).toLong(),p)}
        assertEquals(4,p.seeks.size);assertEquals(1,p.loads);assertTrue(p.playing)
    }
    @Test fun pollingDoesNotOverrideTheVisibleDragPreviewAndPausedPlaybackStaysPaused()=withPage{page,p,_->
        page.controller.togglePause();assertFalse(p.playing);event(page,MotionEvent.ACTION_DOWN,point(page,.2f));event(page,MotionEvent.ACTION_MOVE,point(page,.75f))
        assertTrue("target and total must be exposed during drag",line(page).contentDescription?.toString().orEmpty().contains("01:15 / 01:40"))
        p.pos=22000;poll();assertTrue(line(page).contentDescription?.toString().orEmpty().contains("01:15 / 01:40"));assertTrue(p.seeks.isEmpty())
        event(page,MotionEvent.ACTION_UP,point(page,.75f));target(75000,p);assertFalse(p.playing);assertEquals(1,p.loads)
    }
    @Test fun cancelRestoresLatestTimelineWithoutSeekPauseToggleSpeedOrSeriesChange()=withPage{page,p,_->
        event(page,MotionEvent.ACTION_DOWN,point(page,.2f));event(page,MotionEvent.ACTION_MOVE,point(page,.8f));p.pos=23000;poll();event(page,MotionEvent.ACTION_CANCEL,point(page,.8f))
        assertTrue(p.seeks.isEmpty());assertEquals(23000L,p.pos);assertTrue(p.playing);assertFalse(line(page).contentDescription?.toString().orEmpty().contains("01:20 / 01:40"));assertEquals(1,p.loads)
    }
    @Test fun unknownDurationUnseekableLoadingAndDurationChangesNeverCommit()=withPage{page,p,_->
        p.duration=0;poll();drag(page,.2f,.8f);assertTrue(p.seeks.isEmpty());p.duration=100000;p.seekable=false;poll();drag(page,.2f,.8f);assertTrue(p.seeks.isEmpty())
        p.seekable=true;poll();event(page,MotionEvent.ACTION_DOWN,point(page,.2f));event(page,MotionEvent.ACTION_MOVE,point(page,.8f));p.duration=50000;poll();event(page,MotionEvent.ACTION_UP,point(page,.8f));assertTrue(p.seeks.isEmpty())
        p.seekable=false;p.status?.invoke(TrialStatus.BUFFERING);poll();drag(page,.2f,.8f);assertTrue(p.seeks.isEmpty())
    }
    @Test fun clampsToTrackPaddingAndWindowWidthsWithoutChangingVideoOrCaptionGeometry()=withPage{page,p,_->
        for((w,h)in listOf(320 to 640,411 to 891,800 to 480,960 to 600)){layout(page.view,w,h);line(page).setPadding(7,0,11,0);reveal(page);poll();val video=bounds(page.view,page.stage);val intro=all(page.view).first{it.contentDescription=="简介"};val before=bounds(page.view,intro)
            drag(page,.5f,1.5f);target(100000,p);assertEquals(video,bounds(page.view,page.stage));assertEquals(before,bounds(page.view,intro));drag(page,.5f,-.5f);target(0,p)}
    }
    @Test fun changedEpisodeOrRotationAndBackgroundInvalidateInFlightDrag()=withPage{page,p,b->
        event(page,MotionEvent.ACTION_DOWN,point(page,.2f));event(page,MotionEvent.ACTION_MOVE,point(page,.8f));assertTrue(page.controller.replaceEpisode(b.clip(1)));event(page,MotionEvent.ACTION_UP,point(page,.8f));assertTrue(p.seeks.isEmpty());assertEquals(2,p.loads)
        poll();event(page,MotionEvent.ACTION_DOWN,point(page,.2f));event(page,MotionEvent.ACTION_MOVE,point(page,.8f));layout(page.view,800,480);event(page,MotionEvent.ACTION_UP,point(page,.8f));assertTrue(p.seeks.isEmpty())
        poll();event(page,MotionEvent.ACTION_DOWN,point(page,.2f));event(page,MotionEvent.ACTION_MOVE,point(page,.8f));page.onHide();event(page,MotionEvent.ACTION_UP,point(page,.8f));assertTrue(p.seeks.isEmpty());assertFalse(p.playing)
    }
    @Test fun expandedHitRegionPreservesDescriptionTapAndDoesNotExtendBelowTheHomePage()=withPage{page,p,_->
        val intro=all(page.view).filterIsInstance<TextView>().first{it.contentDescription=="简介"};val r=bounds(page.view,intro);val tap=(r.left+20f) to (r.bottom-2f)
        event(page,MotionEvent.ACTION_DOWN,tap);event(page,MotionEvent.ACTION_UP,tap);assertEquals(6,intro.maxLines);assertTrue(p.seeks.isEmpty());intro.maxLines=2;layout(page.view);poll()
        val caption=line(page).parent as View;val cb=bounds(page.view,caption);val track=bounds(page.view,line(page));val dy=(cb.bottom-47f)-track.exactCenterY();drag(page,.15f,.7f,dy);target(70000,p)
        val count=p.seeks.size;event(page,MotionEvent.ACTION_DOWN,point(page,.4f).first to (page.view.height+5f));event(page,MotionEvent.ACTION_UP,point(page,.8f).first to (page.view.height+5f));assertEquals(count,p.seeks.size)
    }
    @Test fun actualMainActivityHomeFactoryUsesMedia3SeekAndEngineStatusCallbacksWithoutReplacingPlayer(){
        val c=Robolectric.buildActivity(MainActivity::class.java).create();val a=c.get()
        var page:HomePage?=null;var engine:Media3TrialPlayback?=null;var original:Any?=null
        try{
            val library=field(a,"library")as Library
            (field(library,"loader")as ExecutorService).submit{}.get(5,TimeUnit.SECONDS)
            (field(field(a,"cloudAccount")!!,"worker")as ExecutorService).submit{}.get(5,TimeUnit.SECONDS)
            ShadowLooper.idleMainLooper();library.homeAutoplay=true
            page=a.javaClass.getDeclaredMethod("createTouchPage",TouchTab::class.java,Int::class.javaPrimitiveType).apply{isAccessible=true}.invoke(a,TouchTab.Home,0)as HomePage
            engine=field(page,"playback")as Media3TrialPlayback
            original=field(engine,"player")!!
            var pos=20000L;var playing=true;var playbackState=Player.STATE_READY;val seeks=mutableListOf<Long>()
            val media=MediaItem.Builder().setMediaId("seek:e1").setUri("https://example.invalid/seek").build()
            val proxy=Proxy.newProxyInstance(ExoPlayer::class.java.classLoader,arrayOf(ExoPlayer::class.java)){_,method,args->
                when(method.name){
                    "getCurrentMediaItem"->media
                    "isCurrentMediaItemSeekable"->true
                    "getDuration"->100000L
                    "getCurrentPosition"->pos
                    "getPlaybackState"->playbackState
                    "getPlayWhenReady","isPlaying"->playing
                    "seekTo"->{pos=(args!!.last()as Long);seeks+=pos;null}
                    "play"->{playing=true;null}
                    "pause"->{playing=false;null}
                    else->when(method.returnType){java.lang.Boolean.TYPE->false;java.lang.Integer.TYPE->0;java.lang.Long.TYPE->0L;java.lang.Float.TYPE->1f;else->null}
                }
            }as ExoPlayer
            fun set(v:Any,n:String,x:Any){v.javaClass.getDeclaredField(n).apply{isAccessible=true}.set(v,x)}
            set(engine,"player",proxy);set(engine,"activeId","seek:e1")
            val b=Backend();val state=field(page,"state")as DramaFeedState;state.refresh();state.append(CatalogPage(listOf(b.series),false),1)
            set(page.controller,"clip",b.clip())
            a.setContentView(page.view);page.onShow();engine.status!!.invoke(TrialStatus.READY);layout(page.view);poll()
            val video=page.stage.getChildAt(0)
            assertTrue(engine.canSeek());drag(page,.25f,.75f);assertEquals(listOf(75000L),seeks);assertTrue(playing)
            assertSame(proxy,field(engine,"player"));assertSame(video,page.stage.getChildAt(0))
            page.controller.togglePause();poll();drag(page,.75f,.25f);assertEquals(25000L,pos);assertFalse(playing)
            playbackState=Player.STATE_BUFFERING;engine.status!!.invoke(TrialStatus.BUFFERING);poll();drag(page,.25f,.6f);assertEquals(2,seeks.size)
            playbackState=Player.STATE_READY;engine.status!!.invoke(TrialStatus.READY);poll();drag(page,.25f,.5f);assertEquals(50000L,pos);assertFalse(playing)
        }finally{
            if(engine!=null&&original!=null)engine.javaClass.getDeclaredField("player").apply{isAccessible=true}.set(engine,original)
            page?.close();c.destroy()
        }
    }
    @Test fun bottomNavigationReceivesItsOwnPhysicalTapNotTheTimeline()=withPage{page,p,_->
        val host=field(page,"host")as FakeTouchHost;val root=FrameLayout(host.activity)
        host.activity.setContentView(root)
        val shell=TouchShell(host,root){tab,_->if(tab==TouchTab.Home)page else object:TouchPage{override val view=View(host.activity);override fun onShow()=Unit;override fun onHide()=Unit;override fun onBack()=false;override fun close()=Unit}}
        shell.show(TouchTab.Home);layout(root);reveal(page);poll()
        val nav=all(root).first{it.contentDescription=="底部导航"};val rb=bounds(root,nav)
        assertTrue(bounds(root,line(page)).bottom<=rb.top)
        val tap=(root.width*3/8f) to rb.exactCenterY();val t=SystemClock.uptimeMillis()
        for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)){val e=MotionEvent.obtain(t,t,action,tap.first,tap.second,0);root.dispatchTouchEvent(e);e.recycle()}
        ShadowLooper.idleMainLooper();assertEquals(TouchTab.Discover,shell.currentTab);assertTrue(p.seeks.isEmpty())
        shell.close()
    }

    @Test fun realDrawContainsTargetTimeAndTotalOnlyWhileDragging()=withPage{page,_,_->
        assertFalse("knob must be allowed into the original bottom padding",(line(page).parent as ViewGroup).clipToPadding)
        event(page,MotionEvent.ACTION_DOWN,point(page,.25f));event(page,MotionEvent.ACTION_MOVE,point(page,.75f))
        fun texts():List<String>{
            val canvas=Canvas(Bitmap.createBitmap(line(page).width,96,Bitmap.Config.ARGB_8888));canvas.translate(0f,48f);line(page).draw(canvas)
            val shadow=Shadows.shadowOf(canvas);return (0 until shadow.textHistoryCount).map{shadow.getDrawnTextEvent(it).text}
        }
        assertTrue(texts().contains("01:15 / 01:40"));event(page,MotionEvent.ACTION_CANCEL,point(page,.75f));assertTrue(texts().isEmpty())
    }
    @Test fun seekFromEndedStaysPausedAndUsesSameEpisodeUntilExplicitResume()=withPage{page,p,_->
        p.pos=100000;p.status!!.invoke(TrialStatus.ENDED);poll();val clip=page.controller.clip
        drag(page,.8f,.25f);target(25000,p);assertFalse(p.playing);assertSame(clip,page.controller.clip);assertEquals(1,p.loads)
        page.controller.togglePause();assertTrue(p.playing);target(25000,p)
    }
    @Test fun controllerRejectsStaleEpochEvenIfSameClipReturnsAndDurationChangesBeforePolling()=withPage{page,p,b->
        val token=page.controller.beginSeek()!!;val original=page.controller.clip!!
        assertTrue(page.controller.replaceEpisode(b.clip(1)));assertTrue(page.controller.replaceEpisode(original))
        assertFalse(page.controller.seekTo(token,80000));assertTrue(p.seeks.isEmpty())
        poll();event(page,MotionEvent.ACTION_DOWN,point(page,.2f));event(page,MotionEvent.ACTION_MOVE,point(page,.8f));p.duration=50000
        event(page,MotionEvent.ACTION_UP,point(page,.8f));assertTrue(p.seeks.isEmpty())
        p.duration=100000;val current=page.controller.beginSeek()!!;assertTrue(page.controller.seekTo(current,Long.MAX_VALUE));target(100000,p)
        val ended=page.controller.beginSeek()!!;assertTrue(page.controller.seekTo(ended,Long.MIN_VALUE));target(0,p);assertFalse(p.playing)
    }

    @Test fun horizontalDragWithFingerVerticalDriftIsNotStolenByTheDetailsScrollView()=withPage{page,p,_->
        layout(page.view,800,480);reveal(page);poll()
        assertTrue((field(page,"detailsArea")as ScrollView).canScrollVertically(-1))
        var expectedSeeks=0
        for(dy in listOf(0f,-25f)){
            val start=point(page,.25f,dy);val end=point(page,.75f,dy+20f)
            event(page,MotionEvent.ACTION_DOWN,start);event(page,MotionEvent.ACTION_MOVE,end);event(page,MotionEvent.ACTION_UP,end);target(75000,p);assertEquals(++expectedSeeks,p.seeks.size)
        }
        val before=p.seeks.size;val start=point(page,.25f)
        event(page,MotionEvent.ACTION_DOWN,start);event(page,MotionEvent.ACTION_MOVE,start.first to (start.second-40f));event(page,MotionEvent.ACTION_UP,start.first to (start.second-40f));assertEquals(before,p.seeks.size)
    }

}
