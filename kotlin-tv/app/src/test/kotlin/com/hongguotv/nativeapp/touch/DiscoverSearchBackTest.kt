package com.hongguotv.nativeapp.touch

import android.app.Activity
import android.graphics.Rect
import android.view.*
import android.widget.*
import com.hongguotv.core.*
import com.hongguotv.nativeapp.MainActivity
import com.hongguotv.nativeapp.Library
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26],qualifiers="w411dp-h891dp-port-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class DiscoverSearchBackTest {
    private fun all(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))}else emptyList()
    private fun label(v:View,s:String)=all(v).filterIsInstance<TextView>().firstOrNull{it.text.toString()==s&&it.isShown}?:throw AssertionError("missing visible $s")
    private fun input(v:View)=all(v).filterIsInstance<EditText>().single()
    private fun layout(v:View,w:Int=411,h:Int=891){
        if(v.parent!=null)v.layoutParams=v.layoutParams.apply{width=w;height=h}
        v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));v.layout(0,0,w,h)
    }
    private fun settle(v:View,w:Int=411,h:Int=891){repeat(3){layout(v,w,h);ShadowLooper.idleMainLooper()}}
    private fun rows(page:Int)= (1..16).map{Series("$page-$it","推荐$page-$it")}
    private fun field(v:Any,n:String)=v.javaClass.getDeclaredField(n).apply{isAccessible=true}.get(v)
    private fun set(v:Any,n:String,value:Any)=v.javaClass.getDeclaredField(n).apply{isAccessible=true}.set(v,value)
    private fun ime(v:View,visible:Boolean){v.dispatchApplyWindowInsets(WindowInsets::class.java.getConstructor(Rect::class.java).newInstance(Rect(0,0,0,if(visible)300 else 0)))}
    private fun keyBack(a:Activity){a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_BACK));a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_BACK))}
    private fun exerciseActualActivityBack(w:Int,h:Int){
        val c=Robolectric.buildActivity(MainActivity::class.java).create();val a=c.get()
        var host:FakeTouchHost?=null;var shell:TouchShell?=null
        try{
            val library=field(a,"library")as Library
            (field(library,"loader")as ExecutorService).submit{}.get(5,TimeUnit.SECONDS)
            (field(field(a,"cloudAccount")!!,"worker")as ExecutorService).submit{}.get(5,TimeUnit.SECONDS)
            ShadowLooper.idleMainLooper();library.homeAutoplay=false
            host=FakeTouchHost(a)
            val page=DiscoverPage(host,0,discover={_,_->CatalogPage(rows(1),false)})
            val root=FrameLayout(a);a.setContentView(root);c.visible()
            shell=TouchShell(host,root){_,_->page}
            shell.show(TouchTab.Discover);set(a,"touchShell",shell);set(a,"screen","catalog")
            settle(root,w,h)
            label(root,"搜索剧名").performClick();settle(root,w,h)
            assertEquals("",input(page.view).text.toString())
            ime(page.view,true)
            keyBack(a)
            assertTrue("first Back with IME visible must only hide IME",input(page.view).isShown)
            assertEquals(TouchTab.Discover,shell.currentTab)
            assertFalse(Shadows.shadowOf(a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)as android.view.inputmethod.InputMethodManager).isSoftInputVisible)
            RuntimeEnvironment.setQualifiers(if(w<600)"w800dp-h480dp-land-mdpi"else"w411dp-h891dp-port-mdpi")
            a.onConfigurationChanged(android.content.res.Configuration(a.resources.configuration))
            settle(root,if(w<600)800 else 411,if(w<600)480 else 891)
            assertTrue(input(page.view).isShown)
            ime(page.view,false)
            keyBack(a);settle(root,w,h)
            assertFalse("second Back must leave the empty editor",input(page.view).isShown)
            assertEquals(TouchTab.Discover,shell.currentTab);assertFalse(a.isFinishing)
            assertNotNull(all(root).firstOrNull{it.contentDescription=="底部导航"})
            label(root,"搜索剧名").performClick();settle(root,w,h)
            label(root,"取消").performClick();settle(root,w,h)
            assertFalse(input(page.view).isShown);assertFalse(input(page.view).hasFocus())
        }finally{shell?.close();host?.destroy();c.destroy()}
    }
    @Test fun phoneEmptySearchUsesRealActivityBackAndVisibleCancel()=exerciseActualActivityBack(411,891)
    @Test @Config(qualifiers="w800dp-h1280dp-port-mdpi") fun tabletEmptySearchUsesRealActivityBackAndVisibleCancel()=exerciseActualActivityBack(800,1280)

    private class Deferred(private val base:FakeTouchHost):TouchHost by base{
        val pending=mutableListOf<()->Unit>()
        override fun <T> work(action:()->T,done:(T)->Unit,failed:(Throwable)->Unit){pending+={try{done(action())}catch(t:Throwable){failed(t)}}}
        fun complete(){pending.removeAt(0).invoke();ShadowLooper.idleMainLooper()}
    }
    @Test fun cancelLateSearchRestoresTheSameRecommendationGridScrollFilterAndPagination(){
        val c=Robolectric.buildActivity(Activity::class.java).setup();val base=FakeTouchHost(c.get());val host=Deferred(base)
        val pages=mutableListOf<Int>();val page=DiscoverPage(host,0,discover={_,number->pages+=number;CatalogPage(rows(number),number<3)},search={q,_->CatalogPage(listOf(Series("query",q)),false)})
        try{
            c.get().setContentView(page.view);page.onShow();host.complete();settle(page.view)
            val browse=page.posterGrid;val g=all(browse).filterIsInstance<GridView>().single()
            org.robolectric.util.ReflectionHelpers.setField(g,"mOnScrollListener",Shadows.shadowOf(g).onScrollListener)
            g.scrollListBy(80);settle(page.view)
            val first=g.firstVisiblePosition;val top=g.getChildAt(0).top
            label(page.view,"搜索剧名").performClick();input(page.view).setText("迟到的查询");label(page.view,"搜索").performClick()
            assertEquals(1,host.pending.size)
            label(page.view,"取消").performClick();host.complete();settle(page.view)
            assertSame(browse,page.posterGrid);assertEquals(16,browse.itemCount);assertEquals(listOf(1),pages)
            assertEquals(first,g.firstVisiblePosition);assertEquals(top,g.getChildAt(0).top)
            assertEquals("",input(page.view).text.toString());assertTrue(base.library.searches().any{it.query=="迟到的查询"})
            repeat(20){if(g.canScrollVertically(1))g.scrollListBy(100)};settle(page.view)
            assertEquals(1,host.pending.size);host.complete();settle(page.view)
            assertEquals(listOf(1,2),pages);assertEquals(32,page.posterGrid.itemCount)
            label(page.view,"搜索剧名").performClick();settle(page.view)
            label(page.view,"迟到的查询").performClick();assertEquals(1,host.pending.size)
            host.complete();settle(page.view);assertEquals(1,page.posterGrid.itemCount)
            ime(page.view,false);assertTrue(page.onBack());settle(page.view)
            assertSame(browse,page.posterGrid);assertEquals(32,page.posterGrid.itemCount)
        }finally{page.close();base.destroy();c.pause().stop().destroy()}
    }
    @Test fun emptyResultErrorAndTypedOrClearedDraftAllCancelWithoutRefetchingBrowse(){
        val c=Robolectric.buildActivity(Activity::class.java).setup();val host=FakeTouchHost(c.get());var browseCalls=0
        var failure=false;val page=DiscoverPage(host,0,discover={_,_->browseCalls++;CatalogPage(rows(1),false)},search={_,_->if(failure)throw java.io.IOException("offline")else CatalogPage(emptyList(),false)})
        try{
            c.get().setContentView(page.view);page.onShow();settle(page.view)
            for(mode in listOf("empty","error","draft","clear")){
                label(page.view,"搜索剧名").performClick();input(page.view).setText("测试$mode")
                if(mode=="clear")input(page.view).text.clear()
                if(mode=="empty"||mode=="error"){failure=mode=="error";label(page.view,"搜索").performClick()}
                settle(page.view,800,480);label(page.view,"取消").performClick();settle(page.view,411,891)
                assertEquals(1,browseCalls);assertEquals(16,page.posterGrid.itemCount)
                assertFalse(input(page.view).isShown);assertEquals("",input(page.view).text.toString())
            }
        }finally{page.close();host.destroy();c.pause().stop().destroy()}
    }
    @Test fun cancelResumesAnInterruptedBrowsePageWithoutDroppingAlreadyLoadedCards(){
        val c=Robolectric.buildActivity(Activity::class.java).setup();val base=FakeTouchHost(c.get());val host=Deferred(base)
        val requested=mutableListOf<Int>();val categories=mutableListOf<DramaCategory>()
        val page=DiscoverPage(host,0,discover={type,number->requested+=number;categories+=type;CatalogPage(rows(number),number<2)})
        try{
            c.get().setContentView(page.view);page.onShow();host.complete();settle(page.view)
            label(page.view,"漫剧").performClick();host.complete();settle(page.view)
            val browse=page.posterGrid;val g=all(browse).filterIsInstance<GridView>().single()
            org.robolectric.util.ReflectionHelpers.setField(g,"mOnScrollListener",Shadows.shadowOf(g).onScrollListener)
            repeat(20){if(g.canScrollVertically(1))g.scrollListBy(100)};settle(page.view)
            assertEquals("viewport first=${g.firstVisiblePosition} last=${g.lastVisiblePosition} bottom=${g.getChildAt(g.childCount-1)?.bottom}/${g.height} direction=${field(browse,"direction")} fired=${field(browse,"nearEndFired")} more=${field(page,"hasMore")} loading=${field(page,"pageLoading")}",1,host.pending.size)
            label(page.view,"搜索剧名").performClick();label(page.view,"取消").performClick()
            assertSame(browse,page.posterGrid);assertEquals(16,browse.itemCount);assertEquals(2,host.pending.size)
            host.complete();settle(page.view);assertEquals(16,browse.itemCount)
            host.complete();settle(page.view);assertEquals(32,browse.itemCount)
            assertEquals(listOf(1,1,2,2),requested)
            assertTrue(categories.drop(1).all{it==DramaCategory.COMIC})
        }finally{page.close();base.destroy();c.pause().stop().destroy()}
    }
    @Test fun cancelKeepsTheOriginalRankingAndDoesNotReloadOrDeleteSearchHistory(){
        val c=Robolectric.buildActivity(Activity::class.java).setup();val host=FakeTouchHost(c.get());var rankings=0
        host.library.rememberSearch("历史保留",ContentType.SHORT)
        val page=DiscoverPage(host,1,rank={board->rankings++;RankSnapshot(board,listOf(Series("rank","原榜单")),ComicRanking(emptyMap(),totalPages=1,updatedText=""))})
        try{
            c.get().setContentView(page.view);page.onShow();settle(page.view)
            val original=all(page.view).filterIsInstance<TextView>().first{it.text=="原榜单"}
            label(page.view,"搜索剧名").performClick();settle(page.view)
            assertTrue(all(page.view).filterIsInstance<TextView>().any{it.text=="历史保留"&&it.isShown})
            label(page.view,"取消").performClick();settle(page.view)
            assertEquals(1,rankings);assertTrue(original.isShown)
            assertEquals("历史保留",host.library.searches().single().query)
        }finally{page.close();host.destroy();c.pause().stop().destroy()}
    }

}
