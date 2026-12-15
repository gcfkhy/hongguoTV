package com.kadaliao.kaixinguo.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommentDraftTest {
    private val last = CommentTarget("season1", "episode116", 116, "第一季")
    private val next = CommentTarget("season2", "episode1", 1, "第二季")

    @Test fun autoplayCannotMoveADraftToAnotherSeason() {
        val draft = CommentDraft()
        assertNull(draft.target)
        draft.edit(last, "这集")
        draft.edit(next, "这集结尾")
        assertEquals(last, draft.target)
        assertEquals("这集结尾", draft.text)
    }

    @Test fun clearingOrSubmittingADraftReleasesItsEpisode() {
        val draft = CommentDraft()
        draft.edit(last, "第一季")
        draft.edit(last, "")
        assertNull(draft.target)
        assertEquals("", draft.text)
        draft.edit(next, "第二季")
        assertEquals(next, draft.target)
    }

    @Test fun rejectedPasteDoesNotPinTheEpisodeOrReplaceExistingText() {
        val draft = CommentDraft()
        draft.edit(last, "a".repeat(1001))
        assertNull(draft.target)
        draft.edit(next, "保留")
        draft.edit(next, "a".repeat(1001))
        assertEquals("保留", draft.text)
        assertEquals(next, draft.target)
    }
}
