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
    val scope = rememberCoroutineScope()
    val titles = listOf("历史", "收藏", "点赞", "追更")
    var tab by rememberSaveable { mutableIntStateOf(if (lib.updates.isEmpty()) 0 else 3) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val list = when (tab) {
        1 -> lib.favorites.cards
        2 -> lib.likes.cards
        3 -> lib.following.cards.sortedByDescending { it.id in lib.updates }.map {
            val count = lib.updates[it.id]
            it.copy(sub = if (count != null) "已更新至 " + count + " 集" else it.sub.ifEmpty { "已预约" })
        }
        else -> model.history.list.map { w ->
            Card(w.seriesID, w.title, w.cover, (if (w.finished) "看完第 " else "看到第 ") + w.episode + " 集", episodes = w.total)
        }
    }
    val cards = list.filter { it.title.contains(query.trim(), ignoreCase = true) }
    fun exit() {
        editing = false
        selected = emptySet()
    }
    if (settings) LibrarySettings { settings = false }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("移除选中的 " + selected.size + " 部剧？") },
        text = { Text("只会从本机的「" + titles[tab] + "」列表移除。") },
        confirmButton = {
            TextButton(onClick = {
                when (tab) {
                    1 -> lib.favorites.replace(lib.favorites.list.filterNot { it.seriesID in selected })
                    2 -> lib.likes.replace(lib.likes.list.filterNot { it.seriesID in selected })
                    3 -> lib.following.list.filter { it.seriesID in selected }.forEach { lib.toggleFollow(it) }
                    else -> model.history.replace(model.history.list.filterNot { it.seriesID in selected })
                }
                confirm = false
                exit()
            }) { Text("移除", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
    )
    BackHandler(enabled = editing && !model.player.isPresented) { exit() }
    Page("我的", actions = {
        if (list.isNotEmpty()) TextButton(onClick = { if (editing) exit() else editing = true }) {
            Text(if (editing) "完成" else "管理")
        }
        IconButton(onClick = { settings = true }) { Icon(Icons.Outlined.Settings, "设置与备份") }
    }) {
        Column(Modifier.fillMaxSize()) {
            if (!editing) PersonalTools()
            ChipRow(tab) {
                itemsIndexed(titles) { i, name ->
                    val label = if (i == 3 && lib.updates.isNotEmpty()) "追更 · " + lib.updates.size else name
                    Chip(label, tab == i) { tab = i; query = ""; exit() }
                }
            }
            LaunchedEffect(tab) { if (tab == 3) lib.check(model.catalog) }
            if (list.isNotEmpty()) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    SearchField(query, { query = it; selected = emptySet() }, { focus.clearFocus() }, Modifier.weight(1f),
                        hint = "搜索" + titles[tab] + "中的 " + list.size + " 部剧")
                    if (tab == 3) IconButton(enabled = !lib.checking, onClick = { scope.launch { lib.check(model.catalog, true) } }) {
                        if (lib.checking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Outlined.Refresh, "检查更新")
                    }
                }
            }
            if (tab == 3 && lib.updateFailed && list.isNotEmpty()) {
                Text("没能检查全部更新，请稍后再试", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
            }
            if (editing) Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                val all = cards.isNotEmpty() && selected.size == cards.size
                TextButton(onClick = { selected = if (all) emptySet() else cards.map { it.id }.toSet() }) {
                    Text(if (all) "取消全选" else "全选")
                }
                Spacer(Modifier.weight(1f))
                TextButton(enabled = selected.isNotEmpty(), onClick = { confirm = true }) {
                    Text("移除 (" + selected.size + ")")
                }
            }
            if (cards.isEmpty()) {
                val description = listOf("开始看剧后，可以在这里接着看。", "打开剧集点「收藏」，或长按海报。", "在剧集页点「点赞」，喜欢的剧会保存在本机。", "在剧集页点「追更」，打开应用时会检查新集。")
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(listOf(Icons.Outlined.History, Icons.Outlined.StarOutline, Icons.Outlined.FavoriteBorder,
                        Icons.Outlined.NotificationsNone)[tab], if (query.isEmpty()) "还没有" + titles[tab] else "没有匹配的剧集",
                        if (query.isEmpty()) description[tab] else "换个关键词试试")
                }
            } else key(tab, query) {
                val grid = rememberLazyGridState()
                CardGrid(grid) {
                    items(cards, key = { it.id }) { item ->
                        Box {
                            val play: ((Card) -> Unit)? = when {
                                editing -> { card -> selected = if (card.id in selected) selected - card.id else selected + card.id }
                                tab == 0 -> { card -> model.playSeason(card.id) }
                                else -> null
                            }
                            CompositionLocalProvider(LocalPlayCard provides play) { CardView(item) }
                            if (editing) {
                                val on = selected.contains(item.id)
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

@Composable
private fun LibrarySettings(close: () -> Unit) {
    val model = LocalModel.current
    val lib = model.library
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val resolver = ctx.contentResolver
    var pending by remember { mutableStateOf<CollectionBackup?>(null) }
    var notice by remember { mutableStateOf(false) }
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
    if (notice) {
        val licenses = remember {
            listOf("kaixinguo-MIT.txt", "openhongguo-Apache.txt", "hongguo-android-GPL-3.0.txt").joinToString("\n\n") {
                ctx.assets.open(it).bufferedReader().use { input -> input.readText() }
            }
        }
        AlertDialog(onDismissRequest = { notice = false }, title = { Text("开源许可") },
            text = { Text(licenses, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton(onClick = { notice = false }) { Text("返回") } })
        return
    }
    AlertDialog(onDismissRequest = { if (!working) close() }, title = { Text("设置与备份") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
            Text("短剧播放器  " + com.kadaliao.kaixinguo.BuildConfig.VERSION_NAME, fontWeight = FontWeight.Bold)
            Text("手机和平板独立版，基于开心果 Android、openhongguo、Media3 和 OOIUa/hongguo-android。第三方客户端，支持手动同步与分集评论。播放和下载使用游客权限。", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { notice = true }) { Text("查看开源许可") }
        }
    }, confirmButton = { TextButton(enabled = !working, onClick = close) { Text("完成") } })
}
