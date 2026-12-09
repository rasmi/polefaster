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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.openpole.polefaster.ManualStage
import org.openpole.polefaster.UiState
import org.openpole.polefaster.core.align.Guidance
import org.openpole.polefaster.core.align.Phase
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Zoom and pan of the live view, kept by the caller so the step card can reset it. */
class ViewTransform {
    var zoom by mutableFloatStateOf(1f)
    var pan by mutableStateOf(Offset.Zero)
    /** While adjusting, frame the axis and pole automatically until the user zooms by hand. */
    var auto by mutableStateOf(true)
    fun reset() { zoom = 1f; pan = Offset.Zero; auto = true }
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
    /** Shows the camera details from the start, for screenshots. */
    detailsShown: Boolean = false,
    /** Pixels at the top and bottom covered by the buttons and the card: framing centres on the rest. */
    insetTop: Float = 0f,
    insetBottom: Float = 0f,
) {
    var holding by remember { mutableStateOf(detailsShown) }
    val scope = rememberCoroutineScope()
    val p = LocalPalette.current
    val text = rememberTextMeasurer(cacheSize = 32)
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

    // Auto zoom while adjusting: the axis and the pole fill the middle of the view, so the
    // gap stays easy to see as it shrinks.
    val adjusting = g != null && (manual?.stage == ManualStage.ADJUST || snap?.phase == Phase.ADJUST || snap?.phase == Phase.DONE)
    // Orientation: while adjusting with a location, the view turns so the zenith is up on the
    // screen (and mirrors if the camera image is flipped). Then "Down" points down the screen and
    // "Right" points right, like the mount in front of you.
    val upV = g?.upPx?.takeIf { adjusting }
    val rightV = g?.rightPx?.takeIf { adjusting }
    val unwrapped = remember { floatArrayOf(0f) }
    if (upV != null) {
        val raw = (-PI / 2 - atan2(upV[1], upV[0])).toFloat()
        unwrapped[0] += wrapPi(raw - unwrapped[0])
    } else {
        unwrapped[0] = (round(unwrapped[0] / TWO_PI) * TWO_PI).toFloat()
    }
    val mirror = upV != null && rightV != null &&
        rotate(Offset(rightV[0].toFloat(), rightV[1].toFloat()), unwrapped[0]).x < 0f
    val angle by animateFloatAsState(unwrapped[0], tween(600), label = "angle")
    val oriented = mirror || abs(wrapPi(angle)) > 1e-3f
    /** Image axes to screen axes, and back. */
    fun m(v: Offset, a: Float = angle): Offset = rotate(v, a).let { if (mirror) Offset(-it.x, it.y) else it }
    fun mInv(v: Offset): Offset = rotate(if (mirror) Offset(-v.x, v.y) else v, -angle)
    // Auto framing: a box (width, height in screen-oriented image pixels; centre in image pixels) to fit in the view.
    val autoFrame: FloatArray? = if (!adjusting && tgtX != null && tgtY != null) {
        // Before adjusting: keep the pole in view, at the normal zoom.
        floatArrayOf(iw, ih, tgtX, tgtY)
    } else if (adjusting && axisPx != null && tgtX != null && tgtY != null) {
        // While adjusting: the axis, the pole and the corner of the two arrows fill the view,
        // and never less than a patch of sky wide enough to hold some stars.
        val ax = axisPx[0].toFloat(); val ay = axisPx[1].toFloat()
        val pts = mutableListOf(Offset(ax, ay), Offset(tgtX, tgtY))
        g?.upPx?.let { up ->
            val ux = up[0].toFloat(); val uy = up[1].toFloat()
            val k = (tgtX - ax) * ux + (tgtY - ay) * uy
            pts.add(Offset(ax + ux * k, ay + uy * k))
        }
        // Measured the way the screen will show it (turned to the final orientation).
        val o = pts.map { m(it, unwrapped[0]) }
        val scaleArcsec = (snap?.solution?.scaleArcsec ?: 30.0).toFloat()
        val zone = max(2f * state.settings.thresholdArcmin.toFloat(), MIN_FRAME_ARCMIN) * 60f / scaleArcsec
        val w = max(o.maxOf { it.x } - o.minOf { it.x }, zone); val h = max(o.maxOf { it.y } - o.minOf { it.y }, zone)
        val c = Offset((o.maxOf { it.x } + o.minOf { it.x }) / 2, (o.maxOf { it.y } + o.minOf { it.y }) / 2)
        val ci = rotate(if (mirror) Offset(-c.x, c.y) else c, -unwrapped[0])
        floatArrayOf(w, h, ci.x, ci.y)
    } else null
    val autoW by animateFloatAsState(autoFrame?.get(0) ?: iw, tween(700), label = "autoW")
    val autoH by animateFloatAsState(autoFrame?.get(1) ?: ih, tween(700), label = "autoH")
    val autoCx by animateFloatAsState(autoFrame?.get(2) ?: iw / 2, tween(700), label = "autoCx")
    val autoCy by animateFloatAsState(autoFrame?.get(3) ?: ih / 2, tween(700), label = "autoCy")
    val autoOn = transform.auto && autoFrame != null

    val tapState = rememberUpdatedState(onTap)
    val moveState = rememberUpdatedState(onChartMove)
    val chartState = rememberUpdatedState(chartMode)
    val targetState = rememberUpdatedState(if (tgtX != null && tgtY != null) Offset(tgtX, tgtY) else null)
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    // The image covers the whole view (cropping its sides on a phone); pinching out shows all of it.
    fun baseScale(): Float = if (canvasSize.width == 0) 1f else max(canvasSize.width / iw, canvasSize.height / ih)
    fun minZoom(): Float = if (canvasSize.width == 0) 1f else min(canvasSize.width / iw, canvasSize.height / ih) / baseScale()
    fun visibleH(): Float = max(1f, canvasSize.height - insetTop - insetBottom)
    fun viewCenter() = Offset(canvasSize.width / 2f, insetTop + visibleH() / 2f)
    fun zoomNow(): Float = if (!autoOn) transform.zoom else
        // Leave room at the sides for the arrows' labels.
        min(0.5f * canvasSize.width / autoW, 0.7f * visibleH() / autoH).div(baseScale()).coerceIn(1f, MAX_AUTO_ZOOM)
    fun panNow(): Offset {
        val s = baseScale() * zoomNow()
        val want = if (!autoOn) transform.pan else -m(Offset((autoCx - iw / 2) * s, (autoCy - ih / 2) * s))
        // Turned, the sky past the image's edge is black like the sky itself: no need to clamp.
        if (oriented) return want
        // Keep the image covering the screen: never pan past its edges (when it is big enough).
        val c = viewCenter()
        fun clamp(v: Float, center: Float, imageSize: Float, viewSize: Float): Float {
            val half = imageSize * s / 2
            if (half * 2 < viewSize) return v
            val lo = viewSize - center - half // right/bottom edge at the view's edge
            val hi = half - center            // left/top edge at 0
            return v.coerceIn(lo, hi)
        }
        return Offset(clamp(want.x, c.x, iw, canvasSize.width.toFloat()), clamp(want.y, c.y, ih, canvasSize.height.toFloat()))
    }
    fun toScreen(x: Float, y: Float): Offset {
        val s = baseScale() * zoomNow(); val pan = panNow()
        val c = viewCenter()
        return c + m(Offset((x - iw / 2) * s, (y - ih / 2) * s)) + pan
    }
    fun toImage(o: Offset): Offset {
        val s = baseScale() * zoomNow(); val pan = panNow()
        val c = viewCenter()
        val v = mInv((o - c - pan) / s)
        return Offset(v.x + iw / 2, v.y + ih / 2)
    }
    val autoState = rememberUpdatedState(autoOn)
    val zoomState = rememberUpdatedState(::zoomNow)
    val panState = rememberUpdatedState(::panNow)
    val toImageState = rememberUpdatedState(::toImage)
    val mState = rememberUpdatedState<(Offset) -> Offset> { m(it) }

    Canvas(
        modifier
            .fillMaxSize()
            .clipToBounds()
            .pointerInput(Unit) {
                detectTransformGestures { centroid, panBy, zoomBy, rotation ->
                    if (chartState.value) {
                        val s = baseScale() * transform.zoom
                        moveState.value(panBy.x / s.toDouble(), panBy.y / s.toDouble(), Math.toRadians(rotation.toDouble()))
                    } else {
                        if (autoState.value) {
                            // Take over from the auto zoom where it is now.
                            transform.zoom = zoomState.value(); transform.pan = panState.value(); transform.auto = false
                        }
                        val newZoom = (transform.zoom * zoomBy).coerceIn(minZoom(), MAX_ZOOM)
                        val k = newZoom / transform.zoom
                        val c = viewCenter()
                        transform.pan = (transform.pan - (centroid - c)) * k + (centroid - c) + panBy
                        transform.zoom = newZoom
                        if (newZoom <= minZoom()) transform.pan = Offset.Zero
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    // Press and hold shows the camera details until released.
                    onPress = {
                        val show = scope.launch { delay(350); holding = true }
                        tryAwaitRelease()
                        show.cancel(); holding = false
                    },
                    onTap = { o -> val i = toImageState.value(o); tapState.value(i.x.toDouble(), i.y.toDouble()) },
                    onDoubleTap = { o ->
                        if (transform.zoom > 1.5f || autoState.value) transform.reset() else {
                            val t = targetState.value ?: toImageState.value(o)
                            transform.auto = false
                            transform.zoom = 4f
                            val s = baseScale() * 4f
                            transform.pan = -mState.value(Offset((t.x - iw / 2) * s, (t.y - ih / 2) * s))
                        }
                    },
                )
            },
    ) {
        canvasSize = IntSize(size.width.toInt(), size.height.toInt())
        val s = baseScale() * zoomNow()
        val img = state.image
        if (img != null) {
            val mid = toScreen(iw / 2, ih / 2)
            withTransform({
                // Applied to the image in reverse order: turn, then mirror.
                if (mirror) scale(-1f, 1f, pivot = mid)
                rotate(Math.toDegrees(angle.toDouble()).toFloat(), pivot = mid)
            }) {
                drawImage(
                    img, srcOffset = IntOffset.Zero, srcSize = IntSize(img.width, img.height),
                    dstOffset = IntOffset((mid.x - iw * s / 2).toInt(), (mid.y - ih * s / 2).toInt()),
                    dstSize = IntSize((iw * s).toInt(), (ih * s).toInt()),
                    filterQuality = if (!autoOn && zoomNow() > 2f) FilterQuality.None else FilterQuality.Low,
                )
            }
        }
        val unit = size.minDimension / 100f
        val ink = Ink(1.5.dp.toPx(), text)

        // Detected stars, faintly, until the sky is recognised (then the names say more).
        if (snap?.solution == null) snap?.detection?.stars?.take(60)?.forEach { st ->
            ink.ring(p.sky.copy(alpha = 0.5f), unit * 1.6f, toScreen(st.x.toFloat(), st.y.toFloat()), unit * 0.25f)
        }
        // Star names, placed on the side away from the pole marker so they never collide.
        val poleScreen = if (tgtX != null && tgtY != null) toScreen(poleX, poleY) else null
        // Star names: hidden while adjusting, when only the axis and pole matter.
        if (!adjusting) snap?.labels?.forEach { l ->
            val o = toScreen(l.x.toFloat(), l.y.toFloat())
            ink.ring(p.sky, unit * 3f, o, unit * 0.35f)
            val layout = text.measure(l.name, TextStyle(fontFamily = SkyFont, fontWeight = FontWeight.Medium, color = p.sky, fontSize = LABEL_SIZE), softWrap = false)
            val left = poleScreen != null && (o - poleScreen).getDistance() < unit * 25 && o.x <= poleScreen.x + unit * 4
            val at = if (left) o + Offset(-unit * 4f - layout.size.width, -layout.size.height / 2f) else o + Offset(unit * 4f, -layout.size.height / 2f)
            ink.text(layout, at)
        }
        // Manual chart.
        if (manual != null && manual.stage != ManualStage.TAP_STAR) {
            manual.chart.forEach { c ->
                val o = toScreen(c.x, c.y)
                val r = unit * max(0.8f, 3.2f - 0.45f * c.mag)
                ink.ring(p.sky, r, o, unit * 0.35f)
                if (c.name != null && c.mag < 4.5f) ink.text(text.measure(c.name, TextStyle(fontFamily = SkyFont, fontWeight = FontWeight.Medium, color = p.sky, fontSize = LABEL_SIZE)), o + Offset(r + unit, -unit * 1.2f))
            }
        }
        manual?.taps?.forEachIndexed { i, t ->
            val o = toScreen(t[0].toFloat(), t[1].toFloat())
            ink.ring(p.sky, unit * 3f, o, unit * 0.4f)
            ink.text(text.measure("${i + 1}", TextStyle(fontFamily = SkyFont, fontWeight = FontWeight.Medium, color = p.sky, fontSize = LABEL_SIZE)), o + Offset(unit * 3.4f, -unit * 3.4f))
        }

        val within = adjusting && (ringError ?: 99f) < state.settings.thresholdArcmin
        val tColor = if (within) p.good else p.sky
        val pole = toScreen(poleX, poleY)
        // Layers, bottom to top: crosshair, axis, arrows (so an arrow's edge cuts across the others).
        var arrows: (() -> Unit)? = null
        if (tgtX != null) {
            if (adjusting && axisPx != null && snap?.solution != null || manual?.stage == ManualStage.ADJUST) {
                // Target ring: its radius is the remaining error, so it closes in on the axis as you adjust.
                val arcsecPerPx = snap?.solution?.scaleArcsec ?: 30.0
                val r = max(unit * 2.5f, (ring * 60f / arcsecPerPx.toFloat()) * s)
                val axisO = toScreen(axisPx!![0].toFloat(), axisPx[1].toFloat())
                // With a location the arrows show the way; without one, a ring the size of the error.
                arrows = {
                    if (g?.upPx == null && !within) ink.ring(tColor, r, axisO, unit * 0.5f)
                    val crossR = max(unit * 9f, state.settings.thresholdArcmin.toFloat() * 60f / arcsecPerPx.toFloat() * s)
                    if (!within) boltArrows(ink, g!!, g.upPx?.let { m(Offset(it[0].toFloat(), it[1].toFloat())) }, axisO, pole, crossR, text, tColor, unit)
                }
            }
            // While adjusting, the pole's circle is the "aligned" zone, so it grows with the zoom.
            val zonePx = state.settings.thresholdArcmin.toFloat() * 60f / (snap?.solution?.scaleArcsec ?: 30.0).toFloat() * s
            ink.layer()
            crosshair(ink, pole, if (adjusting) max(unit * 9f, zonePx) else unit * 4.5f, tColor, if (adjusting) unit * 1.4f else unit * 1.2f)
            if (!within) {
                val label = text.measure(if (snap?.north == false) "South pole" else "Pole", TextStyle(fontFamily = SkyFont, fontWeight = FontWeight.Medium, color = tColor, fontSize = LABEL_SIZE), softWrap = false)
                val crossR = max(unit * 9f, zonePx)
                // While adjusting: past the pole, on the far side from the axis, so it never sits on an arrow.
                val away = axisPx?.takeIf { adjusting }?.let { pole - toScreen(it[0].toFloat(), it[1].toFloat()) }
                if (away != null && upV != null) {
                    // Turned upright, the last arrow comes in sideways: the label goes past the
                    // crosshair's far arm, just under it.
                    // If there's no room on that side, it goes under the crosshair instead.
                    val side = if (away.x >= 0f) 1f else -1f
                    val reach = crossR * 1.7f + unit
                    val fits = if (side > 0) pole.x + reach + label.size.width < size.width - unit else pole.x - reach - label.size.width > unit
                    if (fits) ink.text(label, labelAt(label.size, pole + Offset(0f, label.size.height / 2f + unit * 0.6f), Offset(side, 0f), reach, unit))
                    else ink.text(label, labelAt(label.size, pole, Offset(0f, 1f), reach, unit))
                } else if (away != null && away.getDistance() > 1f) {
                    ink.text(label, labelAt(label.size, pole, away / away.getDistance(), crossR + unit * 2f, unit))
                } else {
                    ink.text(label, pole + Offset(unit * 5.5f, unit * 1.2f))
                }
            }
        }
        if (axisPx != null) {
            val o = toScreen(axisPx[0].toFloat(), axisPx[1].toFloat())
            val zonePx = state.settings.thresholdArcmin.toFloat() * 60f / (snap?.solution?.scaleArcsec ?: 30.0).toFloat() * s
            val ar = if (adjusting) max(unit * 6f, zonePx * 0.4f) else unit * 2.4f
            ink.layer()
            ink.dot(if (within) p.good else p.sky, if (adjusting) unit * 1.2f else ar * 0.5f, o)
            ink.ring(if (within) p.good else p.sky, ar, o, if (adjusting) unit * 0.55f else unit * 0.35f)
            if (!within) {
                val label = text.measure("Axis", TextStyle(fontFamily = SkyFont, fontWeight = FontWeight.Medium, color = p.sky, fontSize = LABEL_SIZE), softWrap = false)
                // While adjusting: behind the axis, on the far side from the pole.
                val away = if (adjusting && tgtX != null) o - pole else null
                if (away != null && away.getDistance() > 1f) {
                    ink.text(label, labelAt(label.size, o, away / away.getDistance(), ar + unit * 2f, unit))
                } else {
                    ink.text(label, o + Offset(ar + unit * 0.6f, -ar - unit * 2.8f))
                }
            }
        }
        ink.layer()
        arrows?.invoke()
        ink.drawTo(this)
        if (holding) {
            val lines = cameraDetails(state)
            var y = unit * 3f
            lines.forEach { line ->
                val layout = text.measure(line, TextStyle(fontFamily = SkyFont, fontWeight = FontWeight.Medium, color = p.sky, fontSize = 18.sp), softWrap = false)
                drawRect(p.card.copy(alpha = 0.85f), Offset(unit * 2f, y - unit * 0.6f), androidx.compose.ui.geometry.Size(layout.size.width + unit * 3f, layout.size.height + unit * 1.2f))
                drawText(layout, topLeft = Offset(unit * 3.5f, y))
                y += layout.size.height + unit * 1.4f
            }
        }
        if (img == null) {
            // Nothing yet: a faint ring where the image will be.
            drawCircle(p.faint, size.minDimension * 0.3f, center, style = Stroke(unit * 0.3f))
        }
    }
}

/** Top-left for a label of [box] placed [dist] from [anchor] along [dir], kept on screen. */
private fun DrawScope.labelAt(box: IntSize, anchor: Offset, dir: Offset, dist: Float, unit: Float): Offset {
    val w = box.width.toFloat(); val h = box.height.toFloat()
    val c = anchor + dir * (dist + abs(dir.x) * w / 2 + abs(dir.y) * h / 2)
    return Offset((c.x - w / 2).coerceIn(unit, max(unit, size.width - w - unit)), (c.y - h / 2).coerceIn(unit, max(unit, size.height - h - unit)))
}

private fun crosshair(ink: Ink, o: Offset, r: Float, c: Color, unit: Float) {
    ink.ring(c, r, o, unit * 0.45f)
    val g = r * 0.45f
    ink.line(c, Offset(o.x - r * 1.7f, o.y), Offset(o.x - g, o.y), unit * 0.4f)
    ink.line(c, Offset(o.x + g, o.y), Offset(o.x + r * 1.7f, o.y), unit * 0.4f)
    ink.line(c, Offset(o.x, o.y - r * 1.7f), Offset(o.x, o.y - g), unit * 0.4f)
    ink.line(c, Offset(o.x, o.y + g), Offset(o.x, o.y + r * 1.7f), unit * 0.4f)
}

/** One size for every label on the sky; only the arrows' amounts are bigger. */
private val LABEL_SIZE = 20.sp
private const val TWO_PI = 2 * PI

private fun rotate(v: Offset, a: Float): Offset {
    val c = cos(a); val s = sin(a)
    return Offset(v.x * c - v.y * s, v.x * s + v.y * c)
}

/** The same angle, between -π and π. */
private fun wrapPi(a: Float): Float = (a - TWO_PI * round(a / TWO_PI)).toFloat()

private const val MAX_ZOOM = 12f
private const val MAX_AUTO_ZOOM = 80f
/** The closest auto zoom still shows this much sky, so there are stars around the pole. */
private const val MIN_FRAME_ARCMIN = 30f

/**
 * The move from the axis to the pole, split into the two bolts: an altitude leg along the
 * image's "up" and an azimuth leg from there to the pole, each with an arrowhead and its amount.
 * Without a location there is no up, so only the straight line is drawn.
 */
private fun DrawScope.boltArrows(ink: Ink, g: Guidance, up: Offset?, axis: Offset, pole: Offset, crossR: Float, text: TextMeasurer, c: Color, unit: Float) {
    val alt = g.altArcmin; val az = g.azArcmin
    if (up == null || alt == null || az == null) {
        ink.line(c.copy(alpha = 0.7f), axis, pole, unit * 0.35f)
        return
    }
    val u = up
    val d = pole - axis
    val corner = axis + u * (d.x * u.x + d.y * u.y)
    val style = TextStyle(fontFamily = SkyFont, fontWeight = FontWeight.Bold, color = c, fontSize = 28.sp)
    // Returns whether the leg was drawn. [gap] leaves room after the previous arrow's point.
    fun leg(from: Offset, to: Offset, label: String, amount: Double, gap: Float = 0f): Boolean {
        val len = (to - from).getDistance()
        if (amount < 0.25 || len < unit * 2f) return false
        val dir = (to - from) / len
        val n = Offset(-dir.y, dir.x)
        val h = min(unit * 4f, len * 0.5f)
        // The shaft stops inside the head, so the head ends in a clean point.
        ink.line(c, from + dir * min(gap, len * 0.3f), to - dir * (h * 0.7f), unit * 0.8f)
        ink.shape(c, Path().apply {
            moveTo(to.x, to.y)
            lineTo(to.x - dir.x * h + n.x * h * 0.55f, to.y - dir.y * h + n.y * h * 0.55f)
            lineTo(to.x - dir.x * h - n.x * h * 0.55f, to.y - dir.y * h - n.y * h * 0.55f)
            close()
        })
        val layout = text.measure("$label ${formatArcmin(amount)}", style, softWrap = false)
        // Beside the leg's middle, on the side away from the other leg.
        // The middle of the part outside the pole's crosshair, so the label never sits on it.
        val clear = if (to == pole) min(len * 0.5f, crossR * 1.7f) else 0f
        val mid = (from + to - dir * clear) / 2f
        val away = if (((from + to) / 2f - (axis + pole) / 2f).let { it.x * n.x + it.y * n.y } >= 0) n else -n
        // If that side runs off the screen, use the other side.
        fun spill(d: Offset): Float {
            val w = layout.size.width; val h = layout.size.height
            val c = mid + d * (unit * 2.5f + abs(d.x) * w / 2 + abs(d.y) * h / 2)
            return max(0f, unit - (c.x - w / 2)) + max(0f, c.x + w / 2 - (size.width - unit)) +
                max(0f, unit - (c.y - h / 2)) + max(0f, c.y + h / 2 - (size.height - unit))
        }
        val side = if (spill(away) > 0f && spill(-away) < spill(away)) -away else away
        ink.text(layout, labelAt(layout.size, mid, side, unit * 2.5f, unit))
        return true
    }
    val first = leg(axis, corner, if (alt >= 0) "Up" else "Down", abs(alt))
    leg(corner, pole, if (az >= 0) "Right" else "Left", abs(az), gap = if (first) unit * 1.5f else 0f)
}
