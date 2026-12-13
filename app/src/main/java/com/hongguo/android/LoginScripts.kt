// SPDX-License-Identifier: GPL-3.0-only
package com.hongguo.android

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Only bundled presentation scripts. No network or account data is accepted. */
internal object LoginScripts {
    private val key = SecretKeySpec(Base64.getDecoder().decode(LoginScriptData.KEY), "AES")

    private fun unpack(encoded: String): String {
        val bytes = Base64.getDecoder().decode(encoded)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        return cipher.doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8)
    }

    val desktopViewport = unpack(LoginScriptData.VIEWPORT)
    val phoneViewport = unpack(LoginScriptData.PHONE)
    val openDialog = unpack(LoginScriptData.OPEN)
    val dialogVisible = unpack(LoginScriptData.VISIBLE)
}
