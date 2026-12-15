// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import com.hongguo.account.protocol.PhoneLogin
import com.hongguo.account.protocol.WebLogin
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Local synthetic website. No network interceptor calls proceed(). No SMS or live accounts. */
class LoginTests {
    private val calls = mutableListOf<String>()
    private fun mock(verified: Boolean): WebLogin {
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            calls.add(path)
            val response = when {
                path.endsWith("send_code/") -> JSONObject().put("retry_time", 59)
                path.endsWith("sms_login/") -> JSONObject()
                path.endsWith("info/v2/") -> JSONObject().put("has_login", verified && calls.any { it.endsWith("sms_login/") })
                else -> throw AssertionError("Unexpected request")
            }
            val reply = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            if (calls.size == 1) {
                assertTrue(path.endsWith("info/v2/"))
                assertEquals("GET", chain.request().method)
                assertNull(chain.request().body)
                assertNull(chain.request().header("Cookie"))
                reply.header("Set-Cookie","passport_csrf_token=fixture; Path=/; Secure")
            }
            if (path.endsWith("send_code/") || path.endsWith("sms_login/")) {
                assertEquals("fixture", chain.request().header("x-tt-passport-csrf-token"))
                assertTrue(chain.request().header("Cookie").orEmpty().contains("passport_csrf_token=fixture"))
            }
            if (path.endsWith("sms_login/")) reply.header("Set-Cookie","sessionid=mock; Path=/; Secure; HttpOnly")
            reply.body(JSONObject().put("message","success").put("data",response).toString().toResponseBody()).build()
        }.build()
        return WebLogin(transport)
    }

    @Test fun acceptsPastedMainlandNumberWithOrWithoutCountrySeparator() {
        assertEquals(PhoneLogin.parse("138 0000 0000"), PhoneLogin.parse("+8613800000000"))
        assertEquals(PhoneLogin.parse("+86 13800000000"), PhoneLogin.parse("+86-138-0000-0000"))
        assertThrows(IllegalArgumentException::class.java) { PhoneLogin.parse("+8612800000000") }
        assertThrows(IllegalArgumentException::class.java) { PhoneLogin.parse("+86 12345") }
    }

    @Test fun cancelledSmsSessionDoesNotSend() {
        val login = mock(true)
        login.cancel()
        assertTrue(runCatching { login.send("+1 2025550123") }.isFailure)
        assertTrue(calls.isEmpty())
    }

    @Test fun noRequestBeforeValidNumberAndExplicitUserAction() {
        val session = mock(true)
        assertTrue(calls.isEmpty())
        assertTrue(runCatching { session.send("invalid") }.isFailure)
        assertTrue(calls.isEmpty())
    }

    @Test fun confirmedSmsAndCooldownOnMockWebsite() {
        val session = mock(true)
        val result = session.send("+1 2025550123")
        assertEquals(59,result.retrySeconds)
        assertFalse(result.maskedMobile.contains("2025550123"))
        assertTrue(runCatching { session.send("+1 2025550123") }.isFailure)
        val credentials = session.verify("123456")
        assertTrue(credentials.cookie.contains("sessionid=mock"))
        assertFalse(credentials.toString().contains("sessionid"))
        assertEquals(1,calls.count { it.endsWith("send_code/") })
        assertTrue(runCatching { session.verify("123456") }.isFailure)
        assertEquals(1,calls.count { it.endsWith("sms_login/") })
        assertEquals(listOf("/passport/account/info/v2/", "/passport/web/send_code/",
            "/passport/web/sms_login/", "/passport/account/info/v2/"), calls)
    }

    @Test fun accountInfoMustConfirmTheMockWebsiteSession() {
        val session = mock(false)
        session.send("+1 2025550123")
        assertTrue(runCatching { session.verify("123456") }.isFailure)
    }
}
