// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.kadaliao.kaixinguo.R
import dev.openhongguo.RankContent

@DrawableRes
private fun categoryIcon(name: String): Int = when (name.trim()) {
    "系列剧" -> R.drawable.rank_series
    "漫剧" -> R.drawable.rank_comic
    "真人剧" -> R.drawable.rank_cast
    "AI剧" -> R.drawable.rank_ai
    else -> R.drawable.rank_all
}

/** Categories come from the catalog. Keep long labels and large type readable by allowing scrolling. */
@Composable
internal fun RankCategories(contents: List<RankContent>, current: String, onSelect: (String) -> Unit) {
    if (contents.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val labelStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
    val measure = rememberTextMeasurer()
    val longest = with(LocalDensity.current) {
        contents.maxOf { measure.measure(it.name, labelStyle, maxLines = 1).size.width }.toDp()
    }
    val shape = RoundedCornerShape(13.dp)
    val selectedBrush = Brush.linearGradient(listOf(Color(0xFFE82A4E), Color(0xFFC81149)))
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(17.dp)).background(colors.surfaceContainer)
            .padding(4.dp),
    ) {
        val share = maxWidth / contents.size
        val inline = share >= longest + 50.dp
        val itemWidth = maxOf(share, longest + 10.dp, 52.dp)
        val start = contents.indexOfFirst { it.id == current }.coerceAtLeast(0)
        val state = rememberLazyListState(initialFirstVisibleItemIndex = if (itemWidth > share) start else 0)
        LazyRow(Modifier.fillMaxWidth().selectableGroup(), state = state) {
            items(contents, key = { it.id }) { item ->
                val selected = item.id == current
                val tint = if (selected) Color.White else colors.onSurfaceVariant
                Box(
                    Modifier.width(itemWidth).heightIn(min = if (inline) 48.dp else 62.dp)
                        .focusRing(colors.onSurface, shape)
                        .clip(shape)
                        .then(if (selected) Modifier.background(selectedBrush) else Modifier)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(item.id) })
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val content: @Composable () -> Unit = {
                        Icon(painterResource(categoryIcon(item.name)), null,
                            modifier = Modifier.size(if (inline) 20.dp else 22.dp), tint = tint)
                        Text(item.name, style = labelStyle, color = tint, maxLines = 1,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                    }
                    if (inline) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            content()
                        }
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            content()
                        }
                    }
                }
            }
        }
    }
}
