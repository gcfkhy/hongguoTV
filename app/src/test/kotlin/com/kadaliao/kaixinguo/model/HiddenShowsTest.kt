// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import dev.openhongguo.Album
import dev.openhongguo.Season
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HiddenShowsTest {
    private fun cards(vararg ids: String) = ids.map { Card(it, "同名剧") }

    private fun catalog() = FakeCatalog().apply {
        for (id in 1..6) playable(id.toString(), 1)
        val album = Album(seasons = listOf(
            Season(seriesId = "1", title = "上部", index = 1, episodeCount = 1),
            Season(seriesId = "2", title = "下部", index = 2, episodeCount = 1),
        ))
        for (id in listOf("1", "2")) {
            series[id] = series.getValue(id).copy(isMultiSeason = true)
            albums[id] = album
        }
    }

    @Test fun hideSkipsBothWaysAndKeepsHistoryAndFavoritesAcrossRestart() = runTest {
        val dir = tempDir()
        val model = testModel(backgroundScope, catalog(), dir = dir)
        val feed = Feed.of(backgroundScope, cards("3", "1", "2", "4"))
        val p = model.player
        model.favorites.add(Fav("1", "同名剧"))
        model.history.replace(listOf(Watch("1", episode = 1, position = 6.0)))
        p.browseShows(feed)
        runCurrent()
        p.swipe(1)
        runCurrent()
        assertTrue(p.hideFromBrowse("1", false, " 剧情老套 "))
        runCurrent()
        assertEquals("2", p.seriesID)
        assertFalse(p.hideFromBrowse("1", true, "stale"))
        p.swipe(-1)
        assertEquals("3", p.seriesID)
        p.swipe(1)
        assertEquals("2", p.seriesID)
        assertEquals(4, feed.cards.size)
        assertTrue(model.favorites.has("1"))
        assertNotNull(model.history.get("1"))
        assertFalse(model.library.snapshot().encode().contains("剧情老套"))
        model.flush()
        val fresh = testModel(backgroundScope, catalog(), dir = dir)
        val hidden = fresh.library.hiddenShows
        assertEquals("剧情老套", hidden.list.single().reason)
        assertEquals(cards("3", "2", "4"), hidden.visible(feed.cards))
        fresh.player.browseShows(Feed.of(backgroundScope, cards("1", "5")))
        assertEquals("5", fresh.player.seriesID)
        fresh.player.leave()
        fresh.playSeason("1")
        assertEquals("1", fresh.player.seriesID)
        hidden.restore("1")
        fresh.flush()
        assertTrue(HiddenShows(dir.resolve("data")).list.isEmpty())
        assertEquals(feed.cards, hidden.visible(feed.cards))
    }

    @Test fun wholeSeriesUsesSeasonIdsAndDoesNotMatchOtherShowsByName() = runTest {
        val model = testModel(backgroundScope, catalog())
        val p = model.player
        p.browseShows(Feed.of(backgroundScope, cards("1", "2", "3")))
        runCurrent()
        assertTrue(p.hideFromBrowse("1", true, ""))
        runCurrent()
        assertEquals("3", p.seriesID)
        assertFalse(p.canSwipe(-1))
        assertEquals(setOf("1", "2"), model.library.hiddenShows.list.map { it.id }.toSet())
        model.library.hiddenShows.restore("2")
        p.swipe(-1)
        assertEquals("2", p.seriesID)
    }

    @Test fun autoplayAndResumeDoNotReintroduceAnExcludedSeasonWhileBrowsing() = runTest {
        val model = testModel(backgroundScope, catalog())
        val feed = Feed.of(backgroundScope, cards("1", "2", "3"))
        val p = model.player
        model.library.hiddenShows.hide(listOf(HiddenShow("2", "下部")))
        p.browseShows(feed)
        runCurrent()
        p.ended()
        runCurrent()
        assertEquals("3", p.seriesID)
        p.browseShows(feed)
        assertEquals("1", p.seriesID)
        p.leave()
        model.playSeason("1")
        assertEquals("2", p.seriesID)
    }

    @Test fun alreadyLoadingPageCanBeEntirelyHidden() = runTest {
        val model = testModel(backgroundScope, catalog())
        val next = CompletableDeferred<FeedPage>()
        val feed = Feed(backgroundScope) { cursor ->
            if (cursor == "p2") next.await() else FeedPage(cards("5"))
        }
        feed.add(FeedPage(cards("3"), "p2", true))
        val p = model.player
        model.library.hiddenShows.hide(listOf(HiddenShow("4", "已隐藏")))
        p.browseShows(feed)
        runCurrent()
        p.hideFromBrowse("3", false, "")
        runCurrent()
        next.complete(FeedPage(cards("4"), "p3", true))
        runCurrent()
        assertEquals("5", p.seriesID)
        assertFalse(p.canSwipe(-1))
    }

    @Test fun showSwipesContinuePastAPageWhereAllShowsAreHidden() = runTest {
        val model = testModel(backgroundScope, catalog())
        val feed = Feed(backgroundScope) { cursor ->
            if (cursor == "p2") FeedPage(cards("4"), "p3", true) else FeedPage(cards("5"))
        }
        feed.add(FeedPage(cards("3"), "p2", true))
        model.library.hiddenShows.hide(listOf(HiddenShow("4", "已隐藏")))
        val p = model.player
        p.browseShows(feed)
        runCurrent()
        assertTrue(p.canSwipe(1))
        p.swipe(1)
        runCurrent()
        assertEquals("5", p.seriesID)
        p.swipe(-1)
        assertEquals("3", p.seriesID)
    }

    @Test fun leavingWhileWaitingForAnotherPageCannotRestartPlayback() = runTest {
        val model = testModel(backgroundScope, catalog())
        val next = CompletableDeferred<FeedPage>()
        val feed = Feed(backgroundScope) { next.await() }
        feed.add(FeedPage(cards("3"), "p2", true))
        val p = model.player
        p.browseShows(feed)
        runCurrent()
        p.hideFromBrowse("3", false, "")
        runCurrent()
        assertNull(model.session().player)
        p.leave()
        next.complete(FeedPage(cards("4")))
        runCurrent()
        assertFalse(p.isPresented)
        assertFalse(p.browsing)
    }

    @Test fun lastCardFallsBackThenExitsWhenEverythingIsHidden() = runTest {
        val model = testModel(backgroundScope, catalog())
        val feed = Feed.of(backgroundScope, cards("3", "4"))
        val p = model.player
        p.browseShows(feed)
        p.swipe(1)
        runCurrent()
        p.hideFromBrowse("4", false, "")
        runCurrent()
        assertEquals("3", p.seriesID)
        p.hideFromBrowse("3", false, "")
        runCurrent()
        assertFalse(p.isPresented)
        p.browseShows(feed)
        assertFalse(p.browsing)
        assertTrue(model.library.hiddenShows.visible(feed.cards).isEmpty())
    }
}
