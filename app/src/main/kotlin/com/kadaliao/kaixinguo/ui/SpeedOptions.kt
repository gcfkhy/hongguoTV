// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kadaliao.kaixinguo.model.Player

/** Both menus share the same presets. Use wider rows on short landscape screens. */
@Composable
internal fun SpeedOptions(player: Player, custom: () -> Unit, done: () -> Unit) {
    val config = LocalConfiguration.current
    val compact = config.screenHeightDp < 440 && config.screenWidthDp >= 460
    val columns = if (compact) 4 else 2
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(9.dp)
    val other = player.speed !in Player.speeds
    Column(Modifier.width(if (compact) 304.dp else 196.dp).padding(horizontal = 8.dp).selectableGroup()) {
        for (row in Player.speeds.chunked(columns)) {
            Row(Modifier.fillMaxWidth()) {
                for (rate in row) {
                    val selected = player.speed == rate
                    Box(Modifier.weight(1f).heightIn(min = if (compact) 40.dp else 46.dp)
                        .clip(shape).background(if (selected) colors.primary.copy(alpha = 0.14f) else colors.surface.copy(alpha = 0f))
                        .selectable(selected, role = Role.RadioButton, onClick = {
                            player.chooseSpeed(rate)
                            done()
                        }), contentAlignment = Alignment.Center) {
                        Text(rate.toString() + "x", color = if (selected) colors.primary else colors.onSurface,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                    }
                }
                if (row.size < columns) Spacer(Modifier.weight((columns - row.size).toFloat()))
            }
        }
        TextButton(onClick = custom, shape = shape,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp).border(1.dp, if (other) colors.primary else colors.outlineVariant, shape)) {
            Text(if (other) "自定义 · " + player.speed + "x" else "自定义",
                color = if (other) colors.primary else colors.onSurface)
        }
    }
}

@Composable
internal fun CustomSpeedDialog(player: Player, close: () -> Unit) {
    val focus = remember { FocusRequester() }
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        val value = player.speed.toString()
        mutableStateOf(TextFieldValue(value, TextRange(0, value.length)))
    }
    val rate = Player.customSpeed(field.text)
    fun applyRate() {
        if (rate == null) return
        player.chooseSpeed(rate)
        close()
    }
    @Composable fun editor(modifier: Modifier) {
        OutlinedTextField(field, { field = it }, modifier = modifier.focusRequester(focus),
            label = { Text("播放速度") }, suffix = { Text("倍") }, singleLine = true,
            supportingText = { Text("0.25 至 4 倍，最多两位小数") },
            isError = rate == null && field.text.isNotEmpty(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { applyRate() }))
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
    val config = LocalConfiguration.current
    if (config.screenHeightDp < 480 && config.screenWidthDp >= 420) {
        Dialog(onDismissRequest = close,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Box(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Row(Modifier.widthIn(max = 480.dp).padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        editor(Modifier.weight(1f))
                        TextButton(onClick = close) { Text("取消") }
                        TextButton(onClick = ::applyRate, enabled = rate != null) { Text("确定") }
                    }
                }
            }
        }
        return
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("自定义倍速") },
        text = { editor(Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = ::applyRate, enabled = rate != null) { Text("确定") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}
