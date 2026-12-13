// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hongguo.android.comments.EpisodeComment
import com.kadaliao.kaixinguo.model.Identity
import kotlinx.coroutines.*

@Composable
internal fun CommentPanel(series: String, episode: String, number: Int, title: String, close: () -> Unit) {
    val account = LocalModel.current.account
    val owner = account.owner
    var login by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    MobilePanel("第 $number 集评论", { if (!writing) close() }) {
        Note(title)
        if (owner == null) {
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text("使用红果账号查看和发表评论", style = MaterialTheme.typography.titleMedium)
                Note("评论将公开显示在本集下方。", Modifier.padding(10.dp))
                val label = when {
                    account.saved || account.needsProfile -> "验证已保存的登录"
                    initialAccountEntry(account) == AccountEntry.PHONE -> "红果官方短信登录"
                    else -> "登录红果账号"
                }
                Button(onClick = { login = true }) { Text(label) }
            }
        } else key(owner, series, episode) {
            Discussion(owner, series, episode, number, title) { writing = it }
        }
    }
    if (login) AccountPanel { login = false }
}

@Composable
private fun ColumnScope.Discussion(owner: Identity, series: String, episode: String, number: Int,
                                   title: String, sending: (Boolean) -> Unit) {
    val account = LocalModel.current.account
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf(emptyList<EpisodeComment>()) }
    var next by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var uncertain by remember { mutableStateOf(false) }
    val count = text.codePointCount(0, text.length)
    fun reload(cursor: String? = null) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val page = account.comments(owner, series, episode, cursor)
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
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("公开评论", Modifier.weight(1f), fontWeight = FontWeight.Bold)
        TextButton(enabled = !busy, onClick = { reload() }) { Text("刷新评论") }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (status.isNotBlank()) Text(status, Modifier.padding(vertical = 6.dp),
        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        if (rows.isEmpty() && !busy && loaded) item { Note("暂无公开评论") }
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
    OutlinedTextField(text, { if (it.length <= 1000) text = it }, modifier = Modifier.fillMaxWidth(),
        maxLines = 3, label = { Text("写下本集评论") }, isError = count > 200, enabled = !busy)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Note("$count / 200", Modifier.weight(1f))
        Button(onClick = { confirm = true }, enabled = !busy && !uncertain && text.isNotBlank() && count <= 200) {
            Text("发表评论")
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("公开发布这条评论？") },
        text = { LazyColumn { item {
            Note(owner.profile.nickname + " · " + title + " · 第 $number 集")
            Text(text.trim(), Modifier.padding(top = 12.dp))
        } } },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            if (busy) return@TextButton
            confirm = false
            busy = true
            sending(true)
            scope.launch {
                try {
                    val posted = account.send(owner, series, episode, text)
                    text = ""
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
