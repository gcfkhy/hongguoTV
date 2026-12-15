// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File

internal data class HiddenShow(val id: String, val title: String, val reason: String = "")

/** A device preference, separate from account sync, backups and the original paged feeds. */
internal class HiddenShows(dir: File) {
    private val store = JSONStore<HiddenShow>(
        File(dir, "hidden-shows.json"),
        encode = { JSONObject().put("id", it.id).put("title", it.title).put("reason", it.reason) },
        decode = { json ->
            json.optString("id").takeIf { it.isNotBlank() }?.let {
                HiddenShow(it, json.optString("title"), json.optString("reason"))
            }
        },
    )
    var list by mutableStateOf(store.load().distinctBy { it.id })
        private set
    private val ids by derivedStateOf { list.mapTo(HashSet()) { it.id } }

    fun has(id: String): Boolean = id in ids

    fun visible(cards: List<Card>): List<Card> =
        if (list.isEmpty()) cards else cards.filterNot { has(it.id) }

    fun hide(shows: List<HiddenShow>) {
        val additions = shows.distinctBy { it.id }.filter { it.id.isNotBlank() && !has(it.id) }
        if (additions.isEmpty()) return
        list = additions + list
        store.save(list)
    }

    fun restore(id: String) {
        if (!has(id)) return
        list = list.filterNot { it.id == id }
        store.save(list)
    }

    fun flush() = store.flush()
}
