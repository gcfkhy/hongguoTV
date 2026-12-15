@file:OptIn(ExperimentalMaterial3Api::class)

package com.kadaliao.kaixinguo.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kadaliao.kaixinguo.model.Card
import com.kadaliao.kaixinguo.model.Feed
import com.kadaliao.kaixinguo.model.Watch
import com.kadaliao.kaixinguo.model.dayLabel
import com.kadaliao.kaixinguo.model.friendly
import com.kadaliao.kaixinguo.model.todayKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** DiscoverScreen is the recommended series. */
@Composable
fun DiscoverScreen() {
    val model = LocalModel.current
    // A TV's remote can't pull the grid down: it refreshes from the bar instead.
    // The button sits at the bar's far end, which up from the posters on the
    // left would miss for the rail beside them: up out of the grid, from any
    // of its top row, goes to the button.
    val tv = isTv()
    val refreshButton = remember { FocusRequester() }
    val upToRefresh = if (!tv) Modifier else Modifier.focusProperties {
        onExit = { if (requestedFocusDirection == FocusDirection.Up) runCatching { refreshButton.requestFocus() } }
    }.focusGroup()
    val grid = rememberLazyGridState()
    val refresh: suspend () -> Unit = {
        val first = model.home.cards.firstOrNull()?.id
        model.home.refresh(merging = true)
        // The grid would otherwise follow the old first poster by its key.
        if (model.home.cards.firstOrNull()?.id != first) grid.requestScrollToItem(0)
    }
    Page("短剧播放器", actions = {
        val router = LocalRouter.current
        RefreshButton(model.home, Modifier.focusRequester(refreshButton), refresh)
        QuickSearch(router)
    }) {
        Box(upToRefresh.fillMaxSize()) {
            Discovery(model, grid, refresh)
        }
    }
}

/**
 * RefreshButton fetches a feed's first page again, for a remote that can't
 * pull its grid down. It turns into a spinner while the feed loads, and stays
 * there to be pressed, so the focus doesn't jump away from it. With the
 * focus it is ringed, as the player's buttons are.
 */
@Composable
private fun RefreshButton(feed: Feed, modifier: Modifier = Modifier, refresh: suspend () -> Unit) {
    val model = LocalModel.current
    IconButton(onClick = { if (!feed.loading) model.scope.launch { refresh() } }, modifier.focusRing(MaterialTheme.colorScheme.onSurface, CircleShape)) {
        if (feed.loading) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            Icon(Icons.Filled.Refresh, contentDescription = "刷新")
        }
    }
}

/** RankScreen is the charts: a kind of series, and its boards. */
@Composable
fun RankScreen() {
    val model = LocalModel.current
    Page("排行榜") {
        val feed = model.rankFeed
        FeedKey(feed) {
            FeedGrid(feed, "这个榜单暂时是空的", refresh = { feed.refresh(merging = false) }) { RankControls() }
        }
    }
}

@Composable
private fun RankControls() {
    val model = LocalModel.current
    val contents = model.chartContents
    if (contents.isEmpty()) return
    Column(Modifier.padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (contents.size > 1) {
            RankCategories(contents, model.currentRankContent) { category ->
                model.rankContent = category
                model.rankBoard = ""
            }
        }
        val boards = model.rankBoards
        ChipRow(selected = boards.indexOfFirst(model::boardIsOn)) {
            items(boards, key = { it.id }) { b ->
                Chip(b.name, model.boardIsOn(b)) { model.rankBoard = b.id }
            }
        }
    }
}

/** NewReleasesScreen is the calendar of new series, a week either side. */
@Composable
fun NewReleasesScreen() {
    val model = LocalModel.current
    Page("新剧上线") {
        val feed = model.newFeed
        FeedKey(feed) {
            FeedGrid(feed, "这一天没有新剧", refresh = { feed.refresh(merging = false) }) {
                val dates = model.newDates
                if (dates.isNotEmpty()) {
                    val today = todayKey()
                    ChipRow(selected = dates.indexOfFirst(model::dayIsOn), modifier = Modifier.padding(bottom = 4.dp)) {
                        items(dates, key = { it }) { d ->
                            Chip(dayLabel(d, today), model.dayIsOn(d)) { model.chooseDay(d) }
                        }
                    }
                }
            }
        }
    }
}

/** SearchScreen searches the series; before a search, it shows what people search for. */
@Composable
fun SearchScreen() {
    val model = LocalModel.current
    val router = LocalRouter.current
    val focusManager = LocalFocusManager.current
    var suggestions by remember { mutableStateOf(emptyList<String>()) }
    var focused by remember { mutableStateOf(false) }
    val query = router.searchQuery
    LaunchedEffect(router.searchText) {
        val text = router.searchText
        if (text.isEmpty()) router.searchQuery = ""
        if (text.isEmpty() || text == router.searchQuery || "://" in text) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(300)
        suggestions = model.suggestions(text)
    }
    fun submit(s: String) {
        val id = com.kadaliao.kaixinguo.model.shareId(s)
        if (id != null) {
            router.open(Route.Series(id))
            focusManager.clearFocus()
            suggestions = emptyList()
            return
        }
        router.search(s)
        model.searchAgain(s)
        suggestions = emptyList()
        focusManager.clearFocus()
    }
    Scaffold(
        topBar = {
            Row(Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                SearchField(
                    router.searchText,
                    { router.searchText = it },
                    { submit(router.searchText) },
                    Modifier.weight(1f).onFocusChanged { focused = it.isFocused },
                )
            }
        },
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                suggestions.isNotEmpty() && router.searchText != query && focused -> SuggestionList(suggestions) { submit(it) }
                query.isEmpty() -> HotView()
                else -> {
                    val feed = model.searchFeed(query)
                    FeedKey(feed) { FeedGrid(feed, "没有找到“$query”相关的短剧，换个词试试") }
                }
            }
        }
    }
}

/** HotView is the hot-search boards. */
@Composable
fun HotView() {
    val model = LocalModel.current
    LaunchedEffect(Unit) { model.loadHot() }
    val hot = model.hot
    val error = model.hotError
    when {
        hot != null -> Refreshable({ model.reloadHot() }) {
            CardGrid {
                hot.boards.filter { it.items.isNotEmpty() }.forEachIndexed { bi, b ->
                    line("board$bi") {
                        Text(b.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
                    }
                    itemsIndexed(b.items, key = { i, _ -> "$bi/$i" }) { _, it ->
                        CardView(
                            Card(
                                it.seriesId, it.title, it.coverUrl,
                                sub = it.searchScore.ifEmpty { it.heat },
                                rank = it.position, episodes = it.episodeCount,
                            ),
                        )
                    }
                }
            }
        }
        error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            ErrorState(friendly(error)) { model.loadHot(force = true) }
        }
        else -> Spinner()
    }
}
