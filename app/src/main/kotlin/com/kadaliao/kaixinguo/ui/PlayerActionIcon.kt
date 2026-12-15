// SPDX-License-Identifier: GPL-3.0-only
package com.kadaliao.kaixinguo.ui

import android.graphics.Paint
import android.graphics.Path
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.withScale

internal enum class PlayerActionIcon { COMMENT, FAVORITE, NOT_INTERESTED }

/** Keep the hit area fixed while the glyph responds to a press. */
@Composable
internal fun PlayerActionButton(
    icon: PlayerActionIcon,
    description: String,
    enabled: Boolean,
    filled: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) .88f else 1f, spring(dampingRatio = .76f, stiffness = 850f), label = "action press",
    )
    IconButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        modifier = Modifier.size(48.dp).semantics { contentDescription = description },
    ) {
        Spacer(
            Modifier.size(40.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .drawAction(icon, filled),
        )
    }
}

// A 32-unit drawing with four units of breathing room for the shadow on each side.
private fun Modifier.drawAction(icon: PlayerActionIcon, filled: Boolean) = drawWithCache {
    val unit = size.minDimension / 40f
    val outline = icon.outline()
    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = if (filled) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
        strokeWidth = 2.15f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = if (filled) 0xFFFFC447.toInt() else android.graphics.Color.WHITE
        setShadowLayer(2.6f, 0f, 1f, 0xC0000000.toInt())
    }
    val dots = if (icon == PlayerActionIcon.COMMENT) Paint(ink).apply { style = Paint.Style.FILL } else null
    val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x24000000 }
    onDrawBehind {
        drawContext.canvas.nativeCanvas.withScale(unit, unit) {
            translate(4f, 4f)
            if (!filled) drawPath(outline, shade)
            drawPath(outline, ink)
            if (dots != null) {
                for (i in -1..1) drawCircle(16f + i * 5.3f, 14.8f, 1.48f, dots)
            }
        }
    }
}

private fun PlayerActionIcon.outline() = Path().apply {
    when (this@outline) {
        PlayerActionIcon.COMMENT -> {
            moveTo(16f, 4f)
            cubicTo(8.6f, 4f, 3.1f, 8.6f, 3.1f, 14.8f)
            cubicTo(3.1f, 18.2f, 4.6f, 20.9f, 7.4f, 23f)
            quadTo(7.9f, 23.4f, 7.7f, 24.2f)
            lineTo(6.8f, 27.1f)
            quadTo(6.5f, 28.3f, 7.8f, 28f)
            quadTo(11.1f, 27.3f, 13.6f, 25.8f)
            quadTo(14.1f, 25.5f, 15f, 25.6f)
            cubicTo(22.9f, 26f, 28.9f, 21.3f, 28.9f, 14.8f)
            cubicTo(28.9f, 8.6f, 23.4f, 4f, 16f, 4f)
            close()
        }
        PlayerActionIcon.FAVORITE -> {
            moveTo(14.7f, 4.2f)
            quadTo(16f, 1.7f, 17.3f, 4.2f)
            lineTo(20.5f, 10.5f)
            lineTo(27.6f, 11.6f)
            quadTo(30.4f, 12f, 28.4f, 14.1f)
            lineTo(23.3f, 19.2f)
            lineTo(24.5f, 26.1f)
            quadTo(25f, 29f, 22.4f, 27.7f)
            lineTo(16f, 24.4f)
            lineTo(9.6f, 27.7f)
            quadTo(7f, 29f, 7.5f, 26.1f)
            lineTo(8.7f, 19.2f)
            lineTo(3.6f, 14.1f)
            quadTo(1.6f, 12f, 4.4f, 11.6f)
            lineTo(11.5f, 10.5f)
            close()
        }
        PlayerActionIcon.NOT_INTERESTED -> {
            addCircle(16f, 16f, 11.8f, Path.Direction.CW)
            moveTo(7.7f, 24.3f)
            lineTo(24.3f, 7.7f)
        }
    }
}
