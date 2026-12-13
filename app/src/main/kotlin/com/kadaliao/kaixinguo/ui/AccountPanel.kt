// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.hongguo.android.OfficialLoginActivity
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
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

internal enum class SmsStep { REQUEST, SENDING, CODE, WEBSITE }

internal enum class AccountEntry { PHONE, WAITING, PANEL }

internal fun accountEntry(smallestWidth: Int, tv: Boolean, signedIn: Boolean,
                          saved: Boolean, pending: Boolean, cooldown: Int): AccountEntry =
    if (smallestWidth in 1..599 && !tv && !signedIn && !saved && !pending && cooldown == 0)
        AccountEntry.PHONE else AccountEntry.PANEL

@Composable
internal fun initialAccountEntry(account: HongguoAccount): AccountEntry =
    accountEntry(LocalConfiguration.current.smallestScreenWidthDp, isTv(), account.owner != null,
        account.saved, account.needsProfile, account.smsSecondsLeft())

internal fun loginFailureStep(error: Exception, previous: SmsStep): SmsStep = when {
    error is PhoneLogin.Failure && (error.needsWebsite || error.errorCode == 1105) -> SmsStep.WEBSITE
    error is AccountProtocolException && error.errorCode == 1105 -> SmsStep.WEBSITE
    previous == SmsStep.CODE && error is PhoneLogin.Failure && error.canRetryCode -> SmsStep.CODE
    else -> SmsStep.REQUEST
}

internal fun verificationMessage(error: Exception, previous: SmsStep): String = when {
    error is PhoneLogin.Failure && error.beforeSms -> "红果需要先验证身份，尚未请求短信。"
    previous == SmsStep.SENDING -> "红果要求验证身份，尚未确认短信已发送。"
    else -> "红果要求验证身份，登录尚未完成。"
}

internal fun canSubmitSms(step: SmsStep, input: String): Boolean =
    step == SmsStep.CODE && input.length in 4..8 && input.all { it in '0'..'9' }

internal fun smsButtonText(step: SmsStep, seconds: Int): String = when {
    step == SmsStep.SENDING -> "发送中…"
    seconds > 0 -> "${seconds}s"
    step == SmsStep.CODE -> "重新获取"
    else -> "获取验证码"
}

private data class SyncItem(val label: String, val watch: Watch? = null, val fav: Fav? = null)

