// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hongguo.android.comments.EpisodeComment
import com.hongguo.android.comments.EpisodeCommentPage
import kotlinx.coroutines.*

internal data class CommentTarget(val series: String, val episode: String, val number: Int, val title: String)

/** Follow autoplay until the first keystroke. A draft always belongs to its original episode. */
internal class CommentDraft {
    var target by mutableStateOf<CommentTarget?>(null)
        private set
    var text by mutableStateOf("")
        private set

    fun edit(current: CommentTarget, value: String) {
        if (value.length > 1000) return
        target = if (value.isEmpty()) null else target ?: current
        text = value
    }
}

@Composable
internal fun CommentPanel(modifier: Modifier, close: () -> Unit, sending: (Boolean) -> Unit) {
    val model = LocalModel.current
    val account = model.account
    val owner = account.owner
    val player = model.player
    val page = player.page?.takeIf { it.id == player.seriesID }
    val draft = remember(owner) { CommentDraft() }
    val target = draft.target ?: page?.episode(player.number)?.let {
        CommentTarget(page.id, it.id, it.number, page.series?.title.orEmpty())
    }
    var login by remember { mutableStateOf(false) }
    Surface(modifier, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(horizontal = 12.dp)) {
            if (owner != null && target != null) {
                key(owner, target.series, target.episode) {
                    Discussion(
                        target, draft, owner.profile.nickname, close, sending,
                        loadPage = { cursor -> account.comments(owner, target.series, target.episode, cursor) },
                        publish = { text -> account.send(owner, target.series, target.episode, text) },
                    )
                }
            } else {
                CommentHeader(target, close)
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val showIcon = maxHeight >= 200.dp
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        if (owner == null) {
                            if (showIcon) {
                                Icon(Icons.Filled.ChatBubbleOutline, null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 12.dp).size(36.dp))
                            }
                            Text("登录后查看和发表评论", style = MaterialTheme.typography.titleMedium)
                            Note("评论将公开显示在本集下方", Modifier.padding(vertical = 6.dp))
                            val label = if (account.entry == AccountEntry.VERIFY) "验证已保存的登录" else "红果官方登录"
                            Button(onClick = { login = true }) { Text(label) }
                        } else {
                            Note("正在等待本集信息")
                        }
                    }
                }
            }
        }
    }
    if (login) AccountPanel { login = false }
}

@Composable
private fun CommentHeader(target: CommentTarget?, close: () -> Unit, busy: Boolean = false, refresh: (() -> Unit)? = null) {
    val dismiss by rememberUpdatedState(close)
    // Only the header handles dismissal. Dragging a comment scrolls the list.
    Box(Modifier.fillMaxWidth().pointerInput(Unit) {
        var distance = 0f
        detectVerticalDragGestures(
            onDragStart = { distance = 0f },
            onVerticalDrag = { change, dy -> change.consume(); distance += dy },
            onDragEnd = { if (distance >= 40.dp.toPx()) dismiss() },
        )
    }) {
        Spacer(Modifier.align(Alignment.TopCenter).padding(top = 6.dp).size(36.dp, 4.dp)
            .background(MaterialTheme.colorScheme.outline, CircleShape))
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (refresh != null) {
                IconButton(enabled = !busy, onClick = refresh) { Icon(Icons.Filled.Refresh, "刷新评论") }
            } else Spacer(Modifier.width(48.dp))
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(target?.let { "第 ${it.number} 集评论" } ?: "本集评论",
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                if (target != null && target.title.isNotBlank()) Text(target.title, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = close) { Icon(Icons.Outlined.Close, "关闭评论") }
        }
    }
    HorizontalDivider()
}

@Composable
internal fun ColumnScope.Discussion(
    target: CommentTarget,
    draft: CommentDraft,
    nickname: String,
    close: () -> Unit,
    sending: (Boolean) -> Unit,
    loadPage: suspend (String?) -> EpisodeCommentPage,
    publish: suspend (String) -> EpisodeComment?,
) {
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf(emptyList<EpisodeComment>()) }
    var next by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val text = draft.text
    var confirm by remember { mutableStateOf(false) }
    var uncertain by remember { mutableStateOf(false) }
    val count = text.codePointCount(0, text.length)
    fun reload(cursor: String? = null) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val page = loadPage(cursor)
                rows = ((if (cursor == null) emptyList() else rows) + page.comments).distinctBy { it.id }
                next = page.nextCursor
                loaded = true
                if (cursor == null) {
                    status = if (uncertain) "请核对上一条评论是否已发布，再决定是否重新发送。" else ""
                    uncertain = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (error: Exception) {
                status = failureText(error)
            } finally { busy = false }
        }
    }
    LaunchedEffect(Unit) { reload() }
    CommentHeader(target, close, busy) { reload() }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (status.isNotBlank()) Text(status, Modifier.padding(vertical = 6.dp),
        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 8.dp)) {
        if (rows.isEmpty() && !busy && loaded) item {
            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) { Note("暂无公开评论") }
        }
        items(rows, key = { it.id }) { row ->
            Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                Note(row.author + if (row.likes > 0) "   ·   " + row.likes + " 赞" else "")
                Text(row.text, style = MaterialTheme.typography.bodyMedium)
            }
            HorizontalDivider()
        }
        next?.let { value -> item {
            TextButton(enabled = !busy, onClick = { reload(value) }) { Text("更多评论") }
        } }
    }
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(text, { draft.edit(target, it) }, modifier = Modifier.weight(1f),
            maxLines = 2, shape = RoundedCornerShape(24.dp), placeholder = { Text("写下本集评论", maxLines = 1) },
            trailingIcon = if (text.isEmpty()) null else ({
                Text("$count/200", Modifier.padding(end = 10.dp), style = MaterialTheme.typography.labelSmall)
            }), isError = count > 200, enabled = !busy)
        Button(onClick = { confirm = true }, enabled = !busy && !uncertain && text.isNotBlank() && count <= 200) {
            Text("发布")
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("公开发布这条评论？") },
        text = { LazyColumn { item {
            Note("$nickname · ${target.title} · 第 ${target.number} 集")
            Text(text.trim(), Modifier.padding(top = 12.dp))
        } } },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            if (busy) return@TextButton
            confirm = false
            busy = true
            sending(true)
            scope.launch {
                try {
                    val posted = publish(text)
                    draft.edit(target, "")
                    if (posted != null) rows = (listOf(posted) + rows).distinctBy { it.id }
                    status = if (posted == null) "服务已受理，公开显示以刷新结果为准" else "评论已提交"
                } catch (e: CancellationException) {
                    throw e
                } catch (error: Exception) {
                    status = failureText(error, write = true)
                    uncertain = error !is com.hongguo.account.protocol.AccountProtocolException || !error.businessRefusal
                } finally {
                    sending(false)
                    busy = false
                }
            }
        }) { Text("确认发布") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
}
