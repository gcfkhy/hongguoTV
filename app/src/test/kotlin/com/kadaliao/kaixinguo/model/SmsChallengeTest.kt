// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import com.hongguo.account.protocol.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Synthetic responses only. No request leaves OkHttp and no message is sent. */
class SmsChallengeTest {
    private val paths = mutableListOf<String>()

    private fun mock(failure: String, error: Int, slider: Boolean = false): WebLogin {
        return WebLogin(OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            paths.add(path)
            val rejected = path.endsWith("/$failure/")
            val data = when {
                rejected -> JSONObject().put("error_code", error).apply {
                    if (slider) put("verify_center_decision_conf", "test-data-not-for-display")
                }
                path.endsWith("/info/v2/") -> JSONObject().put("has_login", false)
                path.endsWith("/send_code/") -> JSONObject().put("retry_time",60)
                else -> throw AssertionError("Unexpected request")
            }
            val json = JSONObject().put("message",if (rejected) "error" else "success").put("data",data)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(json.toString().toResponseBody()).build()
        }.build())
    }

    @Test fun challengeDuringSessionSetupStopsBeforeSmsOrQr() {
        val client = mock("info/v2", 1105, true)
        val failure = assertThrows(PhoneLogin.Failure::class.java) { client.send("+1 2025550123") }
        assertTrue(failure.beforeSms)
        assertTrue(failure.needsWebsite)
        assertEquals(listOf("/passport/account/info/v2/"), paths)
    }

    @Test fun signedOutSessionCanStartSmsButSigningOutIsNotASendConfirmation() {
        val client = mock("info/v2", 13)
        assertEquals(60, client.send("+1 2025550123").retrySeconds)
        assertEquals(listOf("/passport/account/info/v2/", "/passport/web/send_code/"), paths)
        val rejected = mock("send_code", 13)
        assertThrows(PhoneLogin.Failure::class.java) { rejected.send("+1 2025550123") }
        assertThrows(IllegalStateException::class.java) { rejected.verify("123456") }
    }

    @Test fun signedOutResponseWithExplicitChallengeStillStopsBeforeSending() {
        val client = mock("info/v2", 13, true)
        val failure = assertThrows(PhoneLogin.Failure::class.java) { client.send("+1 2025550123") }
        assertTrue(failure.beforeSms && failure.needsWebsite)
        assertEquals(listOf("/passport/account/info/v2/"), paths)
    }

    @Test fun sliderOnSendDoesNotMarkCodeSentOrRepeatRequest() {
        val client = mock("send_code", 1105, true)
        val failure = assertThrows(PhoneLogin.Failure::class.java) { client.send("+1 2025550123") }
        assertTrue(failure.needsWebsite)
        assertFalse(failure.message!!.contains("test-data-not-for-display"))
        assertFalse(failure.canRetryCode)
        assertFalse(failure.beforeSms)
        assertThrows(IllegalStateException::class.java) { client.verify("123456") }
        assertEquals(1, paths.count { it.endsWith("/send_code/") })
        assertFalse(paths.any { it.endsWith("/sms_login/") })
    }

    @Test fun bare1105AlsoRequiresOfficialVerification() {
        val failure = assertThrows(PhoneLogin.Failure::class.java) { mock("send_code", 1105).send("+1 2025550123") }
        assertTrue(failure.needsWebsite)
    }

    @Test fun explicitChallengeDoesNotDependOnErrorNumber() {
        val failure = assertThrows(PhoneLogin.Failure::class.java) { mock("send_code", 1001, true).send("+1 2025550123") }
        assertTrue(failure.needsWebsite)
    }

    @Test fun websiteVerificationAlsoHandlesSliderAfterCodeEntry() {
        val client = mock("sms_login", 1105)
        client.send("+1 2025550123")
        val error = assertThrows(PhoneLogin.Failure::class.java) { client.verify("123456") }
        assertTrue(error.needsWebsite)
        assertEquals(1, paths.count { it.endsWith("/sms_login/") })
    }

    @Test fun wrongCodeAllowsCorrectionButExpiredCodeRequiresResend() {
        for (err in listOf(1102, 1104, 1106)) {
            val client = mock("sms_login",err)
            client.send("+1 2025550123")
            val failure = assertThrows(PhoneLogin.Failure::class.java) { client.verify("123456") }
            assertEquals(err == 1102, failure.canRetryCode)
        }
    }

    @Test fun directConfirmationRequiresCodeSentAndValidDigits() {
        val client = mock("sms_login", 1102)
        assertThrows(IllegalStateException::class.java) { client.verify("123456") }
        client.send("+1 2025550123")
        for (code in listOf("", "123", "123456789", "12**56")) {
            assertThrows(IllegalArgumentException::class.java) { client.verify(code) }
        }
        assertFalse(paths.any { it.endsWith("/sms_login/") })
        for (code in listOf("1234", "123456", "12345678")) {
            val rejected = assertThrows(PhoneLogin.Failure::class.java) { client.verify(code) }
            assertTrue(rejected.canRetryCode)
        }
        assertEquals(3, paths.count { it.endsWith("/sms_login/") })
    }
}
