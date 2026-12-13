// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import com.hongguo.account.protocol.*
import com.kadaliao.kaixinguo.ui.SmsStep
import com.kadaliao.kaixinguo.ui.canSubmitSms
import com.kadaliao.kaixinguo.ui.loginFailureStep
import com.kadaliao.kaixinguo.ui.verificationMessage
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
        assertEquals(SmsStep.WEBSITE, loginFailureStep(failure, SmsStep.SENDING))
        assertTrue(verificationMessage(failure, SmsStep.SENDING).contains("尚未请求短信"))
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
        assertEquals(SmsStep.WEBSITE, loginFailureStep(failure, SmsStep.SENDING))
        assertFalse(failure.message!!.contains("test-data-not-for-display"))
        assertFalse(failure.canRetryCode)
        assertFalse(failure.beforeSms)
        assertTrue(verificationMessage(failure, SmsStep.SENDING).contains("尚未确认短信已发送"))
        assertThrows(IllegalStateException::class.java) { client.verify("123456") }
        assertEquals(1, paths.count { it.endsWith("/send_code/") })
        assertFalse(paths.any { it.endsWith("/sms_login/") })
    }

    @Test fun bare1105AlsoOpensOfficialFlow() {
        val failure = assertThrows(PhoneLogin.Failure::class.java) { mock("send_code", 1105).send("+1 2025550123") }
        assertEquals(SmsStep.WEBSITE, loginFailureStep(failure, SmsStep.SENDING))
    }

    @Test fun explicitChallengeDoesNotDependOnErrorNumber() {
        val failure = assertThrows(PhoneLogin.Failure::class.java) { mock("send_code", 1001, true).send("+1 2025550123") }
        assertEquals(SmsStep.WEBSITE, loginFailureStep(failure, SmsStep.SENDING))
    }

    @Test fun websiteVerificationAlsoHandlesSliderAfterCodeEntry() {
        val client = mock("sms_login", 1105)
        client.send("+1 2025550123")
        val error = assertThrows(PhoneLogin.Failure::class.java) { client.verify("123456") }
        assertEquals(SmsStep.WEBSITE, loginFailureStep(error, SmsStep.CODE))
        assertEquals(1, paths.count { it.endsWith("/sms_login/") })
        assertEquals(SmsStep.WEBSITE, loginFailureStep(AccountProtocolException("fixture", 1105), SmsStep.CODE))
    }

    @Test fun wrongCodeAllowsCorrectionButExpiredCodeRequiresResend() {
        for ((err, state) in listOf(1102 to SmsStep.CODE, 1104 to SmsStep.REQUEST, 1106 to SmsStep.REQUEST)) {
            val client = mock("sms_login",err)
            client.send("+1 2025550123")
            val failure = assertThrows(PhoneLogin.Failure::class.java) { client.verify("123456") }
            assertEquals(state, loginFailureStep(failure, SmsStep.CODE))
        }
    }

    @Test fun directConfirmationRequiresCodeSentAndValidDigits() {
        assertFalse(canSubmitSms(SmsStep.REQUEST,"123456"))
        assertFalse(canSubmitSms(SmsStep.SENDING,"123456"))
        assertFalse(canSubmitSms(SmsStep.WEBSITE,"123456"))
        listOf("","123","123456789","12**56").forEach { assertFalse(canSubmitSms(SmsStep.CODE,it)) }
        listOf("1234","123456","12345678").forEach { assertTrue(canSubmitSms(SmsStep.CODE,it)) }
    }
}
