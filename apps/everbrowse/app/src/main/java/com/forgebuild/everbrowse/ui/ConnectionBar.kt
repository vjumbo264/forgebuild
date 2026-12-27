package com.forgebuild.everbrowse.ui

import androidx.compose.ui.graphics.Path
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

/**
 * The whole file as one bar. Filled where bytes have arrived; a full-height line where each
 * connection started and a coloured line where it is now, so every new split shows up.
 */
@Composable
fun ConnectionBar(parts: List<Part>, progress: Float, failed: Boolean, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val track = scheme.surfaceContainerHighest
    val fill = if (failed) scheme.error else scheme.primary
    val start = scheme.onSurface
    val head = scheme.tertiary
    Canvas(modifier.clip(MaterialTheme.shapes.extraSmall)
        .semantics { contentDescription = "${(progress * 100).toInt()}% downloaded, ${parts.size} parts" }) {
        drawRect(track)
        if (parts.isEmpty()) drawRect(fill, size = Size(size.width * progress, size.height))
        val thin = 1.5.dp.toPx()
        parts.forEach { p ->
            drawRect(fill, Offset(size.width * p.start, 0f), Size(size.width * p.length * p.fill, size.height))
        }
        // Lines go on top of every fill so a neighbour cannot paint over them.
        parts.forEach { p ->
            if (p.start > 0f) drawRect(start, Offset(size.width * p.start, 0f), Size(thin, size.height))
            if (p.fill > 0f && p.fill < 1f) {
                    val x = size.width * (p.start + p.length * p.fill)
                    drawRect(head, Offset(x - thin, 0f), Size(thin * 2, size.height))
                    drawPath(Path().apply {
                        moveTo(x - thin * 3, 0f); lineTo(x + thin * 3, 0f); lineTo(x, thin * 4); close()
                    }, start)
            }
        }
    }
}
