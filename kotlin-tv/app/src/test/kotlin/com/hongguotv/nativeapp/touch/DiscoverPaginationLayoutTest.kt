package com.hongguotv.nativeapp.touch

import android.app.Activity
import android.view.*
import android.widget.*
import com.hongguotv.core.*
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[26],qualifiers="w411dp-h891dp-port-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class DiscoverPaginationLayoutTest {
    private fun all(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))}else emptyList()
    private fun grid(v:View)=all(v).filterIsInstance<GridView>().let { views ->
        val shown=views.filter{it.isShown}
        assertTrue("only one browse/search viewport may be shown",shown.size<=1)
        shown.firstOrNull()?:views.first()
    }.also {
        // Robolectric 4.14 ShadowAbsListView.setOnScrollListener only stores the
        // listener in its shadow. Install that same listener into the real view,
        // so real GridView.layoutChildren/scrollListBy dispatch measured events.
        org.robolectric.util.ReflectionHelpers.setField(it,"mOnScrollListener",Shadows.shadowOf(it).onScrollListener)
    }
    private fun layout(v:View,w:Int=411,h:Int=891){if(v.parent!=null&&(v.layoutParams.width!=w||v.layoutParams.height!=h))v.layoutParams=v.layoutParams.apply{width=w;height=h};v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));v.layout(0,0,w,h)}
    private fun settle(v:View,w:Int=411,h:Int=891){grid(v);repeat(4){layout(v,w,h);ShadowLooper.idleMainLooper()}}
    private fun bottom(v: View, w: Int = 411, h: Int = 891) {
        val g = grid(v)
        settle(v, w, h)
        repeat(40) { if (g.canScrollVertically(1)) g.scrollListBy(maxOf(1, g.height / 2)) }
        settle(v, w, h)
    }
    private fun rows(n:Int,prefix:String)=(1..n).map{Series("$prefix-$it","剧$prefix-$it")}
    private fun click(v:View,text:String)=all(v).filterIsInstance<TextView>().single{it.text.toString()==text}.performClick()
    private fun withHost(test:(FakeTouchHost)->Unit){val c=Robolectric.buildActivity(Activity::class.java).setup();val h=FakeTouchHost(c.get());try{test(h)}finally{h.destroy();c.pause().stop().destroy()}}

    @Test fun discoveryActuallyPagesAtTheMeasuredBottomAcrossPhoneTabletAndRotation()=withHost{host->
        var calls=0
        val page=DiscoverPage(host,0,discover={_,_->calls++;CatalogPage(rows(16,"p$calls"),calls<3)})
        try{
            host.activity.setContentView(page.view);page.onShow();settle(page.view,600,960)
            assertEquals("the first viewport is not the bottom of four poster rows",1,calls)
            bottom(page.view,600,960);assertEquals(2,calls);assertEquals(32,page.posterGrid.itemCount)
            grid(page.view).setSelection(0);settle(page.view,360,800);assertEquals(2,calls)
            for((w,h) in listOf(411 to 891,800 to 480,960 to 600,600 to 960)){
                settle(page.view,w,h)
                assertEquals(WindowClass.gridColumns(w),grid(page.view).numColumns)
                assertEquals(2,calls)
            }
            bottom(page.view,360,800);assertEquals(3,calls);assertEquals(48,page.posterGrid.itemCount)
            bottom(page.view,360,800);assertEquals(3,calls)
            page.onHide();page.onShow();settle(page.view);assertEquals(3,calls)
        }finally{page.close()}
    }
    @Test fun shortFirstPageAutofillsWithoutInfiniteEmptyOrDuplicateRequests()=withHost{host->
        var calls=0
        val page=DiscoverPage(host,0,discover={_,_->calls++;CatalogPage(if(calls<=2)rows(1,"p$calls")else emptyList(),true)})
        try{
            host.activity.setContentView(page.view);page.onShow();settle(page.view)
            assertEquals(3,calls);assertEquals(2,page.posterGrid.itemCount)
            repeat(3){settle(page.view,800,600)};assertEquals(3,calls)
        }finally{page.close()}
    }
    @Test fun gridDoesNotLatchFromZeroVisibleChildrenAndDoesNotTreatAnUpwardScrollAsEnd()=withHost{host->
        val posters=PosterGridView(host.activity,host);host.activity.setContentView(posters);var calls=0
        posters.onNearEnd={calls++};posters.show(rows(16,"a"),true)
        posters.scrollListener.onScroll(grid(posters),0,0,0)
        assertEquals(0,calls)
        settle(posters,600,700);assertEquals(0,calls)
        bottom(posters,600,700);assertEquals(1,calls)
        posters.append(rows(16,"b"),true);settle(posters,600,700)
        grid(posters).scrollListBy(-20);settle(posters,600,700);assertEquals(1,calls)
        bottom(posters,600,700);assertEquals(2,calls)
    }
    @Test fun actualPullGesturesRequireTrueTopAtGestureStartAndCancelNeverRefreshes()=withHost{host->
        val posters=PosterGridView(host.activity,host);host.activity.setContentView(posters);var refresh=0;posters.onRefresh={refresh++}
        posters.show(rows(16,"a"),false);settle(posters,360,600);val g=grid(posters)
        g.scrollListBy(30);settle(posters,360,600)
        assertEquals(0,g.firstVisiblePosition);assertTrue(g.canScrollVertically(-1))
        fun swipe(cancel:Boolean){val t=android.os.SystemClock.uptimeMillis();g.onTouchEvent(MotionEvent.obtain(t,t,MotionEvent.ACTION_DOWN,100f,100f,0));g.onTouchEvent(MotionEvent.obtain(t,t+30,MotionEvent.ACTION_MOVE,100f,220f,0));g.onTouchEvent(MotionEvent.obtain(t,t+60,if(cancel)MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP,100f,220f,0))}
        swipe(false);assertEquals("first visible index zero is NOT sufficient: its top may be clipped",0,refresh)
        g.setSelection(0);settle(posters,360,600);assertFalse(g.canScrollVertically(-1))
        swipe(true);assertEquals(0,refresh)
        swipe(false);assertEquals(1,refresh)
    }
    @Test fun nextPageFailureKeepsCardsAndRetryDoesNotSkipTheFailedPage()=withHost{host->
        var calls=0;var fail=true;val requested=mutableListOf<Int>()
        val page=DiscoverPage(host,0,discover={_,number->calls++;requested+=number;if(number>1&&fail)throw IOException("offline");CatalogPage(rows(16,"p$number"),true)})
        try{
            host.activity.setContentView(page.view);page.onShow();settle(page.view)
            bottom(page.view);assertEquals(2,calls);assertEquals(16,page.posterGrid.itemCount)
            assertEquals(View.VISIBLE,grid(page.view).visibility)
            assertTrue(all(page.view).filterIsInstance<TextView>().any{it.isShown&&it.text.toString().contains("重试")})
            fail=false
            all(page.view).filterIsInstance<TextView>().single{it.isShown&&it.text.toString().contains("重试")}.performClick();settle(page.view)
            assertEquals(3,calls);assertEquals(32,page.posterGrid.itemCount)
            assertEquals(listOf(1,2,2),requested)
        }finally{page.close()}
    }
    private class Deferred(private val delegate: FakeTouchHost): TouchHost by delegate {
        val pending=mutableListOf<()->Unit>()
        override fun <T> work(action:()->T,done:(T)->Unit,failed:(Throwable)->Unit){
            pending += { try { done(action()) } catch(t:Throwable) { failed(t) } }
        }
        fun complete(index:Int=0){pending.removeAt(index).invoke();ShadowLooper.idleMainLooper()}
    }
    @Test fun inFlightPageIsDeduplicatedAndOldCategoryOrRankResponsesCannotPolluteTheNewList()=withHost{base->
        val host=Deferred(base);val requested=mutableListOf<Pair<DramaCategory,Int>>()
        val page=DiscoverPage(host,0,discover={type,number->requested+=type to number;CatalogPage(rows(16,"${type.name}-$number"),true)},rank={board->RankSnapshot(board,emptyList(),ComicRanking(emptyMap(),totalPages=1,updatedText=""))})
        try{
            base.activity.setContentView(page.view);page.onShow();assertEquals(1,host.pending.size)
            host.complete();settle(page.view);bottom(page.view)
            assertEquals(1,host.pending.size)
            repeat(3){page.posterGrid.onNearEnd()};assertEquals(1,host.pending.size)
            click(page.view,"漫剧");assertEquals(2,host.pending.size)
            host.complete(1);settle(page.view)
            assertTrue((grid(page.view).adapter.getItem(0)as Series).id.startsWith("COMIC-1"))
            host.complete(0);settle(page.view)
            assertEquals(16,page.posterGrid.itemCount)
            assertTrue((grid(page.view).adapter.getItem(0)as Series).id.startsWith("COMIC-1"))
            assertEquals(2,requested.last().second)
            bottom(page.view);assertEquals(1,host.pending.size)
            click(page.view,"排行榜");assertEquals(2,host.pending.size)
            host.complete(1);host.complete(0);settle(page.view)
            assertEquals(View.GONE,page.posterGrid.visibility)
            click(page.view,"推荐");host.complete();settle(page.view)
            assertEquals(View.VISIBLE,page.posterGrid.visibility)
            assertEquals(16,page.posterGrid.itemCount)
        }finally{page.close()}
    }
    @Test fun olderSearchKeepsItsCapturedQueryAndCannotReplaceNewerResults()=withHost{base->
        val host=Deferred(base);val queries=mutableListOf<String>()
        val page=DiscoverPage(host,0,discover={_,_->CatalogPage(rows(16,"browse"),false)},search={q,number->queries+=q;CatalogPage(rows(16,"$q-$number"),false)})
        try{
            base.activity.setContentView(page.view);page.onShow();host.complete();settle(page.view)
            click(page.view,"搜索剧名");all(page.view).filterIsInstance<EditText>().single().setText("旧关键词");click(page.view,"搜索")
            click(page.view,"搜索剧名");all(page.view).filterIsInstance<EditText>().single().setText("新关键词");click(page.view,"搜索")
            assertEquals(2,host.pending.size)
            host.complete(1);settle(page.view);host.complete(0);settle(page.view)
            assertEquals(listOf("新关键词","旧关键词"),queries)
            assertTrue((grid(page.view).adapter.getItem(0)as Series).id.startsWith("新关键词-1"))
            assertTrue(page.onBack());assertFalse(page.onBack());assertEquals(0,host.pending.size);settle(page.view)
            assertTrue((grid(page.view).adapter.getItem(0)as Series).id.startsWith("browse"))
        }finally{page.close()}
    }
    @Test fun duplicatePagesStopAutofillEvenWhenTheBackendClaimsMore()=withHost{host->
        var calls=0
        val page=DiscoverPage(host,0,discover={_,_->calls++;CatalogPage(rows(2,"same"),true)})
        try{
            host.activity.setContentView(page.view);page.onShow();settle(page.view)
            assertEquals(2,calls);assertEquals(2,page.posterGrid.itemCount)
            repeat(3){settle(page.view,800,600)};assertEquals(2,calls)
        }finally{page.close()}
    }

    @Test fun replacingAFilterWhileAnEndCheckIsQueuedMustWaitForTheNewLayout()=withHost{host->
        val posters=PosterGridView(host.activity,host);host.activity.setContentView(posters)
        var calls=0;posters.onNearEnd={calls++}
        posters.show(rows(16,"old"),true);settle(posters,600,700)
        val g=grid(posters)
        repeat(20){if(g.canScrollVertically(1))g.scrollListBy(200)}
        assertEquals(15,g.lastVisiblePosition)
        // Old rows still occupy the bottom, but setSelection(0) has not laid out yet.
        posters.show(rows(16,"new"),true)
        ShadowLooper.idleMainLooper()
        settle(posters,600,700)
        assertEquals(0,calls)
        assertEquals(0,g.firstVisiblePosition)
    }

}
