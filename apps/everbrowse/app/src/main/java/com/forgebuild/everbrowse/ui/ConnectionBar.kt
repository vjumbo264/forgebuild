package com.forgebuild.everbrowse.ui

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.forgebuild.everbrowse.Part
import com.forgebuild.everbrowse.core.download.Link

/**
 * The whole file as one IDM-style bar: filled where bytes have arrived, with crisp
 * divider lines at each connection's start position and live head position so splits
 * appear clearly in both light and dark themes.
 */
@Composable
fun ConnectionBar(
    parts: List<Part>,
    progress: Float,
    failed: Boolean,
    modifier: Modifier = Modifier,
    paused: Boolean = false,
    waiting: Boolean = false,
    retrying: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val track = scheme.surfaceContainerHighest
    val fill = when {
        failed -> scheme.error
        waiting || retrying -> scheme.tertiary
        paused -> scheme.primary.copy(alpha = 0.55f)
        else -> scheme.primary
    }
    val startLine = scheme.surface.copy(alpha = 0.92f)
    val startEdge = scheme.outline.copy(alpha = 0.55f)
    val headHalo = scheme.surface
    val headLine = when {
        failed -> scheme.errorContainer
        waiting || retrying -> scheme.onTertiaryContainer
        else -> scheme.tertiary
    }
    Canvas(
        modifier
            .clip(MaterialTheme.shapes.small)
            .semantics { contentDescription = "${(progress * 100).toInt()}% downloaded, ${parts.size} parts" }
    ) {
        drawRect(track)
        if (parts.isEmpty()) {
            drawRect(fill, size = Size(size.width * progress.coerceIn(0f, 1f), size.height))
            return@Canvas
        }
        val startPx = 1.5.dp.toPx()
        val headPx = 2.dp.toPx()
        val haloPx = 1.dp.toPx()
        // First pass: paint every segment's filled progress.
        parts.forEach { p ->
            val segW = size.width * p.length
            val fillW = (segW * p.fill.coerceIn(0f, 1f))
            if (fillW > 0f) {
                drawRect(fill, Offset(size.width * p.start, 0f), Size(fillW, size.height))
            }
        }
        // Second pass: crisp start dividers on top so neighbours never cover them.
        // Skip x == 0 so the rounded left corner stays clean.
        parts.forEach { p ->
            if (p.start > 0.002f && p.start < 0.998f) {
                val x = (size.width * p.start - startPx / 2f).coerceIn(0f, size.width - startPx)
                drawRect(startLine, Offset(x, 0f), Size(startPx, size.height))
                drawRect(startEdge, Offset(x + startPx * 0.25f, 0f), Size(startPx * 0.5f, size.height))
            }
        }
        // Third pass: sharp live position head dividers for active / incomplete parts.
        parts.forEach { p ->
            if (p.fill > 0f && p.fill < 1f) {
                val center = size.width * (p.start + p.length * p.fill)
                val hx = (center - headPx / 2f).coerceIn(0f, size.width - headPx)
                drawRect(headHalo, Offset((hx - haloPx).coerceAtLeast(0f), 0f), Size(headPx + haloPx * 2f, size.height))
                val color = if (p.link == Link.RETRYING) scheme.error else headLine
                drawRect(color, Offset(hx, 0f), Size(headPx, size.height))
            }
        }
    }
}
