// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import dev.openhongguo.Album
import dev.openhongguo.Season
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowseSwipesTest {
    private val cards = listOf(Card("1", "甲"), Card("2", "乙"), Card("3", "丙"))

    private fun catalog() = FakeCatalog().apply {
        for (id in 1..4) playable(id.toString(), 8)
    }

    @Test fun toolbarBackSavesEpisode57AndReturnsToTheNextVisibleShow() = runTest {
        val video = FakeVideo()
        val model = testModel(backgroundScope, catalog().apply { playable("1", 60) }, video)
        model.library.hiddenShows.hide(listOf(HiddenShow("2", "乙")))
        val p = model.player
        p.browseShows(Feed.of(backgroundScope, cards + Card("4", "丁")))
        runCurrent()
        p.play("1", 57)
        runCurrent()
        video.reports(TimeControl.PLAYING)
        video.position = 4.0
        video.duration = 50.0
        assertFalse(p.swipesChangeShows)
        assertNull(p.backFromPlayback(toolbar = true))
        runCurrent()
        assertEquals(57, model.history.get("1")?.episode)
        assertEquals(4.0, model.history.get("1")!!.position, .01)
        assertTrue(p.isPresented)
        assertTrue(p.browsing)
        assertTrue(p.swipesChangeShows)
        assertEquals("3", p.seriesID)
        assertEquals(1, p.number)
        advanceTimeBy(1_501)
        assertFalse(p.backReturnsHome)
        assertNull(p.backFromPlayback(toolbar = true))
        runCurrent()
        assertEquals("4", p.seriesID)
        advanceTimeBy(1_501)
        assertNotNull(p.backFromPlayback(toolbar = true))
        assertEquals("4", p.seriesID)
        assertTrue(p.browsing && p.isPresented)
        assertFalse(model.library.hiddenShows.has("1"))
    }

    @Test fun systemBackReturnsToBrowsingThenExitsThePreviewAndOrdinaryBackStillLeaves() = runTest {
        val p = testModel(backgroundScope, catalog()).player
        p.browseShows(Feed.of(backgroundScope, cards))
        runCurrent()
        p.step(1)
        runCurrent()
        p.backFromPlayback(toolbar = false)
        runCurrent()
        assertEquals("2", p.seriesID)
        assertTrue(p.browsing && p.isPresented)
        p.backFromPlayback(toolbar = false)
        assertFalse(p.browsing || p.isPresented)
        p.play("1", 7)
        runCurrent()
        p.backFromPlayback(toolbar = true)
        assertFalse(p.isPresented)
    }

    @Test fun consecutiveBackExitsEvenIfTheNextShowResumesAnEpisode() = runTest {
        val model = testModel(backgroundScope, catalog())
        model.history.replace(listOf(Watch("2", episode = 4, position = 30.0)))
        val p = model.player
        val feed = Feed.of(backgroundScope, cards)
        p.browseShows(feed)
        runCurrent()
        p.play("1", 7)
        runCurrent()
        p.backFromPlayback(toolbar = true)
        runCurrent()
        assertEquals("2", p.seriesID)
        assertEquals(4, p.number)
        assertTrue(p.isPresented && p.browsing && p.backReturnsHome)
        advanceTimeBy(1_499)
        p.backFromPlayback(toolbar = true)
        runCurrent()
        assertFalse(p.isPresented || p.browsing || p.backReturnsHome)
        assertEquals("2", p.seriesID)
        assertFalse(p.video.wantsToPlay)

        // Reopening the same feed immediately starts a fresh sequence.
        p.browseShows(feed)
        runCurrent()
        p.backFromPlayback(toolbar = true)
        runCurrent()
        assertEquals("2", p.seriesID)
        assertTrue(p.isPresented && p.browsing)
    }

    @Test fun secondBackExitsWhilePagingAndLateResultsDoNotRestartPlayback() = runTest {
        val more = CompletableDeferred<FeedPage>()
        val feed = Feed(backgroundScope) { more.await() }
        feed.add(FeedPage(cards.take(1), "p2", true))
        val p = testModel(backgroundScope, catalog()).player
        p.browseShows(feed)
        runCurrent()
        launch { p.backFromPlayback(toolbar = true) }
        runCurrent()
        assertTrue(p.backReturnsHome && p.isPresented)
        advanceTimeBy(200)
        p.backFromPlayback(toolbar = true)
        assertFalse(p.isPresented || p.browsing || p.backReturnsHome)
        more.complete(FeedPage(cards.drop(1)))
        runCurrent()
        assertEquals("1", p.seriesID)
        assertFalse(p.isPresented || p.browsing || p.video.wantsToPlay)
    }

    @Test fun consecutiveBackExitsAtTheEndOfTheFeed() = runTest {
        val p = testModel(backgroundScope, catalog()).player
        p.browseShows(Feed.of(backgroundScope, cards.take(1)))
        runCurrent()
        assertNotNull(p.backFromPlayback(toolbar = true))
        assertTrue(p.isPresented && p.backReturnsHome)
        p.backFromPlayback(toolbar = true)
        assertFalse(p.isPresented || p.browsing)
    }

    @Test fun otherNavigationAndLeavingTheAppCancelTheSecondPress() = runTest {
        val p = testModel(backgroundScope, catalog()).player
        p.browseShows(Feed.of(backgroundScope, cards))
        runCurrent()
        p.backFromPlayback(toolbar = true)
        runCurrent()
        p.step(1)
        assertFalse(p.backReturnsHome)
        p.backFromPlayback(toolbar = true)
        runCurrent()
        assertEquals("3", p.seriesID)
        assertTrue(p.isPresented && p.backReturnsHome)
        p.swipe(-1)
        assertFalse(p.backReturnsHome)
        p.backFromPlayback(toolbar = true)
        runCurrent()
        p.leaveApp()
        p.returnToApp()
        assertFalse(p.backReturnsHome)
    }

    @Test fun aSingleBackSkipsAHiddenPageAndAdvancesOnce() = runTest {
        val model = testModel(backgroundScope, catalog())
        val more = CompletableDeferred<FeedPage>()
        val feed = Feed(backgroundScope) { cursor ->
            if (cursor == "p2") more.await() else FeedPage(listOf(cards.last(), Card("4", "丁")))
        }
        feed.add(FeedPage(cards.take(1), "p2", true))
        model.library.hiddenShows.hide(listOf(HiddenShow("2", "乙")))
        val p = model.player
        p.browseShows(feed)
        runCurrent()
        launch { p.backFromPlayback(toolbar = true) }
        runCurrent()
        assertEquals("1", p.seriesID)
        more.complete(FeedPage(listOf(cards[1]), "p3", true))
        runCurrent()
        assertEquals("3", p.seriesID)
        assertTrue(p.browsing && p.isPresented)
    }

    @Test fun aLatePageCannotReplaceTheEpisodeChosenWhileWaiting() = runTest {
        val more = CompletableDeferred<FeedPage>()
        val feed = Feed(backgroundScope) { more.await() }
        feed.add(FeedPage(cards.take(1), "p2", true))
        val p = testModel(backgroundScope, catalog()).player
        p.browseShows(feed)
        runCurrent()
        launch { p.backFromPlayback(toolbar = true) }
        runCurrent()
        p.play("1", 7)
        more.complete(FeedPage(cards.drop(1)))
        runCurrent()
        assertEquals("1", p.seriesID)
        assertEquals(7, p.number)
        assertTrue(p.browsing && p.isPresented)
    }

    @Test fun aFailedPageKeepsTheCurrentShowOpen() = runTest {
        val feed = Feed(backgroundScope) { throw java.io.IOException("offline") }
        feed.add(FeedPage(cards.take(1), "p2", true))
        val p = testModel(backgroundScope, catalog()).player
        p.browseShows(feed)
        runCurrent()
        assertNotNull(p.backFromPlayback(toolbar = true))
        assertEquals("1", p.seriesID)
        assertTrue(p.browsing && p.isPresented)
    }

    @Test fun arrowsThenSwipesPlayEightAndSixWithoutChangingShows() = runTest {
        val p = testModel(backgroundScope, catalog()).player
        p.browseShows(Feed.of(backgroundScope, cards))
        runCurrent()
        assertTrue(p.swipesChangeShows)
        p.swipe(1)
        runCurrent()
        assertEquals("2", p.seriesID)
        repeat(6) { p.step(1) }
        runCurrent()
        assertEquals(7, p.number)
        assertTrue(p.browsing)
        assertFalse(p.swipesChangeShows)
        p.swipe(1)
        runCurrent()
        assertEquals("2", p.seriesID)
        assertEquals(8, p.number)
        assertFalse(p.canSwipe(1))
        p.swipe(1)
        assertEquals("2", p.seriesID)
        p.swipe(-1)
        p.swipe(-1)
        runCurrent()
        assertEquals("2", p.seriesID)
        assertEquals(6, p.number)
    }

    @Test fun autoplayLocksEpisodeSwipesEvenAfterReturningToTheFirstEpisode() = runTest {
        val p = testModel(backgroundScope, catalog()).player
        p.browseShows(Feed.of(backgroundScope, cards))
        runCurrent()
        p.ended()
        runCurrent()
        assertEquals(2, p.number)
        assertFalse(p.swipesChangeShows)
        p.swipe(-1)
        assertEquals(1, p.number)
        p.swipe(1)
        assertEquals(2, p.number)
        assertEquals("1", p.seriesID)
        p.useShowSwipes(true)
        p.swipe(1)
        assertEquals("2", p.seriesID)
        assertEquals(1, p.number)
        assertTrue(p.swipesChangeShows)
    }

    @Test fun savedSeventhEpisodeStartsInEpisodeModeAndCanStillBeHidden() = runTest {
        val model = testModel(backgroundScope, catalog())
        model.history.replace(listOf(Watch("1", episode = 7, position = 40.0)))
        val p = model.player
        p.browseShows(Feed.of(backgroundScope, cards))
        runCurrent()
        assertEquals(7, p.number)
        assertTrue(p.canSwipe(-1))
        p.swipe(-1)
        assertEquals(6, p.number)
        p.swipe(1)
        assertEquals(7, p.number)
        assertTrue(p.hideFromBrowse("1", false, ""))
        runCurrent()
        assertEquals("2", p.seriesID)
        assertFalse(p.canSwipe(-1))
        p.endBrowse()
        assertFalse(p.browsing)
        p.swipe(1)
        assertEquals("2", p.seriesID)
        assertEquals(2, p.number)
    }

    @Test fun crossingASeasonOutsideTheFeedKeepsTheOriginalBrowsePosition() = runTest {
        val catalog = catalog().apply {
            val album = Album(seasons = listOf(
                Season(seriesId = "1", index = 1, episodeCount = 8),
                Season(seriesId = "4", index = 2, episodeCount = 8),
            ))
            for (id in listOf("1", "4")) {
                series[id] = series.getValue(id).copy(isMultiSeason = true)
                albums[id] = album
            }
        }
        val p = testModel(backgroundScope, catalog).player
        p.browseShows(Feed.of(backgroundScope, cards))
        runCurrent()
        p.play("1", 8)
        runCurrent()
        p.ended()
        runCurrent()
        assertEquals("4", p.seriesID)
        assertEquals(1, p.number)
        assertTrue(p.browsing)
        assertFalse(p.swipesChangeShows)
        p.swipe(-1)
        runCurrent()
        assertEquals("1", p.seriesID)
        assertEquals(8, p.number)
        p.swipe(1)
        runCurrent()
        assertEquals("4", p.seriesID)
        p.useShowSwipes(true)
        p.swipe(1)
        assertEquals("2", p.seriesID)
    }
}
