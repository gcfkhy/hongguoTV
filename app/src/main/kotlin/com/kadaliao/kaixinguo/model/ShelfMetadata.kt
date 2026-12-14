// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.model

import dev.openhongguo.ContentType
import dev.openhongguo.Series
import java.time.Instant

internal val showKinds = listOf("真人剧", "漫剧", "AI剧", "其他")

internal fun showKind(s: Series): String {
    val labels = (listOf(s.category) + s.subtitles + s.rows.map { it.text }).joinToString(" ").uppercase()
    return when {
        Regex("""AI\s*(生成|短剧|真人|剧|漫|动画|制作)""").containsMatchIn(labels) -> "AI剧"
        s.contentType == ContentType.MOTION_COMIC || listOf("漫剧", "动态漫", "动漫").any { it in labels } -> "漫剧"
        "真人" in labels || s.contentType in listOf(ContentType.SHORT_PLAY, ContentType.SHORT_SERIES,
            ContentType.TELE_PLAY, ContentType.SCENE_PLAY) -> "真人剧"
        else -> "其他"
    }
}

internal fun missingTitle(id: String, title: String) =
    title.isBlank() || title.trim().removePrefix("剧集").trim() == id

internal val Fav.incomplete get() = missingTitle(seriesID, title) || cover.isBlank()

/** Share information about the show, keeping folders and reservations local to their own shelf. */
internal fun Fav.withFallback(other: Fav): Fav = copy(
    title = if (missingTitle(seriesID, title) && !missingTitle(seriesID, other.title)) other.title else title,
    cover = cover.ifBlank { other.cover },
    episodes = maxOf(episodes, other.episodes),
    kind = kind.ifBlank { other.kind },
    season = season.takeIf { it > 0 } ?: other.season,
    updating = if (kind.isBlank()) other.updating else updating,
)

internal fun Watch.asFav() = Fav(seriesID, title, cover, total, updated)
internal fun Watch.completed(count: Int = total, updating: Boolean = false): Boolean {
    val last = maxOf(total, count)
    return !updating && last > 0 && (last in watched ||
        episode >= last && watchedEnough(position, duration, finished))
}

internal fun mergedWatches(local: List<Watch>, incoming: List<Watch>) =
    (local + incoming).groupBy { it.seriesID }.values.map { rows ->
        val latest = rows.maxBy { it.updated }
        latest.copy(
            title = rows.firstOrNull { !missingTitle(it.seriesID, it.title) }?.title.orEmpty()
                .takeIf { missingTitle(latest.seriesID, latest.title) && it.isNotBlank() } ?: latest.title,
            cover = latest.cover.ifBlank { rows.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty() },
            total = rows.maxOf { it.total },
            watched = rows.flatMap { it.watched }.distinct().sorted()
        )
    }.sortedByDescending { it.updated }

internal fun mergedFavorites(local: List<Fav>, incoming: List<Fav>): List<Fav> {
    val result = local.associateByTo(linkedMapOf()) { it.seriesID }
    for (row in incoming) {
        val old = result[row.seriesID]
        result[row.seriesID] = if (old == null) row else {
            val item = if (row.added > old.added) row.withFallback(old) else old.withFallback(row)
            item.copy(folder = old.folder.ifBlank { row.folder }, reserved = old.reserved || row.reserved)
        }
    }
    return result.values.sortedByDescending { it.added }
}

/** Patch current rows by ID, never re-insert a record removed while fetching metadata. */
internal fun Library.patchDetails(info: Map<String, Fav>, refresh: Boolean) {
    if (info.isEmpty()) return
    fun patch(f: Fav): Fav {
        val extra = info[f.seriesID] ?: return f
        val result = f.withFallback(extra)
        return if (!refresh) result else result.copy(
            title = extra.title.takeUnless { missingTitle(f.seriesID, it) } ?: result.title,
            cover = extra.cover.ifBlank { result.cover },
            kind = extra.kind.takeUnless { it.isEmpty() || it == "其他" && result.kind.isNotEmpty() } ?: result.kind,
            updating = extra.updating,
        )
    }
    for (shelf in listOf(favorites, likes)) shelf.replace(shelf.list.map(::patch))
    history.replace(history.list.map { w ->
        val extra = info[w.seriesID] ?: return@map w
        w.copy(
            title = if (missingTitle(w.seriesID, w.title) && !missingTitle(extra.seriesID, extra.title)) extra.title else w.title,
            cover = if (refresh && extra.cover.isNotBlank()) extra.cover else w.cover.ifBlank { extra.cover },
            total = maxOf(w.total, extra.episodes)
        )
    })
}

internal fun Library.reuseDetails() {
    val rows = history.list.map { it.asFav() } + favorites.list + likes.list + following.list
    patchDetails(rows.groupBy { it.seriesID }.mapValues { (_, group) -> group.reduce { a, b -> a.withFallback(b) } }, false)
}

internal fun favoriteFromSeries(s: Series): Fav = Fav.of(Card.of(s)).copy(added = Instant.EPOCH)
