package com.example.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Ultra-lightweight, zero-bitmap pure Compose Canvas peacock feather (mor pankh) emblem.
 * Renders cleanly at any size in both Vrindavan Light and Vrindavan Dark themes without
 * adding heavy raster assets or animation overhead.
 */
@Composable
fun PeacockFeatherEmblem(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    contentDesc: String? = "Peacock feather emblem"
) {
    val g = FreedomGlass.colors
    val plumeColor = g.shieldActive
    val deepBlueEye = if (g.isDark) Color(0xFF0E294C) else Color(0xFF163C6B)
    val goldAccent = g.devotionalGold

    Canvas(
        modifier = modifier
            .size(size)
            .let { mod ->
                if (contentDesc != null) mod.semantics { contentDescription = contentDesc } else mod
            }
    ) {
        val w = this.size.width
        val h = this.size.height
        val cx = w * 0.5f

        // Graceful outer peacock plume silhouette
        val plumePath = Path().apply {
            moveTo(cx, h * 0.08f)
            cubicTo(w * 0.86f, h * 0.24f, w * 0.86f, h * 0.58f, cx, h * 0.78f)
            cubicTo(w * 0.14f, h * 0.58f, w * 0.14f, h * 0.24f, cx, h * 0.08f)
            close()
        }
        drawPath(path = plumePath, color = plumeColor.copy(alpha = 0.24f))
        drawPath(
            path = plumePath,
            color = plumeColor,
            style = Stroke(width = w * 0.065f, cap = StrokeCap.Round)
        )

        // Subtle golden crescent halo around the feather eye
        val goldRingPath = Path().apply {
            moveTo(w * 0.30f, h * 0.37f)
            cubicTo(w * 0.30f, h * 0.60f, w * 0.70f, h * 0.60f, w * 0.70f, h * 0.37f)
        }
        drawPath(
            path = goldRingPath,
            color = goldAccent,
            style = Stroke(width = w * 0.06f, cap = StrokeCap.Round)
        )

        // Deep Vrindavan blue inner eye
        drawCircle(
            color = deepBlueEye,
            radius = w * 0.145f,
            center = Offset(cx, h * 0.39f)
        )

        // Soft devotional gold core dot
        drawCircle(
            color = goldAccent,
            radius = w * 0.062f,
            center = Offset(cx, h * 0.375f)
        )

        // Clean quill stem
        drawLine(
            color = goldAccent.copy(alpha = 0.9f),
            start = Offset(cx, h * 0.56f),
            end = Offset(cx, h * 0.93f),
            strokeWidth = w * 0.06f,
            cap = StrokeCap.Round
        )

        // Two subtle lower barb strokes
        drawLine(
            color = plumeColor.copy(alpha = 0.75f),
            start = Offset(cx, h * 0.75f),
            end = Offset(w * 0.28f, h * 0.65f),
            strokeWidth = w * 0.045f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = plumeColor.copy(alpha = 0.75f),
            start = Offset(cx, h * 0.75f),
            end = Offset(w * 0.72f, h * 0.65f),
            strokeWidth = w * 0.045f,
            cap = StrokeCap.Round
        )
    }
}

/**
 * Quiet, minimal Vaishnava Urdhva-Pundra tilak + hairline accent divider used gently
 * inside the Daily Verse banner and Hare Krishna Mahamantra remembrance card.
 */
@Composable
fun SacredTilakDivider(
    modifier: Modifier = Modifier
) {
    val g = FreedomGlass.colors
    val gold = g.devotionalGold
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            thickness = 1.dp,
            color = gold.copy(alpha = 0.28f)
        )
        Spacer(Modifier.width(12.dp))
        Canvas(
            modifier = Modifier
                .width(14.dp)
                .height(16.dp)
        ) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            // Minimal Vaishnava tilak silhouette (two vertical lines meeting at a tulasi leaf base)
            val tilak = Path().apply {
                moveTo(w * 0.22f, h * 0.08f)
                lineTo(w * 0.22f, h * 0.56f)
                quadraticTo(w * 0.22f, h * 0.72f, cx, h * 0.92f)
                quadraticTo(w * 0.78f, h * 0.72f, w * 0.78f, h * 0.56f)
                lineTo(w * 0.78f, h * 0.08f)
            }
            drawPath(
                path = tilak,
                color = gold.copy(alpha = 0.85f),
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
            )
        }
        Spacer(Modifier.width(12.dp))
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            thickness = 1.dp,
            color = gold.copy(alpha = 0.28f)
        )
    }
}
