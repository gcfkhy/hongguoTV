// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.ui

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import com.hongguo.android.OfficialLoginActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hongguo.account.protocol.*
import com.hongguo.android.comments.*
import com.kadaliao.kaixinguo.model.*
import kotlinx.coroutines.*

internal fun failureText(e: Exception, write: Boolean = false): String = when (e) {
    is AppError -> e.message
    is PhoneLogin.Failure -> e.message ?: "登录未完成"
    is AccountProtocolException -> when {
        e.requiresLogin -> "登录已失效，请重新登录"
        write && !e.businessRefusal -> "提交结果未确认，请先刷新核对，避免重复提交"
        else -> e.message ?: "红果服务暂不可用"
    }
    is EpisodeCommentSendUnconfirmedException -> "评论结果未确认，请先刷新评论核对"
    else -> if (write) "提交结果未确认，请先刷新核对，避免重复提交" else "连接失败，请检查网络后重试"
}

internal enum class AccountEntry { OFFICIAL, VERIFY, MANAGE }

internal fun accountEntry(signedIn: Boolean, saved: Boolean, pending: Boolean): AccountEntry = when {
    signedIn -> AccountEntry.MANAGE
    saved || pending -> AccountEntry.VERIFY
    else -> AccountEntry.OFFICIAL
}

internal val HongguoAccount.entry: AccountEntry
    get() = accountEntry(owner != null, saved, needsProfile)

/** Open the official form once per user action. Cancel and success both return to the caller. */
@Composable
private fun OfficialSignIn(account: HongguoAccount, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var launched by rememberSaveable { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    fun finish(message: String? = null) {
        if (message != null) Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        close()
    }
    val official = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        when (result.resultCode) {
            Activity.RESULT_OK -> {
                val session = OfficialLoginActivity.consumeCookie(result.data)
                if (session == null || runCatching { checkCookie(session) }.isFailure) {
                    finish("未取得有效的官网登录状态，请重新登录。")
                } else {
                    val rememberMe = result.data?.getBooleanExtra(OfficialLoginActivity.REMEMBER, false) ?: false
                    verifying = true
                    scope.launch {
                        val message = try {
                            account.connect(AccountCredentialsParser.parseHeader(session), rememberMe)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Exception) {
                            failureText(error)
                        }
                        finish(message)
                    }
                }
            }
            OfficialLoginActivity.WEBVIEW_UNAVAILABLE -> finish("无法启动网页，请更新 Android 系统 WebView 后重试。")
            else -> finish()
        }
    }
    LaunchedEffect(Unit) {
        if (!launched) {
            launched = true
            try {
                official.launch(Intent(context, OfficialLoginActivity::class.java)
                    .putExtra(OfficialLoginActivity.REMEMBER, account.saveAfterVerification))
            } catch (_: Exception) {
                finish("未能打开官网登录页，请重试。")
            }
        }
    }
    if (verifying) {
        AlertDialog(onDismissRequest = close, title = { Text("正在确认红果账号…") },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = close) { Text("取消") } })
    }
}

private data class SyncItem(val label: String, val watch: Watch? = null, val fav: Fav? = null)

@Composable
internal fun SyncControls() {
    val lib = LocalModel.current.library
    @Composable
    fun option(title: String, note: String, checked: Boolean, change: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Note(note)
            }
            Switch(checked, change, Modifier.semantics { contentDescription = title })
        }
    }
    option("自动同步", "登录后立即拉取，前台每 60 秒刷新收藏、最近 50 条进度、点赞和预约。",
        lib.autoSync) { lib.configure(sync = it) }
    if (lib.autoSync) {
        option("自动上传新增记录", "仅上传登录后新增的收藏和观看进度。旧记录需手动选择，移除只影响本机。",
            lib.autoUpload) { lib.configure(upload = it) }
    }
}

