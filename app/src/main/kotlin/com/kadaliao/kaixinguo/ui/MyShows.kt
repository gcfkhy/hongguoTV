package com.kadaliao.kaixinguo.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import com.kadaliao.kaixinguo.model.ShelfTab
import com.kadaliao.kaixinguo.model.ShelfEntry
import com.kadaliao.kaixinguo.model.ShelfFilter
import com.kadaliao.kaixinguo.model.entries
import com.kadaliao.kaixinguo.model.incomplete
import com.kadaliao.kaixinguo.model.removeFrom
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kadaliao.kaixinguo.model.Card
import com.kadaliao.kaixinguo.model.CollectionBackup
import com.kadaliao.kaixinguo.model.attempt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.LocalDate

@Composable
fun MineScreen() {
    val model = LocalModel.current
    val lib = model.library
    val account = model.account
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val short = LocalConfiguration.current.screenHeightDp < 470
    var tab by rememberSaveable { mutableStateOf(
        when {
            lib.updates.isNotEmpty() -> ShelfTab.FOLLOWING
            lib.favorites.list.isEmpty() && lib.history.list.isNotEmpty() -> ShelfTab.HISTORY
            else -> ShelfTab.FAVORITES
        }
    ) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable(tab) { mutableStateOf("") }
    var kind by rememberSaveable(tab) { mutableStateOf("") }
    var folder by rememberSaveable(tab) { mutableStateOf<String?>(null) }
    var completion by rememberSaveable(tab) { mutableIntStateOf(0) }
    var onlyUpdates by rememberSaveable(tab) { mutableStateOf(false) }
    var onlineChoice by rememberSaveable(tab) { mutableStateOf<Boolean?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(false) }
    var folders by remember { mutableStateOf(false) }
    var upcoming by remember { mutableStateOf<ShelfEntry?>(null) }
    var coverRefresh by remember { mutableIntStateOf(0) }
    val all = remember(tab, model.history.list, lib.favorites.list, lib.likes.list, lib.following.list,
        lib.updates, account.reservations) { lib.entries(tab, account.reservations) }
    val released = all.count { it.online }
    val online = onlineChoice ?: (released > 0 || all.isEmpty())
    val filter = ShelfFilter(query, kind, completion, onlyUpdates, online, folder)
    val options = filter.copy(query = "")
    val filtered = remember(tab, all, options) { all.filter { options.matches(tab, it) } }
    val cards = remember(filtered, query) {
        if (query.isBlank()) filtered else filtered.filter { it.item.title.contains(query.trim(), ignoreCase = true) }
    }
    val grid = rememberLazyGridState()
    val selectedIds = selected.intersect(cards.mapTo(hashSetOf()) { it.item.seriesID })
    fun exit() {
        editing = false
        selected = emptySet()
    }
    fun resetFilters() {
        query = ""
        kind = ""
        completion = 0
        folder = null
        onlyUpdates = false
        onlineChoice = null
        selected = emptySet()
    }
    val detailsTab = tab == ShelfTab.FAVORITES || tab == ShelfTab.LIKES
    val details = all.map { it.item }.filter { detailsTab || tab == ShelfTab.HISTORY && (it.incomplete || it.episodes == 0) }
    LaunchedEffect(tab, details.map { it.seriesID }) {
        if (tab == ShelfTab.FOLLOWING || tab == ShelfTab.RESERVATIONS) lib.check(model.catalog)
        if (details.isNotEmpty()) lib.fillDetails(model.catalog, details)
    }
    LaunchedEffect(tab, filter, editing) {
        if (grid.firstVisibleItemIndex != 0 || grid.firstVisibleItemScrollOffset != 0) grid.scrollToItem(0)
    }

    if (settings) LibrarySettings { settings = false }
    val moving = editing && selectedIds.isNotEmpty()
    if (folders) FolderPicker(moving, lib.favorites.list.map { it.folder }.filter { it.isNotBlank() }.distinct(),
        dismiss = { folders = false }) { choice ->
        if (moving) {
            lib.favorites.replace(lib.favorites.list.map { if (it.seriesID in selectedIds) it.copy(folder = choice) else it })
            exit()
        }
        resetFilters()
        folder = choice
        folders = false
    }
    upcoming?.let { row ->
        AlertDialog(onDismissRequest = { upcoming = null }, title = { Text(row.item.title) },
            text = { Text(row.caption + "。上线后可从「预约 → 已上线」查看。") },
            confirmButton = { TextButton(onClick = { upcoming = null }) { Text("知道了") } })
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("移除选中的 " + selectedIds.size + " 部剧？") },
        text = { Text("只会从本机的「" + tab.title + "」中移除，云端记录会保留。") },
        confirmButton = {
            TextButton(enabled = selectedIds.isNotEmpty(), onClick = {
                lib.removeFrom(tab, selectedIds, account)
                confirm = false
                exit()
            }) { Text("移除", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
    )
    BackHandler(enabled = editing && !model.player.isPresented) { exit() }

    Page("我的", actions = {
        if (all.isNotEmpty() || editing) TextButton(onClick = { if (editing) exit() else editing = true }) {
            Text(if (editing) "完成" else "管理")
        }
        IconButton(onClick = { settings = true }) { Icon(Icons.Outlined.Settings, "设置与备份") }
    }) {
        Column(Modifier.fillMaxSize()) {
            if (!editing && !short) PersonalTools()
            LibraryTabs(tab, lib.updates.size) { target ->
                if (target != tab) {
                    focus.clearFocus()
                    exit()
                    resetFilters()
                    tab = target
                } else scope.launch { grid.animateScrollToItem(0) }
            }
            if (editing) Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val checked = cards.isNotEmpty() && selectedIds.size == cards.size
                TextButton(onClick = { selected = if (checked) emptySet() else cards.map { it.item.seriesID }.toSet() }) {
                    Text(if (checked) "取消全选" else "全选")
                }
                if (tab == ShelfTab.FAVORITES) {
                    TextButton(enabled = selectedIds.isNotEmpty(), onClick = { folders = true }) { Text("移入收藏夹") }
                }
                Spacer(Modifier.weight(1f))
                TextButton(enabled = selectedIds.isNotEmpty(), onClick = { confirm = true }) {
                    Text("移除 (" + selectedIds.size + ")")
                }
            }
            CardGrid(grid) {
                line("options") {
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        if (!editing && short) Box(Modifier.bleed(16.dp)) { PersonalTools() }
                        if (detailsTab) {
                            val types = listOf("全部", "真人剧", "漫剧", "AI剧")
                            val labels = if (tab == ShelfTab.LIKES) types else types +
                                (folder?.ifEmpty { "未分组" } ?: "收藏夹")
                            val index = if (folder != null) 4 else types.indexOf(kind).coerceAtLeast(0)
                            ShelfChoices(labels, index) { i ->
                                if (i == 4) folders = true else {
                                    folder = null
                                    kind = if (i == 0) "" else types[i]
                                    selected = emptySet()
                                }
                            }
                        }
                        if (tab == ShelfTab.FOLLOWING) {
                            ShelfChoices(listOf("追更的剧", "更新提醒 " + lib.updates.size), if (onlyUpdates) 1 else 0) {
                                onlyUpdates = it == 1
                                selected = emptySet()
                            }
                        }
                        if (tab == ShelfTab.RESERVATIONS) {
                            ShelfChoices(listOf("已上线 " + released, "待上线 " + (all.size - released)), if (online) 0 else 1) {
                                onlineChoice = it == 0
                                selected = emptySet()
                            }
                        }
                        if (all.isNotEmpty() || query.isNotEmpty() || folder != null || tab == ShelfTab.RESERVATIONS) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SearchField(query, { query = it; selected = emptySet() }, { focus.clearFocus() },
                                    modifier = Modifier.weight(1f), hint = "搜索" + tab.title + "中的 " + filtered.size + " 部剧")
                                if (!editing) {
                                    val loading = lib.loadingDetails || lib.checking || account.syncing
                                    IconButton(enabled = !loading, onClick = {
                                        scope.launch {
                                            when (tab) {
                                                ShelfTab.FOLLOWING -> lib.check(model.catalog, true)
                                                ShelfTab.RESERVATIONS -> {
                                                    lib.check(model.catalog, true)
                                                    account.owner?.let { attempt { account.pull(it) } }
                                                }
                                                ShelfTab.HISTORY -> lib.fillDetails(model.catalog, details, true)
                                                else -> lib.fillDetails(model.catalog, all.map { it.item }, true)
                                            }
                                            coverRefresh++
                                        }
                                    }) {
                                        if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                        else Icon(Icons.Outlined.Refresh, "刷新" + tab.title)
                                    }
                                }
                            }
                        }
                        if ((tab == ShelfTab.HISTORY || tab == ShelfTab.FAVORITES) && all.isNotEmpty()) {
                            ShelfChoices(listOf("全部", "未看完", "已看完"), completion, compact = true) {
                                completion = it
                                selected = emptySet()
                            }
                        }
                        if (tab == ShelfTab.FOLLOWING && lib.updateFailed) Note("部分更新未能获取，可点刷新重试。")
                        if (details.any { it.incomplete } && !lib.loadingDetails) Note("部分剧集资料暂不可用，可点刷新重新获取。")
                    }
                }
                if (cards.isEmpty()) line("empty") {
                    val (icon, description) = when (tab) {
                        ShelfTab.FAVORITES -> Icons.Outlined.StarOutline to "打开剧集点「收藏」，或长按海报。"
                        ShelfTab.HISTORY -> Icons.Outlined.History to "开始看剧后，可以在这里接着看。"
                        ShelfTab.LIKES -> Icons.Outlined.FavoriteBorder to "在剧集页点「点赞」，或登录后同步。"
                        ShelfTab.FOLLOWING -> Icons.Outlined.NotificationsNone to "在剧集页点「追更」，可以查看新集提醒。"
                        ShelfTab.RESERVATIONS -> Icons.Outlined.DateRange to "预约未上线的剧，或登录后同步预约。"
                    }
                    val noUpdates = onlyUpdates && query.isBlank()
                    EmptyState(icon, when {
                        noUpdates -> "暂无更新提醒"
                        all.isEmpty() -> "还没有" + tab.title
                        else -> "没有匹配的剧集"
                    }, if (all.isEmpty()) description else if (noUpdates) "可点刷新检查新集" else "换个筛选条件或关键词试试",
                        modifier = Modifier.padding(top = 30.dp))
                }
                items(cards, key = { it.item.seriesID }) { row ->
                    val item = row.card
                    val click: ((Card) -> Unit)? = when {
                        editing -> { card -> selected = if (card.id in selected) selected - card.id else selected + card.id }
                        !row.online -> { _ -> upcoming = row }
                        tab == ShelfTab.HISTORY -> { card -> model.playSeason(card.id) }
                        else -> null
                    }
                    key(coverRefresh) {
                        CompositionLocalProvider(LocalPlayCard provides click) {
                            CardView(item, allowFavorite = !editing && row.online) {
                                ShelfPoster(row)
                                if (editing) {
                                    val on = item.id in selectedIds
                                    Icon(if (on) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                        if (on) "已选中" else "未选中", Modifier.align(Alignment.TopEnd).padding(6.dp).size(26.dp)
                                            .clip(CircleShape).background(MaterialTheme.colorScheme.surface),
                                        tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibrarySettings(close: () -> Unit) {
    val model = LocalModel.current
    val lib = model.library
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val resolver = ctx.contentResolver
    var pending by remember { mutableStateOf<CollectionBackup?>(null) }
    val settingsScroll = rememberScrollState()
    var showLicenses by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    fun say(message: String) = Toast.makeText(ctx, message, Toast.LENGTH_LONG).show()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            working = true
            val snapshot = lib.snapshot()
            val result = withContext(Dispatchers.IO) {
                attempt {
                    val bytes = snapshot.encode().toByteArray()
                    require(bytes.size <= CollectionBackup.MAX_BYTES)
                    requireNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                }
            }
            working = false
            say(if (result.isSuccess) "已导出本机追剧记录" else "保存失败，请检查所选位置和可用空间")
        }
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            working = true
            val result = withContext(Dispatchers.IO) {
                attempt {
                    val bytes = ByteArrayOutputStream()
                    requireNotNull(resolver.openInputStream(uri)).use { stream ->
                        val buffer = ByteArray(16384)
                        while (true) {
                            val n = stream.read(buffer)
                            if (n < 0) break
                            require(bytes.size() + n <= CollectionBackup.MAX_BYTES)
                            bytes.write(buffer, 0, n)
                        }
                    }
                    CollectionBackup.decode(bytes.toString("UTF-8"))
                }
            }
            working = false
            pending = result.getOrNull()
            if (pending == null) say("无法读取，请选择移动版导出的 JSON 文件（不超过 8 MB）。")
        }
    }
    pending?.let { backup ->
        AlertDialog(onDismissRequest = { pending = null }, title = { Text("合并追剧记录？") },
            text = { Text("文件中共有 " + backup.size + " 条记录。相同剧集保留较新的进度，历史最多保留最近 200 部。") },
            confirmButton = { TextButton(onClick = { lib.merge(backup); pending = null; say("追剧记录已合并"); close() }) { Text("合并") } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("取消") } })
        return
    }
    if (showHidden) {
        HiddenShowsDialog(lib.hiddenShows) { showHidden = false }
        return
    }
    if (showLicenses) {
        val licenses = remember {
            listOf("kaixinguo-MIT.txt", "openhongguo-Apache.txt", "hongguo-android-GPL-3.0.txt").joinToString("\n\n") {
                ctx.assets.open(it).bufferedReader().use { input -> input.readText() }
            }
        }
        AlertDialog(onDismissRequest = { showLicenses = false }, title = { Text("开源许可") },
            text = { Text(licenses, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton(onClick = { showLicenses = false }) { Text("返回") } })
        return
    }
    AlertDialog(onDismissRequest = { if (!working) close() }, title = { Text("设置与备份") }, text = {
        Column(Modifier.verticalScroll(settingsScroll), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("外观", fontWeight = FontWeight.Bold)
            val modes = listOf("system", "light", "dark")
            ChipRow(modes.indexOf(lib.theme), padding = 0.dp) {
                itemsIndexed(listOf("跟随系统", "浅色", "深色")) { i, caption ->
                    Chip(caption, lib.theme == modes[i]) { lib.configure(mode = modes[i]) }
                }
            }
            Row(Modifier.fillMaxWidth().clickable { lib.configure(continuous = !lib.autoplay) }, verticalAlignment = Alignment.CenterVertically) {
                Text("自动连播", Modifier.weight(1f))
                Switch(checked = lib.autoplay, onCheckedChange = { lib.configure(continuous = it) })
            }
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { showHidden = true }.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("不感兴趣", Modifier.weight(1f))
                Text("${lib.hiddenShows.list.size} 部", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(Icons.Filled.ChevronRight, null)
            }
            HorizontalDivider()
            SyncControls()
            HorizontalDivider()
            Text("在手机和平板间转移", fontWeight = FontWeight.Bold)
            Text("导出历史、收藏、点赞和追更，传到另一台设备后导入。备份包含观看信息，请妥善保管。登录状态和离线视频不会写入备份。",
                style = MaterialTheme.typography.bodySmall)
            Row {
                TextButton(enabled = !working, onClick = { save.launch("duanju-" + LocalDate.now() + ".json") }) { Text("导出备份") }
                TextButton(enabled = !working, onClick = { load.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }) { Text("导入合并") }
            }
            if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
            HorizontalDivider()
            Text(
                "短剧播放器  " + com.kadaliao.kaixinguo.BuildConfig.VERSION_NAME,
                modifier = Modifier.fillMaxWidth()
                    .clickable(role = Role.Button, onClickLabel = "阅读许可信息") { showLicenses = true }
                    .padding(vertical = 12.dp),
                fontWeight = FontWeight.Bold,
            )
        }
    }, confirmButton = { TextButton(enabled = !working, onClick = close) { Text("完成") } })
}
