// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowseNavigationTest {
    private val cards = listOf(Card("1", "甲"), Card("2", "乙"), Card("3", "丙"))

    private fun catalog() = FakeCatalog().apply {
        cards.forEach { playable(it.id, 8) }
    }

    @Test fun doubleBackStillExitsAfterHidingTheLastLoadedCard() = runTest {
        val next = CompletableDeferred<FeedPage>()
        val feed = Feed(backgroundScope) { next.await() }
        feed.add(FeedPage(cards.take(1), "p2", true))
        val p = testModel(backgroundScope, catalog()).player
        p.browseShows(feed)
        runCurrent()
        assertTrue(p.hideFromBrowse("1", false, ""))
        runCurrent()
        assertNull(p.seriesID)
        launch { p.backFromPlayback(toolbar = true) }
        runCurrent()
        advanceTimeBy(300)
        p.backFromPlayback(toolbar = true)
        next.complete(FeedPage(cards.drop(1)))
        runCurrent()
        assertFalse("The late page must not reopen playback", p.isPresented)
        assertFalse(p.browsing || p.video.wantsToPlay)
    }

    @Test fun openingCommentsWhileWaitingCancelsThePendingShowChange() = runTest {
        val next = CompletableDeferred<FeedPage>()
        val feed = Feed(backgroundScope) { next.await() }
        feed.add(FeedPage(cards.take(1), "p2", true))
        val p = testModel(backgroundScope, catalog()).player
        p.browseShows(feed)
        runCurrent()
        launch { p.backFromPlayback(toolbar = true) }
        runCurrent()
        // Opening the comment panel cancels navigation but keeps the shared feed load alive.
        p.cancelBrowseBack()
        next.complete(FeedPage(cards.drop(1)))
        runCurrent()
        assertEquals("1", p.seriesID)
        assertFalse(p.backReturnsHome)
        assertEquals(3, feed.cards.size)
    }

    @Test fun choosingAnEpisodeOnTheTabletInterruptsConsecutiveBackPresses() = runTest {
        val p = testModel(backgroundScope, catalog()).player
        p.browseShows(Feed.of(backgroundScope, cards))
        runCurrent()
        p.backFromPlayback(toolbar = true)
        runCurrent()
        assertTrue(p.backReturnsHome)
        // The tablet episode rail stays open instead of opening the phone's modal panel.
        p.useShowSwipes(false)
        p.play("2", 4)
        runCurrent()
        p.backFromPlayback(toolbar = true)
        runCurrent()
        assertTrue("Selection must start a new sequence", p.isPresented)
        assertEquals("3", p.seriesID)
    }

    @Test fun slowPageStillAdvancesWhenOnlyTheDoublePressWindowExpired() = runTest {
        val next = CompletableDeferred<FeedPage>()
        val feed = Feed(backgroundScope) { next.await() }
        feed.add(FeedPage(cards.take(1), "p2", true))
        val p = testModel(backgroundScope, catalog()).player
        p.browseShows(feed)
        runCurrent()
        launch { p.backFromPlayback(toolbar = true) }
        runCurrent()
        advanceTimeBy(2_000)
        assertFalse(p.backReturnsHome)
        next.complete(FeedPage(cards.drop(1)))
        runCurrent()
        assertTrue(p.isPresented)
        assertEquals("2", p.seriesID)
        assertFalse(p.backReturnsHome)
    }
}
