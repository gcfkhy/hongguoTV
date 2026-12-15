// Duanju Mobile, 2026-12-12. Only the website verification models are included.
// SPDX-License-Identifier: GPL-3.0-only
// Models adapted from tsukiyo-zero/hongguoTV 34c7930. AppPhoneLogin adapted from hongguoTV PhoneLogin.kt at f22bb3f
// (2026-11-03, TV 0.1.17–0.1.19), itself adapted from charlie901208/HGTV feat/phone-login.
package com.hongguo.account.protocol

import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

object PhoneLogin {
    /**
     * [canRetryCode]: the server definitely rejected this code, so the user may type a different one in the same session.
     * [needsWebsite]: the platform asks for a verification only the official page can show, such as a slider.
     */
    class Failure(message: String, val errorCode: Int? = null, val canRetryCode: Boolean = false,
                  val needsWebsite: Boolean = false, val beforeSms: Boolean = false) : Exception(message)
    data class Sent(val maskedMobile: String, val retrySeconds: Int)

    fun format(countryCode: String, number: String): String {
        val country = countryCode.trim().removePrefix("+")
        val digits = number.filterNot { it.isWhitespace() || it == '-' }
        require(country.matches(Regex("[0-9]{1,4}")) && digits.matches(Regex("[0-9]{5,15}"))) { "请输入有效手机号" }
        return "+$country $digits"
    }

    fun parse(raw: String): String {
        val value = raw.trim().replace(Regex("[()\\-]"), "")
        if (value.startsWith("+")) {
            if (value.startsWith("+86")) {
                val mainland = value.removePrefix("+86").filterNot(Char::isWhitespace)
                require(mainland.matches(Regex("1[3-9][0-9]{9}"))) { "请输入有效手机号" }
                return format("86", mainland)
            }
            val parts = value.split(Regex("\\s+"), limit = 2)
            require(parts.size == 2) { "国际手机号请使用 +区号 手机号 格式" }
            return format(parts[0], parts[1])
        }
        val number = value.filterNot(Char::isWhitespace)
        require(number.matches(Regex("1[3-9][0-9]{9}"))) { "请输入有效手机号" }
        return format("86", number)
    }

    fun mask(formatted: String): String {
        val parts = formatted.trim().split(Regex("\\s+"), limit = 2)
        val country = if (parts.size == 2 && parts[0].startsWith("+")) parts[0] else "+86"
        val digits = parts.last()
        val body = when {
            digits.length >= 7 -> digits.take(3) + "****" + digits.takeLast(4)
            digits.length >= 5 -> digits.take(2) + "****" + digits.takeLast(2)
            else -> return "你的手机"
        }
        return if (country == "+86") body else "$country $body"
    }
}
