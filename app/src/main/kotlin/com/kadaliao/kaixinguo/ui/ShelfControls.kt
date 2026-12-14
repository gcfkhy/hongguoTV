// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kadaliao.kaixinguo.model.*

@Composable
internal fun LibraryTabs(current: ShelfTab, updates: Int, onSelect: (ShelfTab) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 9.dp).selectableGroup()) {
        ShelfTab.entries.forEach { tab ->
            val on = tab == current
            Column(Modifier.weight(1f).heightIn(min = 52.dp).clip(MaterialTheme.shapes.medium)
                .selectable(on, role = Role.Tab) { onSelect(tab) }.padding(top = 9.dp, bottom = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box {
                    Text(tab.title, fontSize = 18.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                        color = if (on) c.onBackground else c.onSurfaceVariant, maxLines = 1)
                    if (updates > 0 && tab == ShelfTab.FOLLOWING) {
                        Box(Modifier.align(Alignment.TopEnd).offset(x = 6.dp).size(6.dp).background(c.primary, CircleShape))
                    }
                }
                Spacer(Modifier.height(5.dp))
                Box(Modifier.size(24.dp, 3.dp).background(if (on) c.primary else Color.Transparent, CircleShape))
            }
        }
    }
}

@Composable
internal fun ShelfChoices(labels: List<String>, selected: Int, compact: Boolean = false, choose: (Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    val shape = if (compact) RoundedCornerShape(8.dp) else CircleShape
    LazyRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        itemsIndexed(labels) { index, text ->
            val on = index == selected
            val fill = when {
                !on -> c.surfaceContainer
                compact -> c.primary.copy(alpha = 0.10f)
                else -> Color(0xFFE61E4D)
            }
            val ink = when {
                !on -> c.onSurfaceVariant
                compact -> c.primary
                else -> Color.White
            }
            Box(Modifier.heightIn(min = 40.dp).selectable(on, role = Role.RadioButton) { choose(index) },
                contentAlignment = Alignment.Center) {
                Text(text, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1, color = ink, modifier = Modifier.widthIn(max = 156.dp)
                        .clip(shape).background(fill).border(0.8.dp, if (on) c.primary else c.outlineVariant, shape)
                        .padding(horizontal = if (compact) 12.dp else 10.dp, vertical = 6.dp),
                    overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun FolderPicker(moving: Boolean, folders: List<String>, dismiss: () -> Unit, choose: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = dismiss, title = { Text(if (moving) "移入收藏夹" else "收藏夹") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (moving) OutlinedTextField(name, { name = it.take(24) }, label = { Text("新建收藏夹") }, singleLine = true)
                else Note("在「管理」中选择收藏的剧，即可新建或更换本机收藏夹。")
                for (folder in listOf("") + folders) {
                    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable { choose(folder) }
                        .heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.primary)
                        Text(folder.ifEmpty { "未分组" })
                    }
                }
            }
        }, confirmButton = {
            if (moving) TextButton(onClick = { choose(name.trim()) }, enabled = name.isNotBlank()) { Text("新建并移入") }
        }, dismissButton = { TextButton(onClick = dismiss) { Text("取消") } })
}

@Composable
internal fun BoxScope.ShelfPoster(row: ShelfEntry) {
    val f = row.item
    if (f.cover.isBlank()) {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Outlined.Theaters, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(34.dp))
            Text("暂无封面", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        }
    }
    if (f.season > 0) Text("第" + f.season + "季", color = Color.White, fontSize = 11.sp,
        modifier = Modifier.align(Alignment.TopStart).padding(7.dp).background(Color.Black.copy(alpha = 0.58f),
            RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
    if (row.badge.isNotBlank()) {
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD9000000))))
            .padding(start = 8.dp, end = 5.dp, top = 19.dp, bottom = 7.dp)) {
            Text(row.badge, color = Color.White, fontWeight = FontWeight.Medium,
                fontSize = 11.sp, lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
