// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import dev.openhongguo.Album
import dev.openhongguo.Season
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SeasonNavigationTest {
    private fun catalog(firstCount: Int = 116) = FakeCatalog().apply {
        playable("11", 116)
        playable("22", 114)
        playable("33", 1)
        val album = Album(seasons = listOf(
            Season(seriesId = "33", index = 3, episodeCount = 1),
            Season(seriesId = "11", index = 1, episodeCount = firstCount),
            Season(seriesId = "22", index = 2, episodeCount = 114),
        ))
        for (id in series.keys.toList()) {
            series[id] = series.getValue(id).copy(isMultiSeason = true)
            albums[id] = album
        }
    }

    @Test fun swipeAfterAutoplayReplaysActualFinalEpisodeFromStart() = runTest {
        val video = FakeVideo()
        val model = testModel(backgroundScope, catalog(), video)
        val p = model.player
        p.play("11", 116)
        runCurrent()
        p.ended()
        runCurrent()
        assertEquals("22e1", video.loaded?.episodeId)
        assertTrue(model.history.get("11")!!.finished)
        assertTrue(p.hasPrevious && p.canSwipe(-1))
        p.swipe(-1)
        runCurrent()
        assertEquals("11e116", video.loaded?.episodeId)
        assertEquals(0.0, video.position, 0.0)
        assertEquals(1, p.page!!.part)
        p.swipe(1)
        runCurrent()
        assertEquals("22e1", video.loaded?.episodeId)
    }

    @Test fun directEntryLoadsPreviousSeasonOnlyOnDemandAndCorrectsStaleCount() = runTest {
        val catalog = catalog(firstCount = 105)
        val video = FakeVideo()
        val model = testModel(backgroundScope, catalog, video)
        val p = model.player
        model.library.configure(continuous = false)
        p.play("22", 1)
        runCurrent()
        assertTrue(p.hasPrevious)
        assertFalse("getSeries:11" in catalog.calls)
        p.step(-1)
        runCurrent()
        assertEquals("11e116", video.loaded?.episodeId)
        assertEquals(116, p.number)
        p.step(1)
        runCurrent()
        p.step(-1)
        runCurrent()
        assertEquals("11e116", video.loaded?.episodeId)
        assertEquals(1, catalog.calls.count { it == "getSeries:11" })
    }

    @Test fun ordinarySwipesDoNotChangeSeasonOrWrapAtTheStart() = runTest {
        val p = testModel(backgroundScope, catalog()).player
        p.play("22", 56)
        runCurrent()
        p.swipe(-1)
        assertEquals(55, p.number)
        p.swipe(1)
        assertEquals(56, p.number)
        assertEquals("22", p.seriesID)
        p.play("11", 1)
        runCurrent()
        assertFalse(p.hasPrevious || p.canSwipe(-1))
        p.swipe(-1)
        assertEquals("11", p.seriesID)
        assertEquals(1, p.number)
    }

    @Test fun aSingleEpisodeSeasonCanGoBackOneSeasonOnly() = runTest {
        val p = testModel(backgroundScope, catalog()).player
        p.play("33", 1)
        runCurrent()
        assertFalse(p.hasNext)
        p.swipe(-1)
        runCurrent()
        assertEquals("22", p.seriesID)
        assertEquals(114, p.number)
        p.swipe(-1)
        assertEquals(113, p.number)
    }

    @Test fun gapsAndUnreleasedSeasonsAreNotCrossed() = runTest {
        val catalog = catalog(firstCount = 0)
        catalog.episodes["22"] = episodes("22", 3).filterNot { it.number == 2 }
        val p = testModel(backgroundScope, catalog).player
        p.play("22", 3)
        runCurrent()
        assertFalse(p.hasPrevious)
        p.step(-1)
        assertEquals(3, p.number)
        p.play("22", 1)
        runCurrent()
        assertFalse(p.canSwipe(-1))
        p.swipe(-1)
        assertFalse(p.canSwipe(1))
        p.swipe(1)
        assertEquals("22", p.seriesID)
        assertEquals(1, p.number)
    }

    @Test fun retryAfterPreviousSeasonLoadFailsResolvesItsRealLastEpisode() = runTest {
        val catalog = catalog(firstCount = 105)
        val first = catalog.series.remove("11")!!
        val video = FakeVideo()
        val p = testModel(backgroundScope, catalog, video).player
        p.play("22", 1)
        runCurrent()
        p.swipe(-1)
        runCurrent()
        assertTrue(p.state is PlayerState.Failed)

        catalog.series["11"] = first
        p.retry()
        runCurrent()
        assertEquals("11e116", video.loaded?.episodeId)
        assertEquals(0.0, video.position, 0.0)
    }

    @Test fun missingMiddleEpisodeDoesNotOfferOrPreloadTheNextSeason() = runTest {
        val catalog = catalog()
        catalog.episodes["11"] = episodes("11", 116).filterNot { it.number == 57 }
        val video = FakeVideo()
        val m = testModel(backgroundScope, catalog, video)
        m.player.play("11", 56)
        runCurrent()
        video.reports(TimeControl.PLAYING)
        m.player.ended()
        runCurrent()
        assertFalse(m.player.hasNext)
        assertFalse("getSeries:22" in catalog.calls)
        val resume = m.resumePoint(m.seriesPage("11"))
        assertEquals("11", resume.seriesID)
        assertEquals(56, resume.number)
    }

    @Test fun aLaterSelectionSupersedesAnUnfinishedCrossSeasonLoad() = runTest {
        val video = FakeVideo()
        val p = testModel(backgroundScope, catalog(), video).player
        p.play("22", 1)
        runCurrent()
        p.step(-1)
        p.play("11", 10)
        runCurrent()
        assertEquals("11e10", video.loaded?.episodeId)
    }
}
