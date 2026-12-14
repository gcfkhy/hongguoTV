package com.kadaliao.kaixinguo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kadaliao.kaixinguo.model.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun MobilePanel(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.systemBarsPadding().imePadding().padding(14.dp).widthIn(max = 540.dp)
            .fillMaxWidth().heightIn(max = 680.dp).fillMaxHeight(.9f),
            shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = close) { Icon(Icons.Outlined.Close, "关闭") }
                }
                content()
            }
        }
    }
}

@Composable
internal fun Note(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun PersonalTools() {
    val model = LocalModel.current
    val account = model.account
    val downloads = model.downloads
    var panel by remember { mutableIntStateOf(0) }
    val name = account.name
    val loginLabel = accountCardSubtitle(name, account.restoring, account.entry)
    val pending = downloads.transfers.size
    val downloadsLabel = if (pending > 0) "下载任务 · $pending" else "已保存 " + downloads.completed.size + " 集"
    PersonalToolRow(loginLabel, name != null, account.syncing, downloadsLabel,
        onAccount = { panel = 1 }, onDownloads = { panel = 2 })
    if (panel == 1) AccountPanel { panel = 0 }
    if (panel == 2) DownloadPanel { panel = 0 }
}

// A locally saved session alone does not establish a verified identity.
internal fun accountCardSubtitle(verifiedName: String?, restoring: Boolean, entry: AccountEntry): String = when {
    verifiedName != null -> {
        val name = verifiedName.trim()
        if (name.isEmpty() || name == "红果用户") "已登录" else "已登录 · $name"
    }
    restoring -> "正在恢复登录"
    entry == AccountEntry.VERIFY -> "继续验证"
    else -> "官方登录"
}

@Composable
internal fun PersonalToolRow(loginLabel: String, signedIn: Boolean, syncing: Boolean, downloadsLabel: String,
                             onAccount: () -> Unit, onDownloads: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        @Composable fun RowScope.Tool(label: String, sub: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
            Surface(onClick = onClick, modifier = Modifier.weight(1f), shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { icon() }
                    Column(Modifier.padding(start = 10.dp).weight(1f)) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Tool("红果账号", loginLabel, onAccount) {
            if (signedIn && syncing) {
                CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = "正在同步" },
                    strokeWidth = 2.dp)
            } else {
                Icon(if (signedIn) Icons.Outlined.HowToReg else Icons.Outlined.PersonOutline,
                    null, tint = MaterialTheme.colorScheme.primary)
            }
        }
        Tool("离线下载", downloadsLabel, onDownloads) {
            Icon(Icons.Outlined.Downloading, null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun DownloadPanel(sp: SeriesPage? = null, initial: Int? = null, close: () -> Unit) {
    val model = LocalModel.current
    val downloads = model.downloads
    var library by remember { mutableStateOf(sp == null) }
    var selected by remember(sp, initial) { mutableStateOf(setOfNotNull(initial).filter {
        val ep = sp?.episode(it)
        ep != null && ep.playable && downloads.get(sp.id, it) == null && downloads.transfers[ep.id] == null
    }.toSet()) }
    var remove by remember { mutableStateOf<SavedEpisode?>(null) }
    val cast = LocalVideo.current
    MobilePanel(if (library) "离线下载" else "选择下载集数", close) {
        if (sp != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(sp.series?.title.orEmpty(), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = { library = !library }) { Text(if (library) "返回选集" else "查看下载") }
        }
        if (!library && sp != null) {
            Note("请仅下载获准离线观看的剧集。使用当前画质，可能消耗移动流量。下载时请保持应用运行。")
            val available = sp.episodes.filter { it.playable && downloads.get(sp.id, it.number) == null && downloads.transfers[it.id] == null }
            if (sp.episodes.isEmpty()) Text("没有可下载的分集", Modifier.padding(vertical = 12.dp))
            LazyVerticalGrid(GridCells.Adaptive(64.dp), Modifier.weight(1f).padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(sp.episodes, key = { it.id }) { ep ->
                    val n = ep.number
                    val saved = downloads.get(sp.id, n) != null
                    val task = downloads.transfers[ep.id]
                    val on = n in selected
                    Surface(modifier = Modifier.height(52.dp), onClick = { selected = if (on) selected - n else selected + n },
                        enabled = ep.playable && !saved && task == null, shape = RoundedCornerShape(12.dp),
                        color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest) {
                        Column(verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("$n")
                            val label = when {
                                saved -> "已下载"
                                !ep.playable -> "不可用"
                                task?.failure != null -> "失败"
                                task != null -> "已加入"
                                else -> ""
                            }
                            if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val toSave = available.filter { it.number in selected }
                TextButton(enabled = available.isNotEmpty(), onClick = {
                    selected = if (toSave.size == available.size) emptySet() else available.map { it.number }.toSet()
                }) { Text(if (toSave.size == available.size && available.isNotEmpty()) "取消全选" else "全选") }
                Spacer(Modifier.weight(1f))
                Button(enabled = toSave.isNotEmpty(), onClick = {
                    toSave.forEach { downloads.enqueue(sp, it) }
                    selected = emptySet()
                    library = true
                }) { Text("下载选中 " + toSave.size + " 集") }
            }
        } else {
            val saved = downloads.completed
            val tasks = downloads.transfers.values.toList()
            Note("本机共 " + saved.size + " 集 · " + mb(saved.sumOf { it.bytes }) + "   仅可在本应用播放")
            if (tasks.isEmpty() && saved.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Outlined.Download, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
                        Text("还没有离线剧集", Modifier.padding(8.dp))
                        Note("在剧集详情页点「下载」即可选集。")
                    }
                }
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(tasks, key = { "task" + it.item.id }) { task ->
                    val e = task.item
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                            EpisodeName(e)
                            Note(task.failure ?: if (task.percent < 0) "等待下载" else "下载中 " + task.percent + "%")
                            if (task.failure == null && task.percent >= 0)
                                LinearProgressIndicator(progress = { task.percent / 100f }, modifier = Modifier.padding(top = 6.dp))
                        }
                        if (task.failure != null) TextButton(onClick = { downloads.retry(e) }) { Text("重试") }
                        TextButton(onClick = { downloads.cancel(e) }) { Text(if (task.failure == null) "取消" else "移除") }
                    }
                    HorizontalDivider()
                }
                items(saved, key = { it.id }) { e ->
                    fun play() {
                        if (cast.device != null) cast.stopCasting()
                        close()
                        model.player.playSaved(e)
                    }
                    Row(Modifier.fillMaxWidth().clickable(enabled = !e.expired) { play() },
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                            EpisodeName(e)
                            val expires = if (e.until in 1..253402300799L) Instant.ofEpochSecond(e.until)
                                .atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) else ""
                            Note(if (e.expired) "已到期，需联网重新下载"
                                else mb(e.bytes) + (if (e.quality > 0) " · " + e.quality + "P" else "") +
                                    (if (expires.isNotBlank()) "\n有效至 $expires" else ""))
                        }
                        if (e.expired) TextButton(onClick = { downloads.retry(e) }) { Text("更新") }
                        else IconButton(onClick = { play() }) { Icon(Icons.Outlined.PlayCircle, "离线播放", tint = MaterialTheme.colorScheme.primary) }
                        IconButton(onClick = { remove = e }) { Icon(Icons.Outlined.DeleteOutline, "删除下载") }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
    remove?.let { e ->
        AlertDialog(onDismissRequest = { remove = null }, title = { Text("删除这集下载？") },
            text = { EpisodeName(e) }, confirmButton = {
                TextButton(onClick = { downloads.remove(e); remove = null }) { Text("删除") }
            }, dismissButton = { TextButton(onClick = { remove = null }) { Text("取消") } })
    }
}

private fun mb(value: Long) = String.format(Locale.ROOT, "%.1f MB", value / 1048576.0)
@Composable private fun EpisodeName(e: SavedEpisode) {
    Text(e.title + " · 第 " + e.number + " 集", style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
}
