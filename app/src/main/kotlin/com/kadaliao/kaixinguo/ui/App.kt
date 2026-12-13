package com.kadaliao.kaixinguo.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kadaliao.kaixinguo.R
import com.kadaliao.kaixinguo.covers.CoverStore
import com.kadaliao.kaixinguo.model.AppModel
import com.kadaliao.kaixinguo.model.Card
import com.kadaliao.kaixinguo.playback.CastVideo

val LocalModel = staticCompositionLocalOf<AppModel> { error("no model") }
val LocalRouter = staticCompositionLocalOf<Router> { error("no router") }
val LocalCovers = staticCompositionLocalOf<CoverStore> { error("no covers") }
val LocalVideo = staticCompositionLocalOf<CastVideo> { error("no video") }

/** What tapping a card does in place of opening its series: in the player's search, play it. */
val LocalPlayCard = compositionLocalOf<((Card) -> Unit)?> { null }

/**
 * App is the app's tabs: a bar along the bottom on phones, a rail down the
 * side on tablets and unfolded phones; and over them, the player.
 */
@Composable
fun App(model: AppModel, router: Router, covers: CoverStore, video: CastVideo, inPip: Boolean) {
    CompositionLocalProvider(
        LocalModel provides model,
        LocalRouter provides router,
        LocalCovers provides covers,
        LocalVideo provides video,
    ) {
        val player = model.player
        val c = MaterialTheme.colorScheme
        val view = LocalView.current
        val light = c.background.luminance() > .5f
        if (!player.isPresented) SideEffect {
            val activity = view.context as? android.app.Activity
            activity?.window?.let { window ->
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = light
                controller.isAppearanceLightNavigationBars = light
                if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
            }
        }
        Box(Modifier.fillMaxSize().background(c.background)) {
            val wide = isWide()
            val lib = model.library
            val icon: @Composable (Tab) -> Unit = { t ->
                val on = router.tab == t
                Box {
                    Icon(painterResource(t.icon(on)), contentDescription = null,
                        modifier = Modifier.size(25.dp), tint = if (on) c.primary else c.onSurfaceVariant)
                    if (t == Tab.MINE && lib.updates.isNotEmpty()) {
                        Box(Modifier.align(Alignment.TopEnd).offset(x = 3.dp).size(7.dp)
                            .background(c.primary, androidx.compose.foundation.shape.CircleShape))
                    }
                }
            }
            val label: @Composable (Tab) -> Unit = { t ->
                val on = router.tab == t
                Text(t.label, color = if (on) c.primary else c.onSurfaceVariant,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
            }
            Row(Modifier.fillMaxSize().navigationBarsPadding().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
                if (wide) {
                    NavigationRail(Modifier.fillMaxHeight().statusBarsPadding().verticalScroll(rememberScrollState()),
                        containerColor = c.surfaceContainerLow, windowInsets = WindowInsets(0)) {
                        Spacer(Modifier.height(18.dp))
                        for (t in Tab.entries) NavigationRailItem(
                            selected = router.tab == t, onClick = { router.reselect(t) },
                            icon = { icon(t) }, label = { label(t) },
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Box(Modifier.weight(1f)) { TabHost(router) }
                    if (!wide) {
                        HorizontalDivider(color = c.outlineVariant.copy(alpha = .5f))
                        NavigationBar(containerColor = c.surfaceContainerLow, windowInsets = WindowInsets(0)) {
                            for (t in Tab.entries) NavigationBarItem(
                                selected = router.tab == t, onClick = { router.reselect(t) },
                                icon = { icon(t) }, label = { label(t) },
                            )
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = player.isPresented,
                enter = slideInVertically(tween(280)) { it },
                exit = slideOutVertically(tween(240)) { it },
            ) {
                CompositionLocalProvider(LocalContentColor provides Color.White) { PlayerScreen(inPip) }
            }
        }
        BackHandler(enabled = !player.isPresented && router.canGoBack) { router.back() }
    }
}

@DrawableRes
private fun Tab.icon(selected: Boolean): Int = when (this) {
    Tab.DISCOVER -> if (selected) R.drawable.nav_discover_selected else R.drawable.nav_discover
    Tab.RANK -> if (selected) R.drawable.nav_rank_selected else R.drawable.nav_rank
    Tab.NEW -> if (selected) R.drawable.nav_new_selected else R.drawable.nav_new
    Tab.SEARCH -> if (selected) R.drawable.nav_search_selected else R.drawable.nav_search
    Tab.MINE -> if (selected) R.drawable.nav_mine_selected else R.drawable.nav_mine
}

/** A page of a tab's stack, as the stack shows it. */
private data class Entry(val tab: Tab, val depth: Int, val route: Route?) {
    val key get() = Router.key(tab, depth, route)
}

/**
 * TabHost shows the page on top of the tab showing. Each page keeps its
 * state, as where its grid had scrolled to, while another covers it or
 * another tab shows, until it leaves its stack.
 */
@Composable
private fun TabHost(router: Router) {
    val holder = rememberSaveableStateHolder()
    DisposableEffect(holder) {
        router.forget = { holder.removeState(it) }
        onDispose { router.forget = null }
    }
    val tv = isTv()
    val stack = router.path(router.tab)
    val entry = Entry(router.tab, stack.size, stack.lastOrNull())
    AnimatedContent(
        targetState = entry,
        contentKey = { it.key },
        transitionSpec = {
            when {
                initialState.tab != targetState.tab || initialState.depth == targetState.depth ->
                    fadeIn(tween(150)) togetherWith fadeOut(tween(150))
                targetState.depth > initialState.depth ->
                    slideInHorizontally(tween(260)) { it } togetherWith
                        (slideOutHorizontally(tween(260)) { -it / 4 } + fadeOut(tween(260)))
                else ->
                    (slideInHorizontally(tween(260)) { -it / 4 } + fadeIn(tween(260))) togetherWith
                        slideOutHorizontally(tween(260)) { it }
            }
        },
        label = "pages",
    ) { e ->
        holder.SaveableStateProvider(e.key) {
            val focused = rememberSaveable { mutableStateOf<String?>(null) }
            // Pages without a Scaffold (including series details) inherit the tab's text color.
            CompositionLocalProvider(
                LocalFocusedCard provides focused.takeIf { tv },
                LocalContentColor provides MaterialTheme.colorScheme.onBackground,
            ) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    when (val r = e.route) {
                        null -> when (e.tab) {
                            Tab.DISCOVER -> DiscoverScreen()
                            Tab.RANK -> RankScreen()
                            Tab.NEW -> NewReleasesScreen()
                            Tab.MINE -> MineScreen()
                            Tab.SEARCH -> SearchScreen()
                        }
                        is Route.Series -> SeriesScreen(r.id)
                    }
                }
            }
        }
    }
}

/** StartFailed is what shows when the SDK could not start. */
@Composable
fun StartFailed(message: String) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("暂时无法启动短剧播放器", style = MaterialTheme.typography.titleMedium)
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

