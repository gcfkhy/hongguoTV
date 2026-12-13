// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import com.hongguo.account.protocol.*
import com.hongguo.android.comments.*
import dev.openhongguo.Episode
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
        var error = false
        var rejected = false
        var message = ""
        var progress: CloudProgress? = null
        override fun verify(credentials: AccountCredentials): Identity {
            if (rejected) throw AccountProtocolException("未通过验证")
            return Identity(credentials, CloudProfile("12", "模拟用户"))
        }
        override fun history(owner: Identity) = listOf(remote)
        override fun favorites(owner: Identity): List<CloudFavorite> {
            if (error) throw IOException("offline")
            return listOf(CloudFavorite(series, 1660000000L))
        }
        override fun favorite(owner: Identity, id: String) { writes++ }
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
        HongguoAccount(m, File(tempDir(), "login"), api = api, io = StandardTestDispatcher(testScheduler))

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

    @Test fun cloudMergeIsManualAndPreservesNewerLocalState() = runTest {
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
