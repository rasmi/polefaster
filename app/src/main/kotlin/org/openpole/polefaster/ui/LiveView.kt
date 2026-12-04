package org.openpole.polefaster.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import org.openpole.polefaster.ManualStage
import org.openpole.polefaster.UiState
import org.openpole.polefaster.core.align.Phase
import kotlin.math.max
import kotlin.math.min

/** Zoom and pan of the live view, kept by the caller so the step card can reset it. */
class ViewTransform {
    var zoom by mutableFloatStateOf(1f)
    var pan by mutableStateOf(Offset.Zero)
    fun reset() { zoom = 1f; pan = Offset.Zero }
}

/**
 * The sky as the camera sees it, with the pole, the RA axis, the target ring
 * and star names drawn on top. Pinch to zoom, double-tap to zoom on the target.
 */
@Composable
fun LiveView(
    state: UiState,
    transform: ViewTransform,
    onTap: (Double, Double) -> Unit,
    onChartMove: (Double, Double, Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val text = rememberTextMeasurer()
    val snap = state.snapshot
    val manual = state.manual
    val iw = state.imageWidth.toFloat(); val ih = state.imageHeight.toFloat()
    val chartMode = manual?.stage == ManualStage.MATCH_CHART

    val g = manual?.guidance ?: snap?.guidance
    val tgtX = (g?.targetX ?: manual?.takeIf { it.stage != ManualStage.TAP_STAR }?.poleX ?: snap?.polePx?.get(0))?.toFloat()
    val tgtY = (g?.targetY ?: manual?.takeIf { it.stage != ManualStage.TAP_STAR }?.poleY ?: snap?.polePx?.get(1))?.toFloat()
    val ease = tween<Float>(450)
    val poleX by animateFloatAsState(tgtX ?: iw / 2, ease, label = "poleX")
    val poleY by animateFloatAsState(tgtY ?: ih / 2, ease, label = "poleY")
    val axisPx = manual?.axis ?: snap?.axisPx
    val ringError = g?.totalArcmin?.toFloat()
    val ring by animateFloatAsState(ringError ?: 0f, tween(500), label = "ring")

    val tapState = rememberUpdatedState(onTap)
    val moveState = rememberUpdatedState(onChartMove)
    val chartState = rememberUpdatedState(chartMode)
    val targetState = rememberUpdatedState(if (tgtX != null && tgtY != null) Offset(tgtX, tgtY) else null)
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    fun baseScale(): Float = if (canvasSize.width == 0) 1f else min(canvasSize.width / iw, canvasSize.height / ih)
    fun toScreen(x: Float, y: Float): Offset {
        val s = baseScale() * transform.zoom
        return Offset(canvasSize.width / 2f + (x - iw / 2) * s + transform.pan.x, canvasSize.height / 2f + (y - ih / 2) * s + transform.pan.y)
    }
    fun toImage(o: Offset): Offset {
        val s = baseScale() * transform.zoom
        return Offset((o.x - canvasSize.width / 2f - transform.pan.x) / s + iw / 2, (o.y - canvasSize.height / 2f - transform.pan.y) / s + ih / 2)
    }

    Canvas(
        modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { centroid, panBy, zoomBy, rotation ->
                    if (chartState.value) {
                        val s = baseScale() * transform.zoom
                        moveState.value(panBy.x / s.toDouble(), panBy.y / s.toDouble(), Math.toRadians(rotation.toDouble()))
                    } else {
                        val newZoom = (transform.zoom * zoomBy).coerceIn(1f, 10f)
                        val k = newZoom / transform.zoom
                        val c = Offset(size.width / 2f, size.height / 2f)
                        transform.pan = (transform.pan - (centroid - c)) * k + (centroid - c) + panBy
                        transform.zoom = newZoom
                        if (newZoom == 1f) transform.pan = Offset.Zero
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { o -> val i = toImage(o); tapState.value(i.x.toDouble(), i.y.toDouble()) },
                    onDoubleTap = { o ->
                        if (transform.zoom > 1.5f) transform.reset() else {
                            val t = targetState.value ?: toImage(o)
                            transform.zoom = 4f
                            val s = baseScale() * 4f
                            transform.pan = Offset(-(t.x - iw / 2) * s, -(t.y - ih / 2) * s)
                        }
                    },
                )
            },
    ) {
        canvasSize = IntSize(size.width.toInt(), size.height.toInt())
        val s = baseScale() * transform.zoom
        val img = state.image
        if (img != null) {
            val tl = toScreen(0f, 0f)
            drawImage(
                img, srcOffset = IntOffset.Zero, srcSize = IntSize(img.width, img.height),
                dstOffset = IntOffset(tl.x.toInt(), tl.y.toInt()),
                dstSize = IntSize((iw * s).toInt(), (ih * s).toInt()),
                filterQuality = if (transform.zoom > 2f) FilterQuality.None else FilterQuality.Low,
            )
        }
        val unit = size.minDimension / 100f

        // Detected stars, faintly, until the sky is recognised (then the names say more).
        if (snap?.solution == null) snap?.detection?.stars?.take(60)?.forEach { st ->
            drawCircle(p.faint, unit * 1.6f, toScreen(st.x.toFloat(), st.y.toFloat()), style = Stroke(unit * 0.25f))
        }
        // Star names, placed on the side away from the pole marker so they never collide.
        val poleScreen = if (tgtX != null && tgtY != null) toScreen(poleX, poleY) else null
        snap?.labels?.forEach { l ->
            val o = toScreen(l.x.toFloat(), l.y.toFloat())
            drawCircle(p.dim, unit * 2.2f, o, style = Stroke(unit * 0.3f))
            val layout = text.measure(l.name, TextStyle(color = p.dim, fontSize = 13.sp), softWrap = false)
            val left = poleScreen != null && (o - poleScreen).getDistance() < unit * 25 && o.x <= poleScreen.x + unit * 4
            val at = if (left) o + Offset(-unit * 2.8f - layout.size.width, -layout.size.height / 2f) else o + Offset(unit * 2.8f, -layout.size.height / 2f)
            drawText(layout, topLeft = at)
        }
        // Manual chart.
        if (manual != null && manual.stage != ManualStage.TAP_STAR) {
            manual.chart.forEach { c ->
                val o = toScreen(c.x, c.y)
                val r = unit * max(0.8f, 3.2f - 0.45f * c.mag)
                drawCircle(p.chart, r, o, style = Stroke(unit * 0.35f))
                if (c.name != null && c.mag < 4.5f) drawText(text, c.name, o + Offset(r + unit, -unit * 1.2f), TextStyle(color = p.chart, fontSize = 12.sp))
            }
        }
        manual?.taps?.forEachIndexed { i, t ->
            val o = toScreen(t[0].toFloat(), t[1].toFloat())
            drawCircle(p.accent, unit * 3f, o, style = Stroke(unit * 0.4f))
            drawText(text, "${i + 1}", o + Offset(unit * 3.4f, -unit * 3.4f), TextStyle(color = p.accent, fontSize = 14.sp))
        }

        val adjusting = g != null && (manual?.stage == ManualStage.ADJUST || snap?.phase == Phase.ADJUST || snap?.phase == Phase.DONE)
        val within = adjusting && (ringError ?: 99f) < state.settings.thresholdArcmin
        val tColor = if (within) p.good else p.pole
        val pole = toScreen(poleX, poleY)
        if (tgtX != null) {
            if (adjusting && axisPx != null && snap?.solution != null || manual?.stage == ManualStage.ADJUST) {
                // Target ring: its radius is the remaining error, so it closes in on the axis as you adjust.
                val arcsecPerPx = snap?.solution?.scaleArcsec ?: 30.0
                val r = max(unit * 2.5f, (ring * 60f / arcsecPerPx.toFloat()) * s)
                val axisO = toScreen(axisPx!![0].toFloat(), axisPx[1].toFloat())
                drawCircle(tColor, r, axisO, style = Stroke(unit * 0.5f))
                drawLine(tColor.copy(alpha = 0.7f), axisO, pole, unit * 0.35f)
            }
            crosshair(pole, unit * 3.2f, tColor, unit)
            if (!within) drawText(text.measure(if (snap?.north == false) "South pole" else "Pole", TextStyle(color = tColor, fontSize = 14.sp), softWrap = false), topLeft = pole + Offset(unit * 3.8f, unit * 1.2f))
        }
        if (axisPx != null) {
            val o = toScreen(axisPx[0].toFloat(), axisPx[1].toFloat())
            drawCircle(p.axis, unit * 1.2f, o)
            drawCircle(p.axis, unit * 2.4f, o, style = Stroke(unit * 0.35f))
            drawText(text.measure(if (within) "Axis on the pole" else "Axis", TextStyle(color = if (within) p.good else p.axis, fontSize = 14.sp), softWrap = false), topLeft = o + Offset(unit * 3f, -unit * 4.5f))
        }
        if (img == null) {
            // Nothing yet: a faint ring where the image will be.
            drawCircle(p.faint, size.minDimension * 0.3f, center, style = Stroke(unit * 0.3f))
        }
    }
}

private fun DrawScope.crosshair(o: Offset, r: Float, c: Color, unit: Float) {
    drawCircle(c, r, o, style = Stroke(unit * 0.45f))
    val g = r * 0.45f
    drawLine(c, Offset(o.x - r * 1.7f, o.y), Offset(o.x - g, o.y), unit * 0.4f)
    drawLine(c, Offset(o.x + g, o.y), Offset(o.x + r * 1.7f, o.y), unit * 0.4f)
    drawLine(c, Offset(o.x, o.y - r * 1.7f), Offset(o.x, o.y - g), unit * 0.4f)
    drawLine(c, Offset(o.x, o.y + g), Offset(o.x, o.y + r * 1.7f), unit * 0.4f)
}
