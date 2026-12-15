// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kadaliao.kaixinguo.model.HiddenShows
import com.kadaliao.kaixinguo.model.SeriesPage

private val reasons = listOf("AI感严重", "角色撞脸", "断更烂尾", "低俗猎奇", "剧情老套", "剧情憋屈")

@Composable
internal fun NotInterestedDialog(
    page: SeriesPage,
    cancel: () -> Unit,
    confirm: (allSeasons: Boolean, reason: String) -> Unit,
) {
    val seasons = page.seasons.orEmpty()
    val hasSeries = seasons.size > 1 && seasons.any { it.seriesId == page.id }
    var allSeasons by remember(page.id, hasSeries) { mutableStateOf(false) }
    var selected by remember(page.id) { mutableStateOf(emptySet<String>()) }
    var note by remember(page.id) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text("不感兴趣", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(page.series?.title.orEmpty(), style = MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceTile("这部剧", !allSeasons, Modifier.weight(1f)) { allSeasons = false }
                    if (hasSeries) {
                        ChoiceTile("同系列 · ${seasons.size} 季", allSeasons, Modifier.weight(1f)) { allSeasons = true }
                    }
                }
                Text("原因（选填）", fontWeight = FontWeight.SemiBold)
                for (group in reasons.chunked(2)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (reason in group) {
                            ChoiceTile(reason, reason in selected, Modifier.weight(1f), Role.Checkbox) {
                                selected = if (reason in selected) selected - reason else selected + reason
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = note, onValueChange = { if (it.length <= 120) note = it },
                    placeholder = { Text("其他原因（选填）") }, maxLines = 3, modifier = Modifier.fillMaxWidth(),
                )
                Note("只在本机生效，可在「我的 → 设置与备份 → 不感兴趣」恢复。")
            }
        },
        confirmButton = {
            Button(onClick = {
                val reason = (selected.toList() + note.trim()).filter { it.isNotBlank() }.joinToString("、")
                confirm(allSeasons, reason)
            }) { Text("确认并换剧") }
        },
        dismissButton = { TextButton(onClick = cancel) { Text("取消") } },
    )
}

@Composable
private fun ChoiceTile(text: String, selected: Boolean, modifier: Modifier, role: Role = Role.RadioButton, pick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Box(modifier.clip(shape)
        .background(if (selected) colors.primary.copy(alpha = .13f) else colors.surfaceContainerHighest)
        .border(1.dp, if (selected) colors.primary else colors.outlineVariant, shape)
        .selectable(selected, role = role, onClick = pick).heightIn(min = 44.dp).padding(4.dp),
        contentAlignment = Alignment.Center) {
        Text(text, color = if (selected) colors.primary else colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun HiddenShowsDialog(hidden: HiddenShows, close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text("不感兴趣") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Note("这里只影响本机推荐和刷剧，搜索、收藏和历史记录仍会保留。")
                if (hidden.list.isEmpty()) Text("暂无隐藏的剧")
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                    items(hidden.list, key = { it.id }) { show ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(show.title, fontWeight = FontWeight.Medium)
                                if (show.reason.isNotBlank()) Note(show.reason)
                            }
                            TextButton(onClick = { hidden.restore(show.id) }) { Text("恢复") }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("完成") } },
    )
}
