// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AccountEntryTest {
    private fun route(width: Int = 360, tv: Boolean = false, signedIn: Boolean = false,
                      saved: Boolean = false, pending: Boolean = false, cooldown: Int = 0) =
        accountEntry(width, tv, signedIn, saved, pending, cooldown)

    @Test fun signedOutPhoneOpensOfficialFormFirst() {
        for (dp in listOf(320, 360, 411, 599)) assertEquals(AccountEntry.PHONE, route(dp))
    }

    @Test fun tabletsAndTvKeepTheirAccountPanel() {
        for (dp in listOf(0, 600, 720, 1024)) assertEquals(AccountEntry.PANEL, route(dp))
        assertEquals(AccountEntry.PANEL, route(tv = true))
    }

    @Test fun existingAccountsAndPendingVerificationNeverOpenAnotherLogin() {
        assertEquals(AccountEntry.PANEL, route(signedIn = true))
        assertEquals(AccountEntry.PANEL, route(saved = true))
        assertEquals(AccountEntry.PANEL, route(pending = true))
        assertEquals(AccountEntry.PANEL, route(cooldown = 1))
    }
}
