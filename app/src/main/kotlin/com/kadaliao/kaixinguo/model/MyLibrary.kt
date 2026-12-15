// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import com.hongguo.account.protocol.CloudReservation
import com.hongguo.account.protocol.EpisodeSummary
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class ShelfTab(val title: String) {
    FAVORITES("收藏"), HISTORY("历史"), LIKES("点赞"), FOLLOWING("追更"), RESERVATIONS("预约")
}

internal data class ShelfEntry(
    val item: Fav, val caption: String, val badge: String, val complete: Boolean = false,
    val updated: Boolean = false, val online: Boolean = true,
) {
    val card get() = Card(item.seriesID,
        if (missingTitle(item.seriesID, item.title)) "剧名待补全" else item.title, item.cover,
        caption, episodes = item.episodes, kind = item.kind, season = item.season, updating = item.updating)
}

internal data class ShelfFilter(
    val query: String = "", val kind: String = "", val completion: Int = 0,
    val onlyUpdates: Boolean = false, val online: Boolean = true, val folder: String? = null,
) {
    fun matches(tab: ShelfTab, row: ShelfEntry): Boolean {
        if (!row.item.title.contains(query.trim(), ignoreCase = true)) return false
        return when (tab) {
            ShelfTab.FAVORITES -> (folder == null || row.item.folder == folder) &&
                (kind.isBlank() || row.item.kind == kind) && byCompletion(row)
            ShelfTab.HISTORY -> byCompletion(row)
            ShelfTab.LIKES -> kind.isBlank() || row.item.kind == kind
            ShelfTab.FOLLOWING -> !onlyUpdates || row.updated
            ShelfTab.RESERVATIONS -> row.online == online
        }
    }
    private fun byCompletion(row: ShelfEntry) = completion == 0 || row.complete == (completion == 2)
}

private val date = DateTimeFormatter.ofPattern("M月d日").withZone(ZoneId.systemDefault())
private fun Instant.day(): String = if (this <= Instant.EPOCH) "" else date.format(this)
private fun Watch.badge(complete: Boolean): String {
    if (complete) return "已看完"
    val n = episode.toString() + "集" + if (total > 0) "/共" + total + "集" else ""
    if (finished) return "看完第" + n
    val sec = position.toLong().coerceAtLeast(0)
    val at = if (sec == 0L) "" else String.format(Locale.ROOT, "%02d:%02d ", sec / 60, sec % 60)
    return "看到 " + at + n
}

internal fun Library.entries(tab: ShelfTab, reservations: List<CloudReservation> = emptyList()): List<ShelfEntry> {
    val watched = history.list.associateBy { it.seriesID }
    return when (tab) {
        ShelfTab.HISTORY -> {
            val saved = (likes.list + favorites.list).associateBy { it.seriesID }
            history.list.map { w ->
                val detail = saved[w.seriesID]
                val finished = w.completed(detail?.episodes ?: w.total, detail?.updating == true)
                val item = detail?.let { w.asFav().withFallback(it) } ?: w.asFav()
                ShelfEntry(item, w.updated.day().let { if (it.isBlank()) "" else it + "观看" }, w.badge(finished), finished)
            }
        }
        ShelfTab.FAVORITES, ShelfTab.LIKES -> {
            val liked = tab == ShelfTab.LIKES
            (if (liked) likes else favorites).list.map { f ->
                val w = watched[f.seriesID]
                val finished = w?.completed(f.episodes, f.updating) == true
                val total = if (f.episodes > 0) (if (f.updating) "更新至" else "共") + f.episodes + "集" else ""
                val badge = when {
                    !liked && w != null -> w.badge(finished)
                    liked -> if (total.isBlank()) "已点赞" else "已点赞 · " + total
                    else -> total
                }
                val caption = listOf(f.kind.takeUnless { it == "其他" }.orEmpty(),
                    if (liked) "" else f.folder, f.added.day().let { if (it.isBlank()) "" else it + if (liked) "点赞" else "收藏" })
                    .filter { it.isNotBlank() }.joinToString(" · ")
                ShelfEntry(f, caption, badge, finished)
            }
        }
        ShelfTab.FOLLOWING -> following.list.filterNot { it.reserved }.map { f ->
            val n = updates[f.seriesID] ?: f.episodes
            val w = watched[f.seriesID]
            val fresh = f.seriesID in updates
            val caption = when {
                fresh -> "有新集 · 更新至 " + n + " 集"
                w != null && w.episode >= n && watchedEnough(w.position, w.duration, w.finished) -> "已追平"
                else -> "已追更"
            }
            val at = if (w == null) "" else "第" + w.episode + "集 / "
            ShelfEntry(f, caption, at + "更新至" + n + "集", updated = fresh)
        }.sortedByDescending { it.updated }
        ShelfTab.RESERVATIONS -> {
            val cloud = reservations.map {
                val s = it.series
                val count = EpisodeSummary.total(s.badge)
                val day = if (it.publishAt > 0) Instant.ofEpochMilli(it.publishAt).day() else ""
                val label = if (it.online) "已上线" else "待上线"
                val note = it.publishText.ifBlank { if (day.isBlank()) label else day + if (it.online) "上线" else "预计上线" }
                ShelfEntry(Fav(s.id, s.title, s.cover, count, Instant.EPOCH, reserved = true),
                    note, if (count > 0 && it.online) "共" + count + "集" else label, online = it.online)
            }
            val local = following.list.filter { it.reserved }.map {
                val online = it.episodes > 0
                ShelfEntry(it, "本机预约", if (online) "已上线 · " + it.episodes + "集" else "待上线", online = online)
            }
            (cloud + local).distinctBy { it.item.seriesID }.sortedByDescending { it.online }
        }
    }
}

internal fun Library.removeFrom(tab: ShelfTab, ids: Set<String>, account: HongguoAccount) {
    when (tab) {
        ShelfTab.FAVORITES -> {
            journal.removed(SyncJournal.Section.FAVORITE, ids)
            favorites.replace(favorites.list.filterNot { it.seriesID in ids })
        }
        ShelfTab.HISTORY -> {
            journal.removed(SyncJournal.Section.HISTORY, ids)
            history.replace(history.list.filterNot { it.seriesID in ids })
        }
        ShelfTab.LIKES -> {
            journal.removed(SyncJournal.Section.LIKE, ids)
            likes.replace(likes.list.filterNot { it.seriesID in ids })
        }
        ShelfTab.FOLLOWING -> following.list.filter { !it.reserved && it.seriesID in ids }.forEach { toggleFollow(it) }
        ShelfTab.RESERVATIONS -> {
            account.hideReservations(ids)
            following.replace(following.list.filterNot { it.reserved && it.seriesID in ids })
        }
    }
}
