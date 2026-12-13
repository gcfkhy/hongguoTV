// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import com.hongguo.account.protocol.PhoneLogin
import com.kadaliao.kaixinguo.ui.SmsStep
import com.kadaliao.kaixinguo.ui.loginFailureStep
import com.kadaliao.kaixinguo.ui.smsButtonText
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException

/** Intercept all requests in memory. No telephone number or SMS goes to the network. */
class SmsDeliveryTest {
    private val number = "+1 2025550123"
    private var now = 5000L
    private var attempts = 0

    private fun TestScope.account(reply: () -> String): HongguoAccount {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            val json = when {
                path.endsWith("info/v2/") -> """{"message":"success","data":{"has_login":false}}"""
                path.endsWith("send_code/") -> { attempts++; reply() }
                else -> throw AssertionError("Unexpected endpoint $path")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(json.toResponseBody()).build()
        }.build()
        return HongguoAccount(testModel(backgroundScope), File(tempDir(), "test"), http = client,
            io = StandardTestDispatcher(testScheduler), elapsedMillis = { now })
    }

    @Test fun sendingHasNoTimerAndSecondTapIsNotQueued() = runTest {
        val account = account { """{"message":"success","data":{}}""" }
        assertEquals("获取验证码", smsButtonText(SmsStep.REQUEST, account.smsSecondsLeft()))
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            account.requestSms(account.loginClient(), number)
        }
        now += 9000
        assertEquals(0, account.smsSecondsLeft())
        assertEquals("发送中…", smsButtonText(SmsStep.SENDING, 0))
        assertTrue(runCatching { account.requestSms(account.loginClient(), number) }.exceptionOrNull() is AppError)
        assertEquals(60, first.await().retrySeconds)
        assertEquals("60s", smsButtonText(SmsStep.CODE, account.smsSecondsLeft()))
        assertEquals(1, attempts)
        now += 1000
        assertEquals(59, account.smsSecondsLeft())
        now += 58999
        assertEquals(1, account.smsSecondsLeft())
        assertTrue(runCatching { account.requestSms(account.loginClient(), number) }.isFailure)
        assertEquals(1, attempts)
        now++
        assertEquals("重新获取", smsButtonText(SmsStep.CODE, account.smsSecondsLeft()))
        assertEquals(1, attempts)
        account.requestSms(account.loginClient(), number)
        assertEquals(2, attempts)
    }

    @Test fun confirmedSendUsesReturnedWaitTime() = runTest {
        val account = account { """{"message":"success","data":{"retry_time":42,"error_code":0}}""" }
        val sent = account.requestSms(account.loginClient(), number)
        assertEquals(42, account.smsSecondsLeft())
        assertFalse(sent.maskedMobile.contains("2025550123"))
    }

    @Test fun challengeDoesNotStartTimerEvenWithSuccessEnvelope() = runTest {
        for (body in listOf(
            """{"message":"error","data":{"error_code":1105}}""",
            """{"message":"success","data":{"error_code":1105,"retry_time":60}}""",
            """{"message":"success","error_code":"1105","data":{"error_code":0}}""",
            """{"message":"success","code":1105,"data":{"error_code":0}}""",
            """{"message":"success","verify_center_decision_conf":"fixture","data":{}}""",
            """{"message":"success","data":{"verify_center_decision_conf":"fixture"}}"""
        )) {
            val account = account { body }
            val error = runCatching { account.requestSms(account.loginClient(), number) }.exceptionOrNull()
            assertEquals(SmsStep.WEBSITE, loginFailureStep(error as PhoneLogin.Failure, SmsStep.SENDING))
            assertEquals(0, account.smsSecondsLeft())
        }
        assertEquals(6, attempts)
    }

    @Test fun serverBusyOrFailedSendCannotEnableVerification() = runTest {
        for (err in listOf(1102, 1106, 1107)) {
            val account = account { """{"message":"error","data":{"error_code":$err}}""" }
            val error = runCatching { account.requestSms(account.loginClient(), number) }.exceptionOrNull()
            assertEquals(SmsStep.REQUEST, loginFailureStep(error as PhoneLogin.Failure, SmsStep.SENDING))
            assertEquals(0L, account.smsAvailableAt)
        }
    }

    @Test fun networkErrorDoesNotInventDeliveryOrResend() = runTest {
        val account = account { throw IOException("simulated disconnect") }
        val result = runCatching { account.requestSms(account.loginClient(), number) }
        assertTrue(result.isFailure)
        assertEquals(0, account.smsSecondsLeft())
        assertEquals(1, attempts)
    }
}
