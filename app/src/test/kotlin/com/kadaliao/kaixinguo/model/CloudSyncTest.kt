// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import com.hongguo.account.protocol.*
import com.hongguo.android.comments.*
import androidx.compose.runtime.snapshots.Snapshot
import dev.openhongguo.Episode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class CloudSyncTest {
    private val credentials = AccountCredentials("unit-test-session")
    private val series = Series("123", "测试剧集", badge = "全12集")
    private val remote = CloudProgress(series, "456", 2, 24500, 61000, 1660000000L, 12)
    private inner class FakeService : AccountApi {
        var writes = 0
        var polls = 0
        var offlineExtras = false
        var expired = false
        var failWrite = false
        var accountId = "12"
        var recent = listOf(remote)
        val added = mutableListOf<String>()
        var error = false
        var rejected = false
        var message = ""
        var progress: CloudProgress? = null
        override fun verify(credentials: AccountCredentials): Identity {
            if (rejected) throw AccountProtocolException("未通过验证")
            return Identity(credentials, CloudProfile(accountId, "模拟用户"))
        }
        override fun history(owner: Identity): List<CloudProgress> {
            polls++
            if (expired) throw AccountProtocolException("过期", requiresLogin = true)
            return recent
        }
        override fun favorites(owner: Identity): List<CloudFavorite> {
            if (error) throw IOException("offline")
            return listOf(CloudFavorite(series, 1660000000L)) +
                added.map { CloudFavorite(Series(it, "新增"), 1660000000L) }
        }
        override fun likes(owner: Identity): List<CloudLike> {
            if (offlineExtras) throw IOException("offline")
            return listOf(CloudLike(Series("888", "点赞剧"), 1660000000L))
        }
        override fun reservations(owner: Identity, online: Boolean): List<CloudReservation> {
            if (offlineExtras) throw IOException("offline")
            val id = if (online) "991" else "reservation:992"
            return listOf(CloudReservation(Series(id, "预约剧"), online, 0L, itemId = id))
        }
        override fun favorite(owner: Identity, id: String) {
            writes++
            if (failWrite) throw IOException("unconfirmed")
            added += id
        }
        override fun progress(owner: Identity, item: CloudProgress) { writes++; progress = item }
        override fun comments(owner: Identity, series: String, ep: String, next: String?, check: () -> Unit) =
            EpisodeCommentPage(emptyList(), null)
        override fun send(owner: Identity, series: String, ep: String, text: String, check: () -> Unit): EpisodeComment? {
            check()
            writes++
            message = text
            if (error) throw EpisodeCommentSendUnconfirmedException()
            return null
        }
        override fun cancel() {}
    }
    private fun TestScope.session(api: FakeService, m: AppModel = testModel(backgroundScope)) =
        HongguoAccount(m, File(tempDir(), "login"), api = api, io = StandardTestDispatcher(testScheduler),
            elapsedMillis = { testScheduler.currentTime })

    @Test fun verifiedNameClearsOnLogoutAndExpiredSession() = runTest {
        val api = FakeService()
        val s = session(api)
        assertNull(s.name)
        s.connect(credentials, false)
        assertEquals("模拟用户", s.name)
        s.logout()
        assertNull(s.name)
        s.connect(credentials, false)
        api.expired = true
        assertTrue(runCatching { s.pull(s.owner!!) }.isFailure)
        assertNull(s.name)
    }

    @Test fun progressUsesMillisecondsAndOneBasedLocalNumbers() {
        val item = fromCloud(listOf(remote), emptyList()).watches.single()
        assertEquals(3, item.episode)
        assertEquals(24.5, item.position, 0.001)
        assertEquals(61.0, item.duration, 0.001)
        assertEquals(Instant.ofEpochSecond(1660000000), item.updated)
        val out = toCloud(item, "456", 12)
        assertEquals(24500L, out.position)
        assertEquals(2, out.episodeIndex)
        assertEquals(61000L, toCloud(item.copy(finished = true, position = 0.0), "456", 12).position)
    }

    @Test fun manualPullOutsideForegroundPreservesNewerLocalState() = runTest {
        val m = testModel(backgroundScope)
        val api = FakeService()
        val s = session(api,m)
        m.history.record(Watch("123", episode = 5, position = 8.0))
        s.connect(credentials, false)
        assertTrue(m.favorites.list.isEmpty())
        s.pull(s.owner!!)
        s.pull(s.owner!!)
        assertEquals(1, m.favorites.list.size)
        assertEquals(5, m.history.get("123")!!.episode)
        assertEquals(0, api.writes)
        assertFalse(m.library.snapshot().encode().contains(credentials.cookie))
    }

    @Test fun foregroundPullsOnLoginAtSixtySecondsAndAfterLongAbsence() = runTest {
        val api = FakeService()
        val m = testModel(backgroundScope)
        val s = session(api, m)
        val job = backgroundScope.launch { s.foregroundSync() }
        runCurrent()
        assertEquals(0, api.polls)
        s.connect(credentials, false)
        Snapshot.sendApplyNotifications()
        runCurrent()
        assertEquals(1, api.polls)
        assertTrue(m.favorites.has("123"))
        assertTrue(m.library.likes.has("888"))
        assertEquals(2, s.reservations.size)
        advanceTimeBy(59_999)
        runCurrent()
        assertEquals(1, api.polls)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, api.polls)
        job.cancel()
        advanceTimeBy(180_000)
        assertEquals(2, api.polls)
        backgroundScope.launch { s.foregroundSync() }
        runCurrent()
        assertEquals(3, api.polls)
        api.expired = true
        advanceTimeBy(180_000)
        runCurrent()
        assertEquals(4, api.polls)
        assertNull(s.owner)
        assertEquals(0, api.writes)
    }

    @Test fun onlyNewLocalEditsAreUploadedOnceAndLastPositionWins() = runTest {
        val api = FakeService()
        val catalog = FakeCatalog().apply {
            episodes["124"] = listOf(Episode(id="456", seriesId="124", number=2, playable=true))
        }
        val m = testModel(backgroundScope, catalog)
        m.history.record(Watch("124", episode=2, position=10.0, duration=45.0, total=12))
        m.favorites.add(Fav("777", "旧收藏"))
        val s = session(api, m)
        s.connect(credentials, false)
        backgroundScope.launch { s.foregroundSync() }
        runCurrent()
        m.history.record(m.history.get("124")!!)
        m.library.merge(CollectionBackup(listOf(Watch("222", episode=1, position=12.0)),
            listOf(Fav("223","导入")), emptyList(), emptyList()))
        assertEquals(0, m.library.journal.count)
        m.history.record(m.history.get("124")!!.copy(position=14.0))
        m.history.record(m.history.get("124")!!.copy(position=15.5))
        m.favorites.add(Fav("999","新增"))
        m.library.likes.add(Fav("8888","仅本机"))
        m.library.toggleFollow(Fav("667","追更", episodes=6))
        m.favorites.add(Fav("444","取消"))
        m.favorites.remove("444")
        assertEquals(2, m.library.journal.count)
        advanceTimeBy(59_999)
        assertEquals(0, api.writes)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("999"), api.added)
        assertEquals("124", api.progress!!.series.id)
        assertEquals(15500L, api.progress!!.position)
        assertEquals(0, m.library.journal.count)
        advanceTimeBy(60_001)
        assertEquals(2, api.writes)
        s.pushFavorite(s.owner!!, m.favorites.list.first { it.seriesID == "777" })
        assertEquals(listOf("999","777"), api.added)
    }

    @Test fun failedResumeAndBufferingNeverUploadTheRewindButPlaybackDoes() = runTest {
        val catalog = FakeCatalog().apply {
            playable("124", 2)
            episodes["124"] = listOf(Episode(id = "456", seriesId = "124", number = 2, playable = true))
        }
        val api = FakeService()
        val video = FakeVideo()
        val m = testModel(backgroundScope, catalog, video)
        m.history.record(Watch("124", episode = 2, position = 30.0, duration = 45.0, total = 2))
        val before = m.history.get("124")
        val s = session(api, m)
        s.connect(credentials, false)
        val who = s.owner!!

        // The episode is listed but its playback request fails.
        m.playSeason("124")
        runCurrent()
        assertTrue(m.player.state is PlayerState.Failed)
        assertEquals(before, m.history.get("124"))
        assertEquals(0, m.library.journal.count)
        s.pull(who)
        assertEquals(0, api.writes)

        catalog.playbacks["456"] = catalog.playbacks.getValue("124e2")
        m.player.retry()
        runCurrent()
        assertEquals(27.0, video.position, 0.0)
        video.reports(TimeControl.WAITING)
        video.reports(TimeControl.PAUSED)
        assertEquals(before, m.history.get("124"))
        assertEquals(0, m.library.journal.count)

        video.reports(TimeControl.PLAYING)
        video.duration = 45.0
        video.position = 34.0
        video.reports(TimeControl.PAUSED)
        s.pull(who)
        assertEquals(1, api.writes)
        assertEquals(34_000L, api.progress?.position)
    }

    @Test fun openingAnUnplayedEpisodeStaysLocalAndKeepsTheLastRealEdit() = runTest {
        val catalog = FakeCatalog().apply { playable("124", 2) }
        val video = FakeVideo()
        val m = testModel(backgroundScope, catalog, video)
        val s = session(FakeService(), m)
        s.connect(credentials, false)
        m.player.play("124", 1)
        runCurrent()
        assertEquals(1, m.history.get("124")?.episode)
        assertEquals(0, m.library.journal.count)
        video.reports(TimeControl.PLAYING)
        video.position = 8.0
        video.reports(TimeControl.PAUSED)
        val edit = m.library.journal.pending.single()
        m.player.play("124", 2, paused = true)
        runCurrent()
        m.player.leaveApp()
        assertEquals(edit, m.library.journal.pending.single())
        assertEquals(1, m.history.get("124")?.episode)
        assertEquals(8.0, m.history.get("124")!!.position, 0.0)
    }

    @Test fun switchedAccountsDisabledUploadsAndRemovedRowsNeverLeak() = runTest {
        val api = FakeService()
        val m = testModel(backgroundScope)
        val s = session(api, m)
        s.connect(credentials, false)
        m.favorites.add(Fav("111", "账号一"))
        m.flush()
        api.accountId = "34"
        s.connect(credentials, false)
        s.pull(s.owner!!)
        m.favorites.add(Fav("222", "账号二"))
        m.library.configure(upload = false)
        m.favorites.add(Fav("333", "关闭期间"))
        m.library.configure(upload = true)
        m.library.removeFrom(ShelfTab.FAVORITES, setOf("123"), s)
        m.library.removeFrom(ShelfTab.HISTORY, setOf("123"), s)
        m.library.removeFrom(ShelfTab.LIKES, setOf("888"), s)
        s.pull(s.owner!!)
        assertFalse(m.favorites.has("123"))
        assertFalse(m.library.likes.has("888"))
        assertNull(m.history.get("123"))
        assertEquals(0, api.writes)
        assertEquals(0, m.library.journal.count)
    }

    @Test fun failedReadDefersUploadsButUncertainPostsAreNotRepeated() = runTest {
        val api = FakeService()
        val m = testModel(backgroundScope)
        val s = session(api, m)
        s.connect(credentials, false)
        m.favorites.add(Fav("551","新增"))
        api.error = true
        assertTrue(runCatching { s.pull(s.owner!!) }.isFailure)
        assertEquals(0, api.writes)
        assertEquals(1, m.library.journal.count)
        api.error = false
        api.failWrite = true
        s.pull(s.owner!!)
        assertTrue(s.syncStatus.contains("上传未确认"))
        api.failWrite = false
        api.offlineExtras = true
        s.pull(s.owner!!)
        assertTrue(m.favorites.has("123"))
        assertTrue(m.library.likes.has("888"))
        assertEquals(2, s.reservations.size)
        assertTrue(s.syncStatus.contains("点赞未刷新"))
        assertEquals(1, api.writes)
    }

    @Test fun manualSubmitConsumesOnlyTheSelectedPendingEdit() = runTest {
        val api = FakeService()
        val m = testModel(backgroundScope)
        val s = session(api, m)
        s.connect(credentials, false)
        m.favorites.add(Fav("201", "收藏一"))
        m.favorites.add(Fav("202", "收藏二"))
        s.pushFavorite(s.owner!!, m.favorites.list.first())
        assertEquals(listOf("201"), m.library.journal.pending.map { it.id })
        s.pull(s.owner!!)
        assertEquals(listOf("202", "201"), api.added)
    }

    @Test fun newerRemoteProgressIsKeptAndNoTotalDoesNotImplySeriesFinished() = runTest {
        val api = FakeService()
        val m = testModel(backgroundScope)
        val s = session(api, m)
        s.connect(credentials, false)
        m.history.record(Watch("123", episode=2, position=13.0, total=12))
        api.recent = listOf(remote.copy(episodeIndex=8))
        val previous = m.history.get("123")!!.copy(updated = Instant.ofEpochSecond(1659999900))
        m.history.replace(listOf(previous))
        m.library.journal.record(SyncJournal.Section.HISTORY, "123", previous.updated, true)
        s.pull(s.owner!!)
        assertEquals(9,m.history.get("123")!!.episode)
        assertEquals(0,m.library.journal.count)
        assertEquals(0,api.writes)
        val unknown = remote.copy(series=Series("123", "总集数未知"),episodeCount=0,position=remote.duration)
        assertFalse(fromCloud(listOf(unknown), emptyList()).watches.single().completed())
    }

    @Test fun unavailableEpisodePagesDoNotStarveLaterFavorites() = runTest {
        val api = FakeService()
        val m = testModel(backgroundScope)
        val s = session(api, m)
        s.connect(credentials, false)
        for (n in 1..12) m.history.record(Watch(n.toString(), episode=2, position=10.0))
        m.favorites.add(Fav("543","可同步"))
        s.pull(s.owner!!)
        assertEquals(0,api.writes)
        s.pull(s.owner!!)
        assertEquals(listOf("543"),api.added)
    }

    @Test fun webOnlyDoesNotPermitAccountOperations() = runTest {
        val api = FakeService().apply { rejected = true }
        val s = session(api)
        assertTrue(runCatching { s.connect(credentials, false) }.isFailure)
        assertTrue(s.needsProfile)
        assertNull(s.owner)
        assertEquals(0, api.writes)
    }

    @Test fun failedPullDoesNotPartiallyChangeLocalHistory() = runTest {
        val m = testModel(backgroundScope)
        val s = session(FakeService().apply { error = true },m)
        s.connect(credentials,false)
        assertTrue(runCatching { s.pull(s.owner!!) }.isFailure)
        assertTrue(m.history.list.isEmpty())
        assertTrue(m.favorites.list.isEmpty())
    }

    @Test fun writesOnlySelectedItemAndProtectsNewerCloudRecords() = runTest {
        val catalog = FakeCatalog().apply { episodes["123"] = listOf(Episode(id="456", seriesId="123", number=3, playable=true)) }
        val api = FakeService()
        val s = session(api,testModel(backgroundScope,catalog))
        s.connect(credentials,false)
        val who = s.owner!!
        s.pushFavorite(who, Fav("123","已有"))
        val w = Watch("123", episode=3, position=12.5, total=12)
        s.pushWatch(who,w.copy(updated=Instant.EPOCH))
        assertEquals(0,api.writes)
        s.pushWatch(who,w)
        assertEquals(12500L, api.progress!!.position)
        assertEquals("456",api.progress!!.episodeId)
        s.pushFavorite(who, Fav("124","新增"))
        assertEquals(2,api.writes)
    }

    @Test fun sendChecksOwnerLengthAndNeverReplaysAnUnconfirmedPost() = runTest {
        val api = FakeService()
        val s = session(api)
        s.connect(credentials,false)
        val who = s.owner!!
        s.connect(credentials,false)
        assertTrue(runCatching { s.send(who,"123","456","旧窗口") }.isFailure)
        for (text in listOf("  ", "字".repeat(201))) {
            assertTrue(runCatching { s.send(s.owner!!,"123","456",text) }.isFailure)
        }
        assertEquals(0,api.writes)
        api.error = true
        assertTrue(runCatching { s.send(s.owner!!,"123","456"," 模拟评论 ") }.isFailure)
        assertEquals(1,api.writes)
        assertEquals("模拟评论",api.message)
    }

    @Test fun successMustBeAcknowledgedByServer() {
        assertTrue(runCatching { EpisodeCommentProtocol.postedComment(JSONObject(), "123", "456") }.isFailure)
        assertTrue(runCatching { EpisodeCommentProtocol.postedComment(JSONObject().put("code",1003), "123", "456") }.isFailure)
        assertNull(EpisodeCommentProtocol.postedComment(JSONObject().put("code",0), "123", "456"))
    }

    @Test fun websiteQrUsesOnlyAnInMemoryTestTransport() {
        val mock = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            val data = when {
                path.endsWith("get_qrcode/") -> JSONObject().put("token","fixture").put("qrcode","AQID").put("expire_time",90)
                path.endsWith("check_qrconnect/") -> JSONObject().put("status","confirmed")
                path.endsWith("info/v2/") -> JSONObject().put("has_login",true)
                else -> throw AssertionError("Unexpected request")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .header("Set-Cookie","sessionid=unit-test-only; Path=/; Secure; HttpOnly")
                .body(JSONObject().put("message","success").put("data",data).toString().toResponseBody()).build()
        }.build()
        val client = WebLogin(mock)
        assertEquals(90, client.qr().expiresIn)
        assertTrue(client.poll())
        assertTrue(client.credentials().cookie.contains("unit-test-only"))
        client.cancel()
        assertTrue(runCatching { client.poll() }.isFailure)
    }
}
