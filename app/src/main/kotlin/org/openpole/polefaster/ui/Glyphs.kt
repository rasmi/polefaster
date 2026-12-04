package org.openpole.polefaster.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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
