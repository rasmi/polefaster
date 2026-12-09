package org.openpole.polefaster.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Small hand-drawn icons, so the app needs no icon library. */
@Composable
fun InfoGlyph(color: Color, size: Dp = 24.dp) = Canvas(Modifier.size(size)) {
    val s = this.size.minDimension
    drawCircle(color, s * 0.45f, style = Stroke(s * 0.08f))
    drawLine(color, Offset(s / 2, s * 0.45f), Offset(s / 2, s * 0.74f), s * 0.1f, StrokeCap.Round)
    drawCircle(color, s * 0.065f, Offset(s / 2, s * 0.3f))
}

@Composable
fun TuneGlyph(color: Color, size: Dp = 24.dp) = Canvas(Modifier.size(size)) {
    val s = this.size.minDimension
    val w = s * 0.09f
    for ((i, k) in listOf(0.3f, 0.7f, 0.45f).withIndex()) {
        val y = s * (0.25f + 0.25f * i)
        drawLine(color, Offset(s * 0.12f, y), Offset(s * 0.88f, y), w * 0.8f, StrokeCap.Round)
        drawCircle(Color.Black, s * 0.1f, Offset(s * k, y))
        drawCircle(color, s * 0.1f, Offset(s * k, y), style = Stroke(w))
    }
}

/** Night mode: a crescent moon, solid while on. */
@Composable
fun MoonGlyph(color: Color, on: Boolean, size: Dp = 24.dp) = Canvas(Modifier.size(size)) {
    val s = this.size.minDimension
    val disc = Path().apply { addOval(Rect(Offset(s * 0.47f, s * 0.53f), s * 0.42f)) }
    val bite = Path().apply { addOval(Rect(Offset(s * 0.74f, s * 0.3f), s * 0.33f)) }
    val moon = Path().apply { op(disc, bite, PathOperation.Difference) }
    if (on) drawPath(moon, color) else drawPath(moon, color, style = Stroke(s * 0.08f, join = StrokeJoin.Round))
}

/** Sound: a speaker with waves while on, crossed out while off. */
@Composable
fun SoundGlyph(color: Color, on: Boolean, size: Dp = 24.dp) = Canvas(Modifier.size(size)) {
    val s = this.size.minDimension
    val w = s * 0.08f
    val speaker = Path().apply {
        moveTo(s * 0.12f, s * 0.38f); lineTo(s * 0.27f, s * 0.38f); lineTo(s * 0.46f, s * 0.2f)
        lineTo(s * 0.46f, s * 0.8f); lineTo(s * 0.27f, s * 0.62f); lineTo(s * 0.12f, s * 0.62f); close()
    }
    drawPath(speaker, color, style = Stroke(w, join = StrokeJoin.Round))
    if (on) {
        for (r in listOf(0.16f, 0.3f)) {
            drawArc(
                color, -45f, 90f, false, Offset(s * (0.5f - r), s * (0.5f - r)), Size(2 * r * s, 2 * r * s),
                style = Stroke(w, cap = StrokeCap.Round),
            )
        }
    } else {
        drawLine(color, Offset(s * 0.62f, s * 0.39f), Offset(s * 0.84f, s * 0.61f), w, StrokeCap.Round)
        drawLine(color, Offset(s * 0.84f, s * 0.39f), Offset(s * 0.62f, s * 0.61f), w, StrokeCap.Round)
    }
}

/** "Use my location": a ring with a dot and four ticks. */
@Composable
fun LocationGlyph(color: Color, live: Boolean = true, size: Dp = 24.dp) = Canvas(Modifier.size(size)) {
    val s = this.size.minDimension
    val c = Offset(s / 2, s / 2)
    drawCircle(color, s * 0.28f, c, style = Stroke(s * 0.08f))
    // A solid centre means the location comes from GPS right now.
    if (live) drawCircle(color, s * 0.13f, c)
    for ((dx, dy) in listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f)) {
        drawLine(color, c + Offset(dx, dy) * (s * 0.32f), c + Offset(dx, dy) * (s * 0.46f), s * 0.08f, StrokeCap.Round)
    }
}

/** A solid arrow pointing at [angleDeg] (0 = up, 90 = right). */
@Composable
fun ArrowGlyph(color: Color, angleDeg: Float, size: Dp = 40.dp, modifier: Modifier = Modifier) = Canvas(modifier.size(size)) {
    val s = this.size.minDimension
    rotate(angleDeg) {
        val p = Path().apply {
            moveTo(s * 0.5f, s * 0.08f)
            lineTo(s * 0.88f, s * 0.5f)
            lineTo(s * 0.64f, s * 0.5f)
            lineTo(s * 0.64f, s * 0.92f)
            lineTo(s * 0.36f, s * 0.92f)
            lineTo(s * 0.36f, s * 0.5f)
            lineTo(s * 0.12f, s * 0.5f)
            close()
        }
        drawPath(p, color)
    }
}

@Composable
fun CheckGlyph(color: Color, size: Dp = 40.dp) = Canvas(Modifier.size(size)) {
    val s = this.size.minDimension
    drawCircle(color, s * 0.46f, style = Stroke(s * 0.07f))
    val p = Path().apply { moveTo(s * 0.28f, s * 0.52f); lineTo(s * 0.44f, s * 0.67f); lineTo(s * 0.73f, s * 0.36f) }
    drawPath(p, color, style = Stroke(s * 0.09f, cap = StrokeCap.Round))
}
