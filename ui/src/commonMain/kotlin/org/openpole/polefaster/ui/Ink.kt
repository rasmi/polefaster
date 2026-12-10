package org.openpole.polefaster.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Overlay marks with a thin black edge, so they stand out against bright stars. Marks are
 * drawn in layers: within a layer the edges go under all the colours, so the parts of one
 * marker join up; a later layer sits on top, edge and all. Labels go on top of everything.
 */
class Ink(private val edge: Float, private val measurer: TextMeasurer) {
    private class Layer {
        val under = mutableListOf<DrawScope.() -> Unit>()
        val over = mutableListOf<DrawScope.() -> Unit>()
    }
    private val layers = mutableListOf(Layer())
    private val labels = Layer()
    private val under get() = layers.last().under
    private val over get() = layers.last().over

    /** Starts a new layer: what follows is drawn on top of what came before. */
    fun layer() { if (layers.last().over.isNotEmpty()) layers += Layer() }

    fun line(c: Color, a: Offset, b: Offset, w: Float) {
        // Rounded ends, like CSS's stroke-linecap: round.
        under += { drawLine(Color.Black, a, b, w + 2 * edge, StrokeCap.Round) }
        over += { drawLine(c, a, b, w, StrokeCap.Round) }
    }

    fun ring(c: Color, r: Float, o: Offset, w: Float) {
        under += { drawCircle(Color.Black, r, o, style = Stroke(w + 2 * edge)) }
        over += { drawCircle(c, r, o, style = Stroke(w)) }
    }

    fun dot(c: Color, r: Float, o: Offset) {
        under += { drawCircle(Color.Black, r + edge, o) }
        over += { drawCircle(c, r, o) }
    }

    fun shape(c: Color, p: Path) {
        under += { drawPath(p, Color.Black, style = Stroke(2 * edge, join = StrokeJoin.Round)) }
        over += { drawPath(p, c) }
    }

    fun text(layout: TextLayoutResult, topLeft: Offset) {
        // The edge: the same text in black, nudged a little in eight directions.
        val input = layout.layoutInput
        val black = measurer.measure(input.text, input.style.copy(color = Color.Black), softWrap = false)
        labels.under += {
            for (k in 0 until 8) {
                val a = k * PI / 4
                drawText(black, topLeft = topLeft + Offset((cos(a) * edge).toFloat(), (sin(a) * edge).toFloat()))
            }
        }
        labels.over += { drawText(layout, topLeft = topLeft) }
    }

    fun drawTo(scope: DrawScope) {
        for (l in layers + labels) {
            l.under.forEach { scope.it() }
            l.over.forEach { scope.it() }
        }
        layers.clear(); layers += Layer(); labels.under.clear(); labels.over.clear()
    }
}

/**
 * The same thin black edge round ordinary composables (the card, the buttons): the content is
 * drawn in black, nudged in eight directions, in one layer under the real thing.
 */
fun Modifier.edged(edge: Dp = 1.5.dp): Modifier = drawWithContent {
    val e = edge.toPx()
    val black = Paint().apply { colorFilter = ColorFilter.tint(Color.Black, BlendMode.SrcIn) }
    drawIntoCanvas { canvas ->
        canvas.saveLayer(Rect(-e, -e, size.width + e, size.height + e), black)
        for (k in 0 until 8) {
            val a = k * PI / 4
            translate((cos(a) * e).toFloat(), (sin(a) * e).toFloat()) { this@drawWithContent.drawContent() }
        }
        canvas.restore()
    }
    drawContent()
}
