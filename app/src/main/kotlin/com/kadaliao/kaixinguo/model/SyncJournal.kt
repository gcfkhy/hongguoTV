// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.time.Instant

/** Main-thread, account-scoped edits. Never construct an upload queue by comparing two libraries. */
internal class SyncJournal(dir: File) {
    enum class Section { FAVORITE, HISTORY, LIKE, RESERVATION }
    data class Change(val section: Section, val id: String, val at: Instant, val hidden: Boolean = false) {
        val key get() = section.name + "/" + id
    }
    private val file = JSONFile(File(dir, "sync-state.json"), { s: String -> s }, { it })
    private var bound = ""
    private val entries = linkedMapOf<String, Change>()
    var count by mutableIntStateOf(0)
        private set
    val pending get() = entries.values.filterNot { it.hidden }

    fun open(account: String) {
        val key = MessageDigest.getInstance("SHA-256").digest(account.toByteArray()).joinToString("") { "%02x".format(it) }
        if (bound == key) return
        bound = key
        entries.clear()
        val saved = runCatching { JSONObject(file.load() ?: "{}") }.getOrNull()
        if (saved?.optString("account") == bound) {
            val rows = saved.optJSONArray("edits")
            if (rows != null) for (i in 0 until rows.length()) {
                val o = rows.optJSONObject(i) ?: continue
                val section = Section.entries.find { it.name == o.optString("section") } ?: continue
                val edit = Change(section, o.optString("id"), parseRFC3339(o.optString("time")) ?: continue,
                    o.optBoolean("hidden"))
                entries[edit.key] = edit
            }
        }
        count = pending.size
    }

    fun close() {
        bound = ""
        entries.clear()
        save()
    }

    fun record(section: Section, id: String, at: Instant, upload: Boolean) {
        if (bound.isEmpty()) return
        val change = Change(section, id, at)
        if (upload) entries[change.key] = change
        else if (entries.remove(change.key) == null) return
        save()
    }

    fun removed(section: Section, ids: Set<String>) {
        if (bound.isEmpty()) return
        for (id in ids) {
            val edit = Change(section, id, Instant.now(), hidden = true)
            entries[edit.key] = edit
        }
        save()
    }
    fun visible(section: Section, id: String, at: Instant = Instant.EPOCH): Boolean {
        val edit = entries[section.name + "/" + id] ?: return true
        return !edit.hidden || at.isAfter(edit.at)
    }

    fun discard(change: Change) {
        if (entries[change.key] != change) return
        entries.remove(change.key)
        save()
    }

    fun current(section: Section, id: String) = entries[section.name + "/" + id]?.takeUnless { it.hidden }

    /** Unavailable episode data must not block unrelated edits behind the per-cycle limit. */
    fun defer(change: Change) {
        if (entries[change.key] != change) return
        entries.remove(change.key)
        entries[change.key] = change
    }

    fun clearPending() {
        if (entries.values.removeAll { !it.hidden }) save()
    }

    private fun save() {
        count = pending.size
        val rows = org.json.JSONArray()
        entries.values.forEach {
            rows.put(JSONObject().put("section", it.section.name).put("id", it.id)
                .put("time", formatRFC3339(it.at)).put("hidden", it.hidden))
        }
        file.save(JSONObject().put("account", bound).put("edits", rows).toString())
    }
    fun flush() = file.flush()
}
