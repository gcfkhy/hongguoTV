// SPDX-License-Identifier: GPL-3.0-only
package com.hongguo.android

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class LoginScriptsTest {
    @Test fun packagedScriptsMatchTheirSources() {
        val web = File("src/main/web")
        assertEquals(File(web, "desktop-viewport.js").readText(), LoginScripts.desktopViewport)
        assertEquals(File(web, "phone-viewport.js").readText(), LoginScripts.phoneViewport)
        assertEquals(File(web, "open-dialog.js").readText(), LoginScripts.openDialog)
        assertEquals(File(web, "dialog-visible.js").readText(), LoginScripts.dialogVisible)
    }
}
