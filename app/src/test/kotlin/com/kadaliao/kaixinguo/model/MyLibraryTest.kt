// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import com.hongguo.account.protocol.CloudReservation
import dev.openhongguo.ContentType
import dev.openhongguo.Series
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class MyLibraryTest {
    private val cover = "https://example.org/cover.jpg"
    private val time = Instant.parse("2026-11-01T10:12:13.123456Z")

    @Test fun oldFavoriteRowsAreRepairedAndSavedWithoutChangingFolderOrDate() = runTest {
        val dir = tempDir()
        val m = testModel(backgroundScope, dir = dir)
        val c = FakeCatalog()
        c.batch["111"] = Series(id="111", title="漫剧甲", coverUrl=cover, episodeCount=60,
            contentType=ContentType.MOTION_COMIC, isMultiSeason=true, seasonIndex=3)
        c.series["222"] = Series(id="222", title="真人乙", coverUrl=cover, episodeCount=23,
            contentType=ContentType.SHORT_PLAY)
        val old = listOf(Fav("111", "剧集 111", added=time, folder="周末"), Fav("222","222", added=time))
        m.favorites.replace(old)
        m.library.fillDetails(c, old)
        m.library.merge(CollectionBackup(emptyList(), old, emptyList(), emptyList()))
        m.flush()
        val saved = testModel(backgroundScope, dir = dir).favorites.list
        assertEquals(listOf("漫剧甲","真人乙"), saved.map { it.title })
        assertEquals(listOf("漫剧","真人剧"), saved.map { it.kind })
        assertEquals(listOf(60,23), saved.map { it.episodes })
        assertEquals(3, saved.first().season)
        assertEquals("周末", saved.first().folder)
        assertTrue(saved.all { it.cover == cover && it.added == time })
        assertTrue("getSeries:222" in c.calls)
    }

    @Test fun mergeRepairsSameTimestampRecordsAndKeepsNewerLocalProgress() = runTest {
        val m = testModel(backgroundScope)
        val old = Fav("100","剧集 100", added=time, folder="家庭")
        val history = Watch("200","来自本机",cover, episode=4, total=5, updated=time)
        m.history.replace(listOf(history))
        m.favorites.replace(listOf(old, Fav("200","剧集 200", added=time)))
        m.library.merge(CollectionBackup(listOf(history.copy(episode=1, updated=Instant.EPOCH)),
            listOf(old.copy(title="补全",cover=cover,folder="")), emptyList(), emptyList()))
        assertEquals(listOf("补全","来自本机"), m.favorites.list.map { it.title })
        assertEquals(4, m.history.get("200")!!.episode)
        assertEquals("家庭", m.favorites.list.first().folder)
        assertTrue(m.favorites.list.none { it.incomplete })
        m.favorites.remove("100")
        m.library.patchDetails(mapOf("100" to old.copy(title="迟到")), true)
        assertFalse(m.favorites.has("100"))
    }

    @Test fun completionAppliesToTheWholeSeriesAndCombinesWithFolderKindAndQuery() = runTest {
        val m = testModel(backgroundScope)
        val w = Watch("1", "短剧", episode=2, total=6, finished=true)
        assertFalse(w.completed())
        assertTrue(w.copy(episode=6).completed())
        assertFalse(w.copy(episode=6).completed(updating=true))
        assertFalse(w.copy(total=0).completed())
        assertTrue(w.copy(episode=6, finished=false, duration=60.0, position=58.0).completed())
        m.history.replace(listOf(w, w.copy(seriesID="2",episode=6)))
        m.favorites.replace(listOf(Fav("1","剧集甲",kind="漫剧", folder="周末"), Fav("2","剧集乙",kind="真人剧")))
        val entries = m.library.entries(ShelfTab.FAVORITES)
        val filter = ShelfFilter(query=" 甲 ", kind="漫剧", folder="周末", completion=1)
        assertTrue(filter.matches(ShelfTab.FAVORITES, entries.first()))
        assertFalse(filter.copy(completion=2).matches(ShelfTab.FAVORITES, entries.first()))
        assertFalse(filter.copy(folder="").matches(ShelfTab.FAVORITES, entries.first()))
        assertFalse(filter.copy(kind="真人剧").matches(ShelfTab.FAVORITES, entries.first()))
        assertEquals(listOf(false,true), m.library.entries(ShelfTab.HISTORY).map { it.complete })
        assertEquals("AI剧", showKind(Series(id="3", title="测试", category="AI短剧")))
    }

    @Test fun releasedReservationsStaySeparateFromFollowAlertsAndUnpublishedKeys() = runTest {
        val c = FakeCatalog()
        val lib = testModel(backgroundScope, c).library
        lib.toggleFollow(Fav("11","已追",episodes=4))
        lib.toggleFollow(Fav("12","本机预约"))
        assertFalse(lib.entries(ShelfTab.RESERVATIONS).single().online)
        c.batch["11"] = Series(id="11", title="已追",episodeCount=6)
        c.batch["12"] = Series(id="12", title="本机预约",episodeCount=8)
        lib.check(c)
        assertEquals(mapOf("11" to 6),lib.updates)
        assertTrue(lib.entries(ShelfTab.FOLLOWING).single().updated)
        assertTrue(lib.entries(ShelfTab.RESERVATIONS).single().online)
        val cloud = CloudReservation(com.hongguo.account.protocol.Series("reservation:45","云端预约"), false,0L)
        val rows = lib.entries(ShelfTab.RESERVATIONS, listOf(cloud))
        assertEquals(2, rows.size)
        assertEquals("reservation:45", rows.single {
            ShelfFilter(online=false).matches(ShelfTab.RESERVATIONS,it)
        }.item.seriesID)
        lib.seen("11",6)
        assertTrue(lib.updates.isEmpty())
        lib.toggleFollow(Fav("12","本机预约",episodes=8))
        assertEquals(2, lib.entries(ShelfTab.FOLLOWING).size)
        assertTrue(lib.entries(ShelfTab.RESERVATIONS).isEmpty())
    }

    @Test fun removingALikedShowFromItsFolderSurvivesTheNextMerge() = runTest {
        val lib = testModel(backgroundScope).library
        val item = Fav("555", "测试剧")
        lib.favorites.add(item.copy(folder = "周末"))
        lib.likes.add(item)
        lib.reuseDetails()
        assertEquals("", lib.likes.list.single().folder)
        lib.favorites.replace(lib.favorites.list.map { it.copy(folder = "") })
        // Older versions could also have copied the folder onto the like.
        lib.likes.replace(listOf(item.copy(folder = "周末")))
        lib.merge(CollectionBackup(emptyList(), listOf(item), emptyList(), emptyList()))
        assertEquals("", lib.favorites.list.single().folder)
    }

    @Test fun unavailableShowsDoNotStarveLaterCoverLookups() = runTest {
        val catalog = FakeCatalog()
        catalog.series["104"] = Series(id = "104", title = "第四部", coverUrl = cover)
        val lib = testModel(backgroundScope, catalog).library
        lib.favorites.replace((101..104).map { Fav(it.toString(), "剧集 $it") })
        lib.fillDetails(catalog, lib.favorites.list)
        assertEquals(3, catalog.calls.size)
        lib.fillDetails(catalog, lib.favorites.list)
        assertEquals("getSeries:104", catalog.calls.last())
        assertEquals(4, catalog.calls.size)
        assertEquals(cover, lib.favorites.list.last().cover)
        assertEquals("第四部", lib.favorites.list.last().title)
    }

    @Test fun journalSurvivesRestartOnlyForTheVerifiedOwner() {
        val dir = tempDir()
        val journal = SyncJournal(dir)
        val sec = SyncJournal.Section.HISTORY
        journal.record(sec,"11",time,true)
        assertEquals(0,journal.count)
        journal.open("verified-user")
        journal.record(sec,"11",time,true)
        journal.flush()
        val reloaded = SyncJournal(dir)
        reloaded.open("other-user")
        assertEquals(0,reloaded.count)
        reloaded.open("verified-user")
        assertEquals(time,reloaded.pending.single().at)
        reloaded.close()
        reloaded.flush()
        reloaded.open("verified-user")
        assertEquals(0,reloaded.count)
    }
}
