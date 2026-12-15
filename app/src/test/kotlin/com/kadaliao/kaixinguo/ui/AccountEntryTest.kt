// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AccountEntryTest {
    @Test fun freshLoginAlwaysGoesToOfficialPage() {
        assertEquals(AccountEntry.OFFICIAL, accountEntry(false, false, false))
    }

    @Test fun signedInAccountsKeepManagementAndSavedSessionsKeepRecovery() {
        assertEquals(AccountEntry.MANAGE, accountEntry(true, false, false))
        assertEquals(AccountEntry.MANAGE, accountEntry(true, true, false))
        assertEquals(AccountEntry.VERIFY, accountEntry(false, true, false))
        assertEquals(AccountEntry.VERIFY, accountEntry(false, false, true))
        assertEquals(AccountEntry.VERIFY, accountEntry(false, true, true))
    }

    @Test fun verifiedAccountAlwaysLeadsWithLoginStatus() {
        val name = "这是一个很长的昵称"
        val entry = accountEntry(true, true, false)
        assertEquals("已登录 · $name", accountCardSubtitle(" $name ", false, entry))
        assertEquals("已登录 · $name", accountCardSubtitle(name, true, entry))
        for (missing in listOf("", "  ", "红果用户")) {
            assertEquals("已登录", accountCardSubtitle(missing, false, entry))
        }
    }

    @Test fun savedOrRestoringIsNotAnAuthenticatedAccount() {
        assertEquals("正在恢复登录", accountCardSubtitle(null, true, AccountEntry.VERIFY))
        assertEquals("继续验证", accountCardSubtitle(null, false, AccountEntry.VERIFY))
        assertEquals("官方登录", accountCardSubtitle(null, false, AccountEntry.OFFICIAL))
    }
}