@Composable
internal fun AccountPanel(close: () -> Unit) {
    val model = LocalModel.current
    val account = model.account
    val who = account.owner
    // The account tile and comment login button are explicit user actions. Launch
    // once per opening, never after a cancellation, a fallback or an SMS response.
    val initial = initialAccountEntry(account)
    var entry by rememberSaveable { mutableStateOf(initial) }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var active by remember { mutableStateOf<Job?>(null) }
    var web by remember { mutableStateOf<WebLogin?>(null) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var number by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var step by remember { mutableStateOf(SmsStep.REQUEST) }
    val challenge = step == SmsStep.WEBSITE
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val scroll = rememberScrollState()
    fun finishEditing() {
        focus.clearFocus(force = true)
        keyboard?.hide()
    }
    val codeFocus = remember { FocusRequester() }
    val deadline = account.smsAvailableAt
    var seconds by remember(deadline) { mutableIntStateOf(account.smsSecondsLeft()) }
    var rememberMe by remember { mutableStateOf(account.saveAfterVerification) }
    var upload by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<SyncItem?>(null) }
    var mode by remember { mutableIntStateOf(0) }
    var signingOut by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    val busy = active != null
    fun fresh(): WebLogin {
        web?.cancel()
        step = SmsStep.REQUEST
        code = ""
        return account.loginClient().also { web = it }
    }
    fun stop() {
        web?.cancel()
        active?.cancel()
        web = null
        bitmap = null
        code = ""
        step = SmsStep.REQUEST
        status = ""
    }
    fun runAction(label: String, write: Boolean = false, block: suspend () -> String) {
        if (active != null) return
        status = label
        submitting = write
        val task = scope.launch(start = CoroutineStart.LAZY) {
            try {
                status = block()
                if (account.owner != null) {
                    web?.cancel()
                    web = null
                    number = ""
                    code = ""
                    step = SmsStep.REQUEST
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = failureText(e, write)
                if (account.owner == null) {
                    val previous = step
                    step = loginFailureStep(e, step)
                    if (step != SmsStep.CODE) {
                        web?.cancel()
                        web = null
                        code = ""
                    }
                    if (step == SmsStep.WEBSITE) {
                        status = verificationMessage(e, previous)
                        finishEditing()
                        scroll.scrollTo(0)
                    } else if (account.needsProfile) status = "云账号未接通。\n" + status
                }
            } finally {
                bitmap = null
                submitting = false
                active = null
            }
        }
        active = task
        task.start()
    }
    fun requestCode() {
        if (active != null || step == SmsStep.WEBSITE || account.smsSecondsLeft() > 0) return
        finishEditing()
        val phone = number
        if (runCatching { PhoneLogin.parse(phone) }.isFailure) {
            status = "请检查手机号，国际号码请用 +区号 手机号"
            return
        }
        val login = web?.takeIf { step == SmsStep.CODE } ?: fresh()
        code = ""
        runAction("") {
            step = SmsStep.SENDING
            val result = account.requestSms(login, phone)
            step = SmsStep.CODE
            "验证码已发往 " + result.maskedMobile
        }
    }
    fun submitCode() {
        if (active != null || !canSubmitSms(step, code)) return
        val login = web ?: return
        finishEditing()
        val digits = code
        code = ""
        runAction("正在验证…") {
            val credentials = withContext(Dispatchers.IO) { login.verify(digits) }
            account.connect(credentials, rememberMe)
        }
    }
    val official = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val firstWindow = entry == AccountEntry.WAITING
        entry = AccountEntry.PANEL
        if (firstWindow) {
            rememberMe = result.data?.getBooleanExtra(OfficialLoginActivity.REMEMBER, rememberMe) ?: rememberMe
        }
        when (result.resultCode) {
            Activity.RESULT_OK -> {
                val session = OfficialLoginActivity.consumeCookie(result.data)
                if (session == null || runCatching { checkCookie(session) }.isFailure) {
                    step = SmsStep.WEBSITE
                    status = "未取得有效的官网登录状态，请重新打开官网。"
                } else {
                    step = SmsStep.REQUEST
                    number = ""
                    runAction("正在确认红果账号…") {
                        account.connect(AccountCredentialsParser.parseHeader(session), rememberMe)
                    }
                }
            }
            OfficialLoginActivity.WEBVIEW_UNAVAILABLE ->
                status = "无法启动网页，请更新 Android 系统 WebView 或改用扫码登录。"
            OfficialLoginActivity.OTHER_METHODS -> status = ""
            else -> if (firstWindow) close() else {
                status = if (challenge) "验证未完成。可以继续验证或改用扫码。" else "已取消官网登录"
            }
        }
    }
    fun openOfficial(firstWindow: Boolean = false) {
        if (active != null) return
        finishEditing()
        web?.cancel()
        web = null
        bitmap = null
        code = ""
        if (!challenge) step = SmsStep.REQUEST
        try {
            if (firstWindow) entry = AccountEntry.WAITING
            official.launch(Intent(context, OfficialLoginActivity::class.java)
                .putExtra(OfficialLoginActivity.PHONE_ENTRY, firstWindow)
                .putExtra(OfficialLoginActivity.REMEMBER, rememberMe))
        } catch (_: Exception) {
            entry = AccountEntry.PANEL
            status = "未能打开官网登录页，请检查系统 WebView 或改用扫码登录。"
        }
    }
    DisposableEffect(Unit) { onDispose { web?.cancel(); active?.cancel() } }
    if (entry != AccountEntry.PANEL) {
        LaunchedEffect(Unit) {
            if (entry == AccountEntry.PHONE) openOfficial(firstWindow = true)
        }
        return
    }
    LaunchedEffect(deadline) {
        while (seconds > 0) {
            delay(1000)
            seconds = account.smsSecondsLeft()
        }
    }
    MobilePanel(if (upload && who != null) "上传到红果" else "红果账号", {
        if (!submitting) {
            if (upload && who != null) upload = false else { stop(); close() }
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
            if (who == null && challenge) {
                Button(enabled = !busy, onClick = { openOfficial() }, modifier = Modifier.fillMaxWidth()) {
                    Text("在应用内完成红果验证")
                }
                Note("在红果官方表单内完成验证和登录，再点「完成登录」。返回这里会保留手机号。")
            }
            when {
                who != null -> {
                    Text(account.name.orEmpty(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Note("本机记录不会自动上传。合并会把云端收藏和最近最多 50 条进度保存到本机，相同剧集保留较新的记录。退出账号后，已合并的本机记录仍会保留。")
                    Button(enabled = !busy, onClick = {
                        runAction("正在读取云端记录…") { account.pull(who) }
                    }, modifier = Modifier.fillMaxWidth()) { Text("从云端合并到本机") }
                    OutlinedButton(enabled = !busy, onClick = { upload = true; status = "" }, modifier = Modifier.fillMaxWidth()) {
                        Text("选择本机记录上传")
                    }
                    HorizontalDivider()
                    Note("用本账号在播放页的「更多 → 本集评论」中发表公开评论。播放资源仍按游客权限获取。")
                }
                account.needsProfile || account.saved -> {
                    Text(if (account.needsProfile) "等待云账号验证" else "本机已保存登录", fontWeight = FontWeight.Bold)
                    Note("请先验证红果云账号，成功后可合并收藏、观看进度或发表评论。")
                    Button(enabled = !busy, onClick = {
                        runAction("正在验证红果云账号…") { account.connect(remember = rememberMe) }
                    }, modifier = Modifier.fillMaxWidth()) { Text("继续验证账号") }
                }
                else -> {
                    if (!challenge) Note("第三方客户端，仅登录本人账号。登录不会自动上传记录或发布评论。")
                    val qr = bitmap
                    if (qr != null) {
                        Image(qr.asImageBitmap(), "登录二维码", Modifier.align(Alignment.CenterHorizontally).size(224.dp))
                        TextButton(onClick = { stop() }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("取消扫码") }
                    } else {
                        OutlinedTextField(number, {
                            number = it.take(24)
                            if (web != null) web?.cancel()
                            web = null
                            step = SmsStep.REQUEST
                            code = ""
                            status = ""
                        }, enabled = !busy, singleLine = true, label = { Text("手机号") }, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone,
                                imeAction = if (step == SmsStep.REQUEST && seconds == 0) ImeAction.Send else ImeAction.Next),
                            keyboardActions = KeyboardActions(onSend = { requestCode() }))
                        OutlinedTextField(code, { code = it.filter { c -> c in '0'..'9' }.take(8) },
                            modifier = Modifier.fillMaxWidth().focusRequester(codeFocus), enabled = !busy && !challenge,
                            label = { Text("短信验证码") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword,
                                imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { submitCode() }),
                            visualTransformation = PasswordVisualTransformation(),
                            trailingIcon = {
                                if (!challenge) TextButton(
                                    modifier = Modifier.widthIn(min = 104.dp),
                                    enabled = !busy && seconds == 0 && number.isNotBlank(),
                                    onClick = { requestCode() },
                                ) {
                                    val a11y = if (seconds > 0) Modifier.semantics {
                                        contentDescription = "$seconds 秒后可重新获取验证码"
                                    } else Modifier
                                    Text(smsButtonText(step, seconds), modifier = a11y, maxLines = 1)
                                }
                            })
                        if (!busy && step == SmsStep.CODE) LaunchedEffect(Unit) {
                            codeFocus.requestFocus()
                            keyboard?.show()
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = rememberMe, enabled = !busy, onCheckedChange = { rememberMe = it })
                            Text("在此设备加密保存登录状态", style = MaterialTheme.typography.bodyMedium)
                        }
                        if (!challenge) {
                            Button(enabled = !busy && canSubmitSms(step, code), onClick = { submitCode() },
                                modifier = Modifier.fillMaxWidth()) { Text("确认登录") }
                        } else {
                            TextButton(enabled = !busy, onClick = { stop() }, modifier = Modifier.fillMaxWidth()) {
                                Text("返回短信登录")
                            }
                        }
                        HorizontalDivider()
                        if (!challenge) {
                            OutlinedButton(enabled = !busy, onClick = { openOfficial() }, modifier = Modifier.fillMaxWidth()) {
                                Text("红果官方短信登录（应用内）")
                            }
                        }
                        OutlinedButton(enabled = !busy, onClick = {
                            finishEditing()
                            scope.launch { scroll.scrollTo(0) }
                            val login = fresh()
                            number = ""
                            runAction("正在获取官网二维码…") {
                                val qrData = withContext(Dispatchers.IO) { login.qr() }
                                val data = qrData.image
                                val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                BitmapFactory.decodeByteArray(data, 0, data.size, info)
                                if (info.outWidth !in 1..2048 || info.outHeight !in 1..2048) throw AppError("二维码格式异常")
                                bitmap = BitmapFactory.decodeByteArray(data, 0, data.size) ?: throw AppError("二维码无法显示")
                                status = "请用另一台设备上的红果 App 扫码并确认"
                                val until = SystemClock.elapsedRealtime() + qrData.expiresIn * 1000L
                                while (true) {
                                    delay(2500)
                                    if (SystemClock.elapsedRealtime() >= until) throw AppError("二维码已过期，请重新获取")
                                    if (withContext(Dispatchers.IO) { login.poll() }) break
                                }
                                bitmap = null
                                status = "正在验证红果账号…"
                                account.connect(withContext(Dispatchers.IO) { login.credentials() }, rememberMe)
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text("获取登录二维码") }
                        Note("请勿向他人提供验证码或登录二维码。")
                    }
                }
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
            stop()
            number = ""
            runAction("正在退出…", true) { account.logout(); "已退出账号" }
        }) { Text("退出") } }, dismissButton = { TextButton(onClick = { signingOut = false }) { Text("取消") } })
}
