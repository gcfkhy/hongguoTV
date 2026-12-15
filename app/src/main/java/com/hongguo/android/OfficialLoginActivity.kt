// SPDX-License-Identifier: GPL-3.0-only
// From OOIUa/hongguo-android at da69d7babb88584ffd2f80e77494f93bafc6e1d7.
// Duanju Mobile, 2026-12-13. Show the site and verification instructions, handle missing WebView, allow screenshots.
package com.hongguo.android

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.ByteArrayInputStream

/**
 * Private, in-app official login. Manifest MUST assign this Activity to :official_login.
 * No other app component creates a WebView; API 26–27 therefore also have one profile owner.
 * API 28+ uses a separate data directory. Every entry begins with an empty browser profile;
 * every exit clears cookies/storage, destroys the WebView and ends this dedicated process.
 */
class OfficialLoginActivity : ComponentActivity() {
    private var browser: WebView? = null
    private lateinit var status: TextView
    private lateinit var complete: Button
    private lateinit var openLogin: Button
    private var phoneStyle = false
    private var rememberLogin = false
    private lateinit var cover: TextView
    private var pageFailed = false
    private var pagePrepared = false
    private lateinit var progress: ProgressBar
    private var closing = false
    private var storageReady = false
    private var dialogGeneration = 0
    private var waitingForLoginUi = true
    private var handoff: SessionHandoff? = null
    private var instanceGeneration = 0L
    private var activityRegistered = false
    private val mainHandler = Handler(Looper.getMainLooper())

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null)
        phoneStyle = resources.configuration.smallestScreenWidthDp < 600
        rememberLogin = intent.getBooleanExtra(REMEMBER, false)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (phoneStyle) {
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
        instanceGeneration = ++processGeneration
        activeActivities++
        activityRegistered = true
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { closeLogin(null) }
        })
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        setResult(RESULT_CANCELED)
        // This must happen before CookieManager/WebView initializes the browser engine.
        if (Build.VERSION.SDK_INT >= 28 && !webProfileConfigured) {
            if (runCatching { WebView.setDataDirectorySuffix("official-account-login") }.isFailure) {
                unavailable()
                return
            }
            webProfileConfigured = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(if (phoneStyle) PHONE_SURFACE else Color.rgb(252, 248, 244))
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        bar.addView(Button(this).apply {
            text = "返回"
            contentDescription = "取消官网登录"
            styleLoginButton(this)
            setOnClickListener { closeLogin(null) }
        })
        bar.addView(TextView(this).apply {
            text = "红果官方登录\nhongguoduanju.com"
            textSize = 13f
            setTextColor(if (phoneStyle) Color.WHITE else Color.rgb(41, 36, 33))
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            gravity = android.view.Gravity.CENTER
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        complete = Button(this).apply {
            text = "完成登录"
            contentDescription = "完成官网登录并确认账号"
            isEnabled = false
            styleLoginButton(this, prominent = true)
            setOnClickListener { finishWithOfficialSession() }
        }
        bar.addView(complete)
        root.addView(bar)
        status = TextView(this).apply {
            text = "第三方客户端，请仅登录本人账号。"
            textSize = 13f
            setTextColor(if (phoneStyle) Color.LTGRAY else Color.rgb(107, 98, 92))
            setPadding(dp(12), dp(2), dp(12), dp(6))
        }
        root.addView(status)
        openLogin = Button(this).apply {
            text = "重开表单"
            contentDescription = "打开官网的手机号或扫码登录窗口"
            isEnabled = false
            styleLoginButton(this)
            setOnClickListener {
                waitingForLoginUi = true
                openOfficialLoginDialog(++dialogGeneration, 0)
            }
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progressTintList = ColorStateList.valueOf(Color.rgb(201, 68, 38))
        }
        root.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))
        val view = runCatching { WebView(this) }.getOrNull() ?: run {
            unavailable()
            return
        }
        browser = view
        val panel = FrameLayout(this)
        panel.addView(view)
        cover = TextView(this).apply {
            text = "正在打开红果官方登录…"
            gravity = android.view.Gravity.CENTER
            textSize = 16f
            setTextColor(if (phoneStyle) Color.WHITE else Color.rgb(41, 36, 33))
            setBackgroundColor(if (phoneStyle) PHONE_SURFACE else Color.rgb(252, 248, 244))
            isClickable = true
            setOnClickListener { if (pageFailed) loadOfficialPage(view) }
            panel.addView(this)
        }
        root.addView(panel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val options = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
            addView(CheckBox(this@OfficialLoginActivity).apply {
                text = "加密保存登录"
                textSize = 13f
                contentDescription = "在此设备加密保存登录状态"
                setTextColor(if (phoneStyle) Color.WHITE else Color.rgb(41, 36, 33))
                buttonTintList = ColorStateList.valueOf(if (phoneStyle) Color.LTGRAY else Color.rgb(107, 98, 92))
                isChecked = rememberLogin
                setOnCheckedChangeListener { _, checked -> rememberLogin = checked }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(openLogin)
        }
        root.addView(options)
        ViewCompat.setOnApplyWindowInsetsListener(root) { container, insets ->
            val types = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                WindowInsetsCompat.Type.ime()
            val padding = insets.getInsets(types)
            container.setPadding(padding.left, padding.top, padding.right, padding.bottom)
            val typing = insets.isVisible(WindowInsetsCompat.Type.ime())
            options.visibility = if (typing) View.GONE else View.VISIBLE
            status.visibility = if (typing && !pageFailed) View.GONE else View.VISIBLE
            insets
        }
        setContentView(root)

        with(view.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mediaPlaybackRequiresUserGesture = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            saveFormData = false
            safeBrowsingEnabled = true
            userAgentString = com.hongguo.account.protocol.WebLogin.USER_AGENT
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
        }
        view.isSaveEnabled = false
        view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
            }
            override fun onPermissionRequest(request: PermissionRequest?) { request?.deny() }
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val allowed = request != null && isAllowedFrameNavigation(request.url, request.isForMainFrame)
                if (!allowed && request?.isForMainFrame == true) showStatus("请在红果官网内完成登录，可返回重试。")
                return !allowed
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                val allowed = url != null && isOfficialNavigation(Uri.parse(url))
                if (!allowed) showStatus("请在红果官网内完成登录，可返回重试。")
                return !allowed
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if (request == null || request.url.scheme != "https" ||
                    (request.isForMainFrame && !isOfficialNavigation(request.url))) return blockedResponse()
                // HTTPS assets/challenges may use official CDNs. Third-party cookies are disabled;
                // The login page and the user-confirmed session use the same official origin.
                return null
            }

            override fun onPageStarted(view: WebView?, url: String?, icon: android.graphics.Bitmap?) {
                dialogGeneration++
                pagePrepared = false
                pageFailed = false
                openLogin.isEnabled = false
                complete.isEnabled = false
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                preparePage(view, url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                preparePage(view, url)
            }

            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                handler?.cancel()
                showStatus("官网安全连接未成功，请稍后重试。")
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) pageError()
            }

            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                if (request?.isForMainFrame == true) pageError()
            }

            override fun onFormResubmission(view: WebView?, dontResend: android.os.Message?, resend: android.os.Message?) {
                dontResend?.sendToTarget()
                showStatus("请在页面中重新确认本次操作。")
            }
        }
        view.setDownloadListener { _, _, _, _, _ -> showStatus("请在当前官网页面完成登录。") }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, false)
            removeAllCookies {
                flush()
                WebStorage.getInstance().deleteAllData()
                if (!closing && !isFinishing) {
                    storageReady = true
                    view.clearCache(true)
                    view.clearHistory()
                    loadOfficialPage(view)
                }
            }
        }
    }

    private fun loadOfficialPage(view: WebView) {
        if (closing || !storageReady) return
        pageFailed = false
        pagePrepared = false
        waitingForLoginUi = true
        cover.apply {
            text = "正在打开红果官方登录…"
            visibility = View.VISIBLE
            showStatus("第三方客户端，请仅登录本人账号。")
            // Never leave a slow or changed website hidden behind a loading screen.
            mainHandler.removeCallbacks(revealPage)
            mainHandler.postDelayed(revealPage, 10_000)
        }
        view.loadUrl(OFFICIAL_ORIGIN)
    }

    private val revealPage = Runnable {
        if (!closing && !pageFailed && cover.visibility == View.VISIBLE) {
            cover.visibility = View.GONE
            complete.isEnabled = pagePrepared
            showStatus("网页加载较慢，请稍候或返回重试。")
        }
    }

    private fun pageError() {
        if (closing) return
        pageFailed = true
        dialogGeneration++
        openLogin.isEnabled = false
        complete.isEnabled = false
        mainHandler.removeCallbacks(revealPage)
        cover.apply {
            text = "红果登录页未能加载\n\n点此重试"
            visibility = View.VISIBLE
        }
        showStatus("请检查网络，点下方页面重试。")
    }

    private fun preparePage(view: WebView?, url: String?) {
        if (closing || !storageReady || pageFailed || pagePrepared || view == null ||
            url == null || !isOfficialNavigation(Uri.parse(url)) || view.url != url) return
        pagePrepared = true
        applyLayout(view)
        complete.isEnabled = cover.visibility != View.VISIBLE
        openLogin.isEnabled = true
        if (waitingForLoginUi) {
            val page = ++dialogGeneration
            mainHandler.postDelayed({ openOfficialLoginDialog(page, 0) }, 100L)
        }
    }

    private fun unavailable() {
        closing = true
        setResult(WEBVIEW_UNAVAILABLE)
        finish()
    }

    private fun applyLayout(view: WebView) {
        if (closing || !storageReady || view.url?.let { isOfficialNavigation(Uri.parse(it)) } != true) return
        // Keep the login dialog and site-owned verification layers in the same viewport.
        view.evaluateJavascript(LoginScripts.desktopViewport, null)
    }

    private fun finishWithOfficialSession() {
        val view = browser ?: return
        if (closing || !storageReady || view.url?.let { isOfficialNavigation(Uri.parse(it)) } != true) return
        val cookie = CookieManager.getInstance().getCookie(OFFICIAL_ORIGIN).orEmpty()
        val hasSession = cookie.length in 1..MAX_COOKIE_CHARS && cookie.split(';').any {
            val name = it.substringBefore('=').trim()
            name in setOf("sessionid", "sessionid_ss") && it.substringAfter('=', "").isNotBlank()
        }
        if (!hasSession) {
            WindowCompat.getInsetsController(window, view).hide(WindowInsetsCompat.Type.ime())
            showStatus("请先在下方登录红果，成功后再点「完成登录」。")
            return
        }
        // The main process still verifies the profile. A browser cookie is never UI login success.
        closeLogin(cookie)
    }

    // The page may finish before its login UI is ready. Only request the site's dialog.
    // Never fill, solve or submit a form. Any navigation invalidates delayed UI work.
    private fun openOfficialLoginDialog(page: Int, attempt: Int) {
        val view = browser ?: return
        fun ready() = !closing && storageReady && waitingForLoginUi && page == dialogGeneration &&
            browser === view && view.url?.let { isOfficialNavigation(Uri.parse(it)) } == true
        if (!ready()) return
        openLogin.isEnabled = false
        if (cover.visibility != View.VISIBLE) showStatus("正在打开红果官方登录表单…")
        view.evaluateJavascript(LoginScripts.openDialog, null)
        mainHandler.postDelayed({
            if (!ready()) return@postDelayed
            view.evaluateJavascript(LoginScripts.dialogVisible) { visible ->
                if (ready()) {
                    if (visible != "true" && attempt < 3) {
                        val delay = 350L * (attempt + 1)
                        mainHandler.postDelayed({ openOfficialLoginDialog(page, attempt + 1) }, delay)
                    } else {
                        mainHandler.removeCallbacks(revealPage)
                        cover.visibility = View.GONE
                        openLogin.isEnabled = true
                        complete.isEnabled = true
                        waitingForLoginUi = false
                        showStatus(if (visible == "true")
                            "可双指缩放网页，登录成功后点「完成登录」。"
                        else "未显示登录框时，请点下方「重开表单」。")
                    }
                }
            }
        }, 400L)
    }

    private fun showStatus(message: String) {
        runOnUiThread { if (!closing) status.text = message }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        mainHandler.post {
            browser?.let { applyLayout(it) }
        }
    }

    private fun closeLogin(cookie: String?) {
        if (closing) return
        closing = true
        complete.isEnabled = false
        openLogin.isEnabled = false
        browser?.stopLoading()
        browser?.settings?.javaScriptEnabled = false
        val manager = CookieManager.getInstance()
        manager.removeAllCookies {
            manager.flush()
            WebStorage.getInstance().deleteAllData()
            browser?.apply {
                clearCache(true)
                clearHistory()
                clearFormData()
            }
            if (cookie != null) {
                val transfer = SessionHandoff(cookie) {
                    scheduleIdleTermination(300)
                }
                handoff = transfer
                // Only an opaque, live Binder handle enters ActivityResult/SavedState, never a cookie.
                val result = handoffIntent(transfer).putExtra(REMEMBER, rememberLogin)
                setResult(RESULT_OK, result)
            }
            finish()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        // No URL, WebView state, cookie, or form field is persisted by the Activity.
        super.onSaveInstanceState(outState)
        outState.clear()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(revealPage)
        browser?.let { view ->
            view.stopLoading()
            view.settings.javaScriptEnabled = false
            (view.parent as? ViewGroup)?.removeView(view)
            view.removeAllViews()
            view.destroy()
        }
        browser = null
        if (activityRegistered) {
            activeActivities = (activeActivities - 1).coerceAtLeast(0)
            activityRegistered = false
        }
        if (storageReady && processGeneration == instanceGeneration && activeActivities == 0) {
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                WebStorage.getInstance().deleteAllData()
            }
        }
        super.onDestroy()
        // Keep the one-use handoff alive until the parent consumes it, or for at most 30 seconds.
        // No WebView or cookie store remains active while the result waits for the parent lifecycle.
        if (isFinishing && isDedicatedLoginProcess()) {
            val delay = if (handoff == null) 300L else 30_000L
            scheduleIdleTermination(delay, handoff)
        }
    }

    private fun scheduleIdleTermination(delayMillis: Long, transfer: SessionHandoff? = null) {
        val closedGeneration = instanceGeneration
        mainHandler.postDelayed({
            transfer?.discard()
            // A quick reopen or configuration replacement owns a newer generation. Old timers
            // may discard their own handoff but must neither kill nor clear that newer session.
            if (activeActivities == 0 && processGeneration == closedGeneration && isDedicatedLoginProcess()) {
                Process.killProcess(Process.myPid())
            }
        }, delayMillis)
    }

    private fun isDedicatedLoginProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) android.app.Application.getProcessName()
        else (getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.runningAppProcesses
            ?.firstOrNull { it.pid == Process.myPid() }?.processName
        return name == "$packageName:official_login"
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun styleLoginButton(button: Button, prominent: Boolean = false) {
        val accent = if (phoneStyle) Color.rgb(211, 18, 63) else Color.rgb(201, 68, 38)
        val muted = if (phoneStyle) Color.LTGRAY else Color.rgb(107, 98, 92)
        val background = if (phoneStyle) Color.rgb(47, 49, 49) else Color.rgb(245, 237, 229)
        button.isAllCaps = false
        button.textSize = 14f
        button.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        button.minHeight = dp(48)
        button.minWidth = 0
        button.minimumWidth = 0
        val horizontal = dp(if (phoneStyle) 10 else 12)
        button.setPadding(horizontal, dp(4), horizontal, dp(4))
        button.background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(background)
        }
        val states = arrayOf(intArrayOf(android.R.attr.state_enabled), intArrayOf())
        button.backgroundTintList = ColorStateList(states, intArrayOf(if (prominent) accent else background, background))
        button.setTextColor(ColorStateList(states, intArrayOf(if (prominent || phoneStyle) Color.WHITE else accent, muted)))
    }

    companion object {
        const val WEBVIEW_UNAVAILABLE = RESULT_FIRST_USER
        internal const val REMEMBER = "com.hongguo.android.REMEMBER"
        private const val PHONE_SURFACE = 0xff222424.toInt()
        private const val RESULT_SESSION = "com.hongguo.android.OFFICIAL_LOGIN_SESSION"
        private const val HANDOFF_INTERFACE = "com.hongguo.android.OfficialLoginHandoff"
        private const val OFFICIAL_ORIGIN = "https://hongguoduanju.com/"
        private const val MAX_COOKIE_CHARS = 65536
        private var webProfileConfigured = false
        private var processGeneration = 0L
        private var activeActivities = 0

        internal fun consumeCookie(result: Intent?): String? {
            val endpoint = result?.extras?.getBinder(RESULT_SESSION) ?: return null
            val request = Parcel.obtain()
            val response = Parcel.obtain()
            return try {
                request.writeInterfaceToken(HANDOFF_INTERFACE)
                if (!endpoint.transact(IBinder.FIRST_CALL_TRANSACTION, request, response, 0)) return null
                response.readException()
                response.readString()?.takeIf { it.isNotBlank() && it.length <= MAX_COOKIE_CHARS }
            } catch (_: Exception) {
                null // A dead/expired handoff always requires a fresh user login.
            } finally {
                request.recycle()
                response.recycle()
                result.removeExtra(RESULT_SESSION)
            }
        }

        private fun handoffIntent(endpoint: IBinder) = Intent().putExtras(Bundle().apply {
            putBinder(RESULT_SESSION, endpoint)
        })

        internal fun isOfficialNavigation(uri: Uri): Boolean =
            uri.scheme == "https" && uri.host == "hongguoduanju.com" &&
                (uri.port == -1 || uri.port == 443) && uri.userInfo == null

        /** A challenge can navigate its HTTPS iframe; only the top document owns login cookies. */
        internal fun isAllowedFrameNavigation(uri: Uri, mainFrame: Boolean): Boolean =
            if (mainFrame) isOfficialNavigation(uri)
            else uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null

        private fun blockedResponse() = WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    private class SessionHandoff(cookie: String, private val consumed: () -> Unit) : Binder() {
        private var value: String? = cookie
        private val expiresAt = SystemClock.elapsedRealtime() + 30_000L

        @Synchronized fun discard() { value = null }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(HANDOFF_INTERFACE)
            if (Binder.getCallingUid() != Process.myUid()) throw SecurityException("Private login handoff")
            val cookie = synchronized(this) {
                val found = value.takeIf { SystemClock.elapsedRealtime() <= expiresAt }
                value = null
                found
            }
            reply?.writeNoException()
            reply?.writeString(cookie)
            consumed()
            return true
        }
    }
}
