package com.kadaliao.kaixinguo.ui

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kadaliao.kaixinguo.R
import com.kadaliao.kaixinguo.model.AppModel
import com.kadaliao.kaixinguo.model.Card
import com.kadaliao.kaixinguo.model.Fav
import com.kadaliao.kaixinguo.model.Feed
import com.kadaliao.kaixinguo.model.FeedPage
import com.kadaliao.kaixinguo.model.Watch
import com.kadaliao.kaixinguo.model.attempt
import dev.openhongguo.FilterRow
import dev.openhongguo.Series
import dev.openhongguo.ShortFilterQuery

@Composable
fun MobileTitle(title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (title == "短剧播放器") {
            // Show the same 72 dp crop of both 108 dp adaptive icon layers as the launcher.
            Box(Modifier.size(31.dp).clip(RoundedCornerShape(25))) {
                val layer = Modifier.requiredSize(46.5.dp)
                Image(painterResource(R.drawable.ic_launcher_background), null, layer)
                Image(painterResource(R.drawable.ic_launcher_foreground), null, layer)
            }
        }
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun QuickSearch(router: Router) {
    IconButton(onClick = { router.select(Tab.SEARCH); router.reselect(Tab.SEARCH) }) {
        Icon(painterResource(R.drawable.nav_search), "搜索短剧")
    }
}

@Composable
fun Discovery(model: AppModel, grid: LazyGridState, refresh: suspend () -> Unit) {
    val router = LocalRouter.current
    val lib = model.library
    var filter by rememberSaveable { mutableStateOf(false) }
    var rows by remember { mutableStateOf<List<FilterRow>?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var options by rememberSaveable { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    LaunchedEffect(Unit) { lib.check(model.catalog) }
    LaunchedEffect(filter, retry) {
        if (filter && rows.isNullOrEmpty()) {
            rows = null
            rows = attempt { model.catalog.filterPanel() }.getOrDefault(emptyList()).filter { it.options.isNotEmpty() }
        }
    }
    val filtered = remember(options) {
        val params = options
        Feed(model.scope) { cursor ->
            val r = model.catalog.filtered(ShortFilterQuery(params, cursor))
            FeedPage(r.items.map(Card::of), r.cursor, r.hasMore && r.cursor != cursor)
        }
    }
    val source = if (filter) filtered else model.home
    val hidden = lib.hiddenShows
    val visible = remember(source.cards, hidden.list) { hidden.visible(source.cards) }
    val header: @Composable () -> Unit = {
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("为你推荐", !filter) { filter = false }
                Chip("分类找剧", filter) { filter = true }
                Spacer(Modifier.weight(1f))
                if (visible.isNotEmpty()) {
                    TextButton(onClick = { model.player.browseShows(source) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(20.dp))
                        Text("刷剧")
                    }
                }
                if (filter && options.isNotEmpty()) {
                    TextButton(onClick = { options = emptyMap() }) { Text("重置") }
                } else if (lib.updates.isNotEmpty() && isWide()) {
                    TextButton(onClick = { router.select(Tab.MINE); router.reselect(Tab.MINE) }) {
                        Text(lib.updates.size.toString() + " 部有更新")
                    }
                }
            }
            if (filter) {
                val panel = rows
                when {
                    panel == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
                    panel.isEmpty() -> TextButton(onClick = { retry++ }, Modifier.padding(horizontal = 12.dp)) {
                        Text("未加载筛选条件，点此重试")
                    }
                    else -> Column(Modifier.padding(top = 8.dp)) {
                        panel.forEach { row ->
                            val choices = row.options.filter { it.value.isNotBlank() && it.name != "全部" && it.name != "不限" }
                            if (choices.isNotEmpty()) {
                                val selected = options[row.key]?.firstOrNull()
                                ChipRow(choices.indexOfFirst { it.value == selected } + 1) {
                                    item {
                                        Chip(row.name.ifBlank { "全部" }, selected == null) { options = options - row.key }
                                    }
                                    items(choices) { value ->
                                        Chip(value.name, value.value == selected) { options = options + (row.key to listOf(value.value)) }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                val watch = model.history.list.firstOrNull { !hidden.has(it.seriesID) && (!it.finished || it.episode < it.total) }
                if (watch != null) ContinueBar(watch)
            }
        }
    }
    if (filter) FeedKey(filtered) {
        FeedGrid(filtered, "没有符合条件的短剧", refresh = { filtered.refresh(merging = false) }, visibleCards = visible, header = header)
    } else {
        FeedGrid(model.home, "暂时没有推荐", refresh = refresh, state = grid, visibleCards = visible, header = header)
    }
}

@Composable
private fun ContinueBar(w: Watch) {
    val model = LocalModel.current
    val c = MaterialTheme.colorScheme
    Row(Modifier.padding(horizontal = 16.dp).padding(top = 14.dp).fillMaxWidth()
        .clip(MaterialTheme.shapes.large).background(c.surfaceContainerLow)
        .clickable { model.playSeason(w.seriesID) }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Poster(w.cover, Modifier.width(42.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(w.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val n = if (w.finished) w.episode + 1 else w.episode
            val progress = if (!w.finished && w.duration > 0) "   ·   已看 " + ((w.position / w.duration) * 100).toInt().coerceIn(0,100) + "%" else ""
            Text("继续看第 " + n + " 集" + progress, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
        }
        Icon(Icons.Filled.PlayArrow, "继续播放", Modifier.size(38.dp).clip(CircleShape).background(c.primary).padding(7.dp), tint = c.onPrimary)
    }
}

@Composable
fun LocalSeriesActions(series: Series, wide: Boolean) {
    val lib = LocalModel.current.library
    val liked = lib.likes.has(series.id)
    val following = lib.following.has(series.id)
    val released = series.episodeCount > 0 && lib.following.list.any { it.seriesID == series.id && it.reserved }
    val ctx = LocalContext.current
    val f = Fav.of(Card.of(series))
    val detail = LocalModel.current.seriesEntry(series.id)
    var saving by remember(series.id) { mutableStateOf(false) }
    if (saving) DownloadPanel(detail) { saving = false }
    LaunchedEffect(series.id, series.episodeCount) { lib.seen(series.id, series.episodeCount) }
    LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = if (wide) 44.dp else 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            TextButton(onClick = { lib.likes.toggle(f) }) {
                Icon(if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, null, Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (liked) "已点赞" else "点赞")
            }
        }
        item {
            TextButton(onClick = { lib.toggleFollow(f) }) {
                Icon(if (following) Icons.Filled.NotificationsActive else Icons.Outlined.NotificationsNone, null, Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text(when {
                    series.episodeCount == 0 -> if (following) "已预约" else "预约"
                    released -> "转为追更"
                    following -> "已追更"
                    else -> "追更"
                })
            }
        }
        if (detail.episodes.isNotEmpty() && !detail.isBook) item {
            TextButton(onClick = { saving = true }) {
                Icon(Icons.Outlined.Download, null, Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("下载")
            }
        }
        item {
            TextButton(onClick = {
                val share = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "《" + series.title + "》\n短剧播放器  duanjuplayer://series/" + series.id)
                ctx.startActivity(Intent.createChooser(share, "分享剧集"))
            }) {
                Icon(Icons.Outlined.Share, null, Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("分享")
            }
        }
    }
}

@Composable
fun RelatedShelf(id: String, wide: Boolean) {
    val model = LocalModel.current
    var cards by remember(id) { mutableStateOf(emptyList<Card>()) }
    LaunchedEffect(id) {
        cards = attempt { model.catalog.related(id) }.getOrDefault(emptyList())
            .filter { it.id.isNotBlank() && it.id != id }.distinctBy { it.id }.take(12).map(Card::of)
    }
    val visible = model.library.hiddenShows.visible(cards)
    if (visible.isEmpty()) return
    val side = if (wide) 44.dp else 16.dp
    Text("猜你喜欢", Modifier.padding(horizontal = side), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    LazyRow(Modifier.padding(bottom = 24.dp), contentPadding = PaddingValues(horizontal = side, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(visible, key = { it.id }) { CardView(it, Modifier.width(cellWidth())) }
    }
}
