package com.kadaliao.kaixinguo.model

import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MobileTest {
    @Test fun shareTargets() {
        assertEquals("7345000", shareId("《测试》\n短剧播放器  duanjuplayer://series/7345000"))
        assertEquals("450", shareId("https://novelquickapp.com/hongguo/ug/pages/video-animation-share?series_id=450&from=app"))
        assertNull(shareId("https://example.org/x?series_id=1234"))
        assertNull(shareId("duanjuplayer://series/abc"))
        assertNull(shareId("https://fakehongguoduanju.com/?book_id=1234"))
    }

    @Test fun switchingOffAutoplayStillAllowsManualStep() = runTest {
        val catalog = FakeCatalog()
        catalog.playable("1", 3)
        val model = testModel(backgroundScope, catalog)
        val p = model.player
        model.library.configure("dark", false)
        p.play("1", 1)
        runCurrent()
        p.ended()
        assertEquals(1, p.number)
        p.step(1)
        runCurrent()
        assertEquals(2, p.number)
        model.library.configure(continuous = true)
        p.ended()
        assertEquals(3, p.number)
    }

    @Test fun browseStaysSeparateFromEpisodeButtons() = runTest {
        val catalog = FakeCatalog()
        catalog.playable("1", 2)
        catalog.playable("2", 2)
        val model = testModel(backgroundScope, catalog)
        val feed = Feed(backgroundScope, null)
        feed.add(FeedPage(listOf(Card("1", "A"), Card("2", "B"))))
        val p = model.player
        p.browseShows(feed)
        runCurrent()
        assertTrue(p.browsing)
        assertEquals("1", p.seriesID)
        assertFalse(p.canSwipe(-1))
        p.swipe(1)
        runCurrent()
        assertEquals("2", p.seriesID)
        assertFalse(p.canSwipe(1))
        p.step(1)
        runCurrent()
        assertEquals(2, p.number)
        p.leave()
        assertFalse(p.browsing)
    }

    @Test fun backupMergesNewerProgressAndPersistsLocally() = runTest {
        val dir = tempDir()
        val model = testModel(backgroundScope, dir = dir)
        val lib = model.library
        val item = Fav("23", "凌晨两点", episodes = 15)
        lib.configure("dark", false)
        lib.likes.add(item)
        lib.favorites.add(item)
        lib.toggleFollow(item)
        val before = Watch("23", episode = 7, position = 14.2, updated = Instant.parse("2026-11-09T00:00:00Z"), watched = listOf(1, 4))
        lib.history.replace(listOf(before))
        val raw = lib.snapshot().encode()
        assertFalse(raw.contains("token"))
        val backup = CollectionBackup.decode(raw)
        assertEquals(4, backup.size)
        val newer = before.copy(episode = 8, position = 9.5, updated = before.updated.plusSeconds(60), watched = listOf(7))
        lib.history.replace(listOf(newer))
        lib.merge(backup)
        lib.merge(backup)
        model.flush()
        val reopened = testModel(backgroundScope, dir = dir).library
        assertEquals("dark", reopened.theme)
        assertFalse(reopened.autoplay)
        assertEquals(4, reopened.snapshot().size)
        assertEquals(listOf(1, 4, 7), reopened.history.list.single().watched)
        assertEquals(8, reopened.history.list.single().episode)
        assertEquals(9.5, reopened.history.list.single().position, 0.01)
    }

    @Test fun malformedBackupCannotReplaceExistingLists() {
        val invalid = listOf("{}", "{\"format\":\"no\"}", CollectionBackup(
            emptyList(), listOf(Fav("44", "测试", "file:///tmp/local")), emptyList(), emptyList()
        ).encode())
        for (s in invalid) assertTrue(runCatching { CollectionBackup.decode(s) }.isFailure)
    }

    @Test fun aFinishedEpisodeContinuesWithTheNextAfterRestart() = runTest {
        val catalog = FakeCatalog()
        catalog.playable("41", 9)
        val model = testModel(backgroundScope, catalog)
        model.history.record(Watch("41", episode = 4, total = 9, finished = true))
        model.playSeason("41")
        runCurrent()
        assertEquals(5, model.player.number)
    }

    @Test fun refreshOfFollowedCountDoesNotRegress() = runTest {
        val lib = testModel(backgroundScope).library
        lib.toggleFollow(Fav("8","A", episodes = 20))
        lib.seen("8", 24)
        lib.seen("8", 22)
        assertEquals(24, lib.following.list.single().episodes)
        lib.toggleFollow(Fav("8","A"))
        assertTrue(lib.following.list.isEmpty())
    }
}