@Composable
internal fun AccountPanel(close: () -> Unit) {
    val model = LocalModel.current
    val account = model.account
    // connect() changes the live account while verification is running. Keep the
    // launcher and its coroutine alive until the user returns to the original page.
    val initial = rememberSaveable { account.entry }
    if (initial == AccountEntry.OFFICIAL) {
        OfficialSignIn(account, close)
        return
    }
    val who = account.owner
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var active by remember { mutableStateOf<Job?>(null) }
    val scroll = rememberScrollState()
    var upload by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<SyncItem?>(null) }
    var mode by remember { mutableIntStateOf(0) }
    var signingOut by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    val busy = active != null || account.restoring

    fun runAction(label: String, write: Boolean = false, block: suspend () -> String) {
        if (busy) return
        status = label
        submitting = write
        val task = scope.launch(start = CoroutineStart.LAZY) {
            try {
                status = block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = failureText(e, write)
            } finally {
                submitting = false
                active = null
            }
        }
        active = task
        task.start()
    }
    MobilePanel(if (upload && who != null) "上传到红果" else "红果账号", {
        if (!submitting) {
            if (upload && who != null) upload = false else close()
        }
    }) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.isNotEmpty()) Text(status, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary)
        if (who != null && upload) {
            Note("仅上传你选定的一条记录。红果最近返回的进度更新时会跳过上传。")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mode == 0, onClick = { mode = 0 }, label = { Text("观看进度") })
                FilterChip(selected = mode == 1, onClick = { mode = 1 }, label = { Text("收藏") })
            }
            val rows = if (mode == 0) model.history.list.map {
                SyncItem(it.title + " · 第 " + it.episode + " 集", watch = it)
            } else model.favorites.list.map { SyncItem(it.title, fav = it) }
            LazyColumn(Modifier.weight(1f)) {
                if (rows.isEmpty()) item { Note("本机还没有记录") }
                items(rows) { row ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(row.label, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        TextButton(enabled = !busy, onClick = { selection = row }) { Text("上传") }
                    }
                    HorizontalDivider()
                }
            }
        } else Column(Modifier.weight(1f).verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when {
                who != null -> {
                    Text(account.name.orEmpty(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    SyncControls()
                    val summary = when {
                        account.syncing -> "正在同步…"
                        account.lastSync.isNotBlank() -> "上次同步 " + account.lastSync
                        else -> "尚未同步"
                    }
                    Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    if (account.syncing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (account.syncStatus.isNotBlank()) Note(account.syncStatus)
                    val pending = model.library.journal.count
                    if (pending > 0) Note("待上传 " + pending + " 条")
                    Button(enabled = !busy && !account.syncing, onClick = {
                        runAction("正在同步…") { account.pull(who) }
                    }, modifier = Modifier.fillMaxWidth()) { Text("立即同步") }
                    OutlinedButton(enabled = !busy && !account.syncing, onClick = { upload = true; status = "" }, modifier = Modifier.fillMaxWidth()) {
                        Text("选择本机记录上传")
                    }
                    HorizontalDivider()
                    Note("点播放页右侧的「评论」或「更多 → 本集评论」，可用本账号发表公开评论。播放资源仍按游客权限获取。")
                }
                account.needsProfile || account.saved -> {
                    Text(if (account.needsProfile) "等待云账号验证" else "本机已保存登录", fontWeight = FontWeight.Bold)
                    Note(when {
                        account.restoring -> "正在恢复登录…"
                        account.syncStatus.isNotBlank() -> account.syncStatus
                        else -> "验证账号后可同步记录或发表评论。"
                    })
                    Button(enabled = !busy, onClick = {
                        runAction("正在验证红果云账号…") { account.connect() }
                    }, modifier = Modifier.fillMaxWidth()) { Text("继续验证账号") }
                }
                else -> Note("登录已失效，请关闭后重新登录。")
            }
            if (who != null || account.saved || account.needsProfile) {
                TextButton(enabled = !busy, onClick = { signingOut = true }) { Text("退出并删除本机登录") }
            }
        }
    }
    selection?.let { row ->
        if (who != null) AlertDialog(onDismissRequest = { selection = null }, title = { Text("确认上传到当前账号？") },
            text = { Text(who.profile.nickname + "\n" + row.label + if (row.watch == null) "\n将添加到云端收藏。" else "\n将更新云端观看进度。") },
            confirmButton = { TextButton(onClick = {
                selection = null
                runAction("正在提交…", true) {
                    if (row.watch != null) account.pushWatch(who, row.watch) else account.pushFavorite(who, checkNotNull(row.fav))
                }
            }) { Text("确认上传") } }, dismissButton = { TextButton(onClick = { selection = null }) { Text("取消") } })
    }
    if (signingOut) AlertDialog(onDismissRequest = { signingOut = false }, title = { Text("退出红果账号？") },
        text = { Text("将清除本机登录状态，保留本机片单和离线下载。") },
        confirmButton = { TextButton(onClick = {
            signingOut = false
            runAction("正在退出…", true) { account.logout(); close(); "已退出账号" }
        }) { Text("退出") } }, dismissButton = { TextButton(onClick = { signingOut = false }) { Text("取消") } })
}
