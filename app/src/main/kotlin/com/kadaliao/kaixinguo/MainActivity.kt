package com.kadaliao.kaixinguo

import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.kadaliao.kaixinguo.model.AppModel
import com.kadaliao.kaixinguo.model.PlayerState
import com.kadaliao.kaixinguo.playback.PlaybackService
import com.kadaliao.kaixinguo.ui.App
import com.kadaliao.kaixinguo.ui.StartFailed
import com.kadaliao.kaixinguo.ui.Tab
import com.kadaliao.kaixinguo.ui.KaixinguoTheme
import com.kadaliao.kaixinguo.ui.Route
import kotlinx.coroutines.launch

/**
 * MainActivity is the app's one window. It opens `duanjuplayer://` links,
 * goes into picture in picture when the viewer leaves a playing episode,
 * and pauses the episode when they leave it any other way, to play it on
 * when they come back.
 */
class MainActivity : ComponentActivity() {
    private val app get() = application as KaixinguoApplication
    private val debuggable get() = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private var inPip by mutableStateOf(false)
    private var pipWanted = false
    private var controller: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val model = app.model
        setContent {
            KaixinguoTheme(model?.library?.theme ?: "system") {
                if (model == null) StartFailed(app.startError) else App(model, app.router, app.covers, app.cast, inPip)
            }
        }
        if (model == null) return
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { model.account.foregroundSync() }
        }
        // The launch's first window reopens the player where the viewer
        // left it, unless a link says where to go.
        val link = if (savedInstanceState == null) incoming(intent) else null
        model.reopenPlayer(open = link == null)
        link?.let { open(it, model) }
        // Debug builds take a television's description URL, for an emulator, whose network a search can't leave:
        // adb shell am start -n com.kadaliao.kaixinguo/.MainActivity --es kx_renderer http://10.0.2.2:8200/desc.xml
        if (debuggable) intent?.getStringExtra("kx_renderer")?.let { app.cast.add(it) }
        // Picture in picture follows the episode: on while it plays, here rather than on a television.
        lifecycleScope.launch {
            snapshotFlow {
                val p = model.player
                val wanted = p.isPresented && !p.paused && (p.state == PlayerState.Playing || p.state == PlayerState.Buffering) && app.cast.device == null
                wanted to app.video.aspect
            }.collect { (wanted, _) ->
                pipWanted = wanted
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setPip(wanted)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (debuggable) intent.getStringExtra("kx_renderer")?.let { app.cast.add(it) }
        val model = app.model ?: return
        incoming(intent)?.let { open(it, model) }
    }

    override fun onStart() {
        super.onStart()
        // Connecting to the session starts its service, which keeps the
        // episode playing with the screen off.
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controller = MediaController.Builder(this, token).buildAsync()
        // Coming back plays on the episode that played as the viewer left.
        app.model?.player?.returnToApp()
    }

    override fun onStop() {
        super.onStop()
        controller?.let { MediaController.releaseFuture(it) }
        controller = null
        val model = app.model ?: return
        // Leaving the app pauses the episode, unless picture in picture
        // shows it, or the screen merely went off.
        val interactive = getSystemService(PowerManager::class.java)?.isInteractive ?: true
        if (!isInPictureInPictureMode && interactive) model.player.leaveApp()
        app.saveSession()
        model.flush() // what was saved last reaches the disk
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Before Android 12 the app starts picture in picture itself.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && pipWanted && canPip()) {
            runCatching { enterPictureInPictureMode(pipParams(true)) }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        val player = app.model?.player ?: return
        player.inPictureInPicture = isInPictureInPictureMode
        // Closing the window stops the episode; the app, back, shows what the viewer was browsing.
        if (!isInPictureInPictureMode && lifecycle.currentState == Lifecycle.State.CREATED) player.leave()
    }

    private fun canPip() = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun setPip(wanted: Boolean) {
        if (!canPip()) return
        runCatching { setPictureInPictureParams(pipParams(wanted)) }
    }

    private fun pipParams(autoEnter: Boolean): PictureInPictureParams {
        // The system takes ratios between 1:2.39 and 2.39:1.
        val ratio = app.video.aspect.coerceIn(1 / 2.39f + 0.001f, 2.39f - 0.001f)
        val b = PictureInPictureParams.Builder().setAspectRatio(Rational((ratio * 10000).toInt(), 10000))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            b.setAutoEnterEnabled(autoEnter).setSeamlessResizeEnabled(false)
        }
        return b.build()
    }

    /**
     * Opens a link: duanjuplayer://series/<id>, duanjuplayer://play/<id>?episode=<n>,
     * duanjuplayer://search?q=<words>, or a tab, as duanjuplayer://rank.
     */
    private fun incoming(intent: Intent?): Uri? {
        if (intent == null) return null
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.take(4096)?.trim().orEmpty()
            if (text.isBlank()) return null
            val series = com.kadaliao.kaixinguo.model.shareId(text)
            if (series != null) return Uri.parse("duanjuplayer://series/" + series)
            val title = Regex("《([^》]{1,100})》").find(text)?.groupValues?.get(1) ?: text.take(100)
            return Uri.Builder().scheme("duanjuplayer").authority("search").appendQueryParameter("q", title).build()
        }
        return intent.data?.takeIf { it.scheme == "duanjuplayer" && it.isHierarchical }
    }

    private fun open(uri: Uri, model: AppModel) {
        if (uri.scheme != "duanjuplayer") return
        val router = app.router
        val id = uri.pathSegments.firstOrNull()?.takeIf { it.matches(Regex("[0-9]{1,24}")) }
        if (uri.host == "play") {
            if (id == null) return
            val n = uri.getQueryParameter("episode")?.toIntOrNull()
            if (n != null && n in 1..100000) model.player.play(id, n) else model.playSeason(id)
            return
        }
        // The other links show a page, which the player would cover.
        if (model.player.isPresented) model.player.leave()
        when (uri.host) {
            "series" -> if (id != null) router.open(Route.Series(id))
            "discover" -> { router.select(Tab.DISCOVER); router.reselect(Tab.DISCOVER) }
            "rank" -> router.select(Tab.RANK)
            "new" -> router.select(Tab.NEW)
            "mine" -> router.select(Tab.MINE)
            "search" -> {
                router.select(Tab.SEARCH)
                router.reselect(Tab.SEARCH)
                uri.getQueryParameter("q")?.let { router.search(it.take(100)) }
            }
        }
    }
}
