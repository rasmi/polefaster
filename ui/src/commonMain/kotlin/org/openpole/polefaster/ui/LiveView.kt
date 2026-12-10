package org.openpole.polefaster.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
    /** Frame the pole (and, while adjusting, the axis) automatically, except while the user zooms by hand. */
    var auto by mutableStateOf(true)
    /** When the user last pinched or dragged; the view goes back to automatic a few seconds later. */
    /** When a gesture last moved the view; long ago at first. */
    var touchedMs = Long.MIN_VALUE / 2
    fun reset() { zoom = 1f; pan = Offset.Zero; auto = true }
}

/** The zoom the auto framing holds, and for which step. */
private class HeldFrame {
    var on = false
    var adjusting = false
    var zoom = 1f
    /** Where the axis was (from the pole, image pixels) when it last moved, and how many times it has. */
    var axisAt = Offset.Zero
    var moves = 0
    /** The axis has finished gliding to where it moved, so the view may zoom out to keep it. */
    val arrived = mutableStateOf(true)
    /** The axis has stayed put long enough to zoom in. */
    val settled = mutableStateOf(false)
    /** The last step in zoom was in on the axis (which goes slowly). */
    var zoomingIn = false
    /** Counts double-taps; each one frames afresh. */
    val refits = mutableIntStateOf(0)
    var seen = 0
}

/**
 * The sky as the camera sees it, with the pole, the RA axis, the target ring
 * and star names drawn on top. Pinch to zoom, double-tap to reset the view.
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
) = BoxWithConstraints(modifier.fillMaxSize()) {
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
    val ease = spring<Float>(stiffness = Spring.StiffnessMediumLow)
    // Springs, not fixed-length tweens: they follow a target that moves every frame without restarting.
    val axisPx = manual?.axis ?: snap?.axisPx
    // The axis glides from frame to frame; the pole is drawn where it is, pinned in the middle.
    val axisDx by animateFloatAsState(if (axisPx != null && tgtX != null) axisPx[0].toFloat() - tgtX else 0f, ease, label = "axisDx")
    val axisDy by animateFloatAsState(if (axisPx != null && tgtY != null) axisPx[1].toFloat() - tgtY else 0f, ease, label = "axisDy")
    val ringError = g?.totalArcmin?.toFloat()
    val placeMemory = remember { mutableMapOf<String, Offset>() }

    val adjusting = g != null && (manual?.stage == ManualStage.ADJUST || snap?.phase == Phase.ADJUST || snap?.phase == Phase.DONE)
    // Orientation: while adjusting with a location, the view turns so the zenith is up on the
    // screen (and mirrors if the camera image is flipped). Then "Down" points down the screen and
    // "Right" points right, like the mount in front of you.
    val upV = g?.upPx?.takeIf { adjusting }
    val rightV = g?.rightPx?.takeIf { adjusting }
    val unwrapped = remember { floatArrayOf(0f) }
    if (upV != null) {
        val raw = (-PI / 2 - atan2(upV[1], upV[0])).toFloat()
        // Ignores rounding-sized changes: they would flick between two neighbouring floats forever.
        val turn = wrapPi(raw - unwrapped[0])
        if (abs(turn) > 1e-5f) unwrapped[0] += turn
    } else {
        unwrapped[0] = (round(unwrapped[0] / TWO_PI) * TWO_PI).toFloat()
    }
    val mirror = upV != null && rightV != null &&
        rotate(Offset(rightV[0].toFloat(), rightV[1].toFloat()), unwrapped[0]).x < 0f
    val angle by animateFloatAsState(unwrapped[0], spring(stiffness = Spring.StiffnessMedium), label = "angle")
    val oriented = mirror || abs(wrapPi(angle)) > 1e-3f
    /** Image axes to screen axes, and back. */
    fun m(v: Offset, a: Float = angle): Offset = rotate(v, a).let { if (mirror) Offset(-it.x, it.y) else it }
    fun mInv(v: Offset): Offset = rotate(if (mirror) Offset(-v.x, v.y) else v, -angle)
    // Known while composing, so the very first frame is already framed.
    val canvasSize = IntSize(constraints.maxWidth, constraints.maxHeight)
    // The image covers the whole view (cropping its sides on a phone); pinching out shows all of it.
    fun baseScale(): Float = if (canvasSize.width == 0) 1f else max(canvasSize.width / iw, canvasSize.height / ih)
    fun minZoom(): Float = if (canvasSize.width == 0) 1f else min(canvasSize.width / iw, canvasSize.height / ih) / baseScale()
    fun visibleH(): Float = max(1f, canvasSize.height - insetTop - insetBottom)
    fun viewCenter() = Offset(canvasSize.width / 2f, insetTop + visibleH() / 2f)
    val scaleArcsec = (snap?.solution?.scaleArcsec ?: 30.0).toFloat()
    val held = remember { HeldFrame() }
    // The pole's and the axis's names help at first; once a turn has moved the axis, they fade
    // away for good (until the next time round).
    val names = remember { floatArrayOf(Float.NaN, Float.NaN, 0f) }
    if (manual?.stage == ManualStage.ADJUST || snap?.phase == Phase.ADJUST || snap?.phase == Phase.DONE) {
        if (axisPx != null && tgtX != null && tgtY != null) {
            val dx = axisPx[0].toFloat() - tgtX; val dy = axisPx[1].toFloat() - tgtY
            if (names[0].isNaN()) { names[0] = dx; names[1] = dy }
            else if (hypot(dx - names[0], dy - names[1]) * scaleArcsec / 60f > NAMES_GO_ARCMIN) names[2] = 1f
        }
    } else { names[0] = Float.NaN; names[1] = Float.NaN; names[2] = 0f }
    val namesAlpha by animateFloatAsState(1f - names[2], tween(1200), label = "names")
    // A double-tap frames afresh.
    val refit = held.refits.intValue
    if (refit != held.seen) { held.seen = refit; held.on = false }
    // Auto framing: the pole sits in the middle of the free space, fixed to the sky, so the stars
    // hold still and the axis is seen moving onto it. Only the zoom changes, always about the pole.
    val autoFrame: FloatArray? = if (canvasSize.width == 0 || canvasSize.height == 0 || tgtX == null || tgtY == null) {
        held.on = false
        null
    } else {
        val pole = Offset(tgtX, tgtY)
        val b = baseScale(); val c = viewCenter()
        val unit = min(canvasSize.width, canvasSize.height) / 100f
        // Room from the pole to the edges of the free space, less a margin for the axis's ring. The
        // framing goes by the markers alone: the labels find room around them, not the other way.
        val roomX = canvasSize.width / 2f - 8f * unit; val roomY = visibleH() / 2f - 8f * unit
        // What must stay in view: while adjusting, the axis and the corner of the two arrows;
        // before, the named stars near the pole.
        val pts = if (adjusting && axisPx != null) {
            val axis = Offset(axisPx[0].toFloat(), axisPx[1].toFloat())
            val corner = g?.upPx?.let { up ->
                val u = Offset(up[0].toFloat(), up[1].toFloat())
                axis + u * ((pole - axis).x * u.x + (pole - axis).y * u.y)
            }
            listOfNotNull(axis, corner)
        } else {
            val near = NEAR_POLE_DEG * 3600f / scaleArcsec
            snap?.labels.orEmpty().map { Offset(it.x.toFloat(), it.y.toFloat()) }.filter { (it - pole).getDistance() < near }
        }
        // The closest zoom that still fits them, measured the way the screen will show them.
        val fits = pts.fold(MAX_AUTO_ZOOM) { z, p ->
            val o = m(p - pole, unwrapped[0])
            min(z, min(roomX / max(abs(o.x) * b, 1e-3f), roomY / max(abs(o.y) * b, 1e-3f)))
        }
        val want = if (adjusting) {
            // The farthest point most of the way out, and never closer than a few times the
            // threshold from the pole to the edge, so the last arcminutes stay big.
            val thresholdPx = state.settings.thresholdArcmin.toFloat() * 60f / scaleArcsec
            min(fits * FILL, min(roomX, roomY) / (MIN_FRAME_THRESHOLDS * thresholdPx * b))
        } else {
            // Zoomed in just enough (up to 2×) that the stars fill the screen down to the card.
            val px = tgtX.coerceIn(1f, iw - 1f); val py = tgtY.coerceIn(1f, ih - 1f)
            val need = maxOf(c.x / px, (canvasSize.width - c.x) / (iw - px), c.y / py, (canvasSize.height - insetBottom - c.y) / (ih - py)) / b
            need.coerceIn(1f, MAX_FILL_ZOOM)
        }
        val target = min(want, fits).coerceIn(minZoom() * 0.5f, MAX_AUTO_ZOOM)
        // The zoom holds while the gap changes, so the axis is seen moving. Once the axis has glided
        // to where it moved, the view zooms out if it would leave the screen; it zooms in by a step,
        // once the gap has shrunk by a third, only after the axis has stayed put for a while.
        // A move counts once the axis has shifted a little on screen, not with each frame's noise.
        val axisNow = if (axisPx != null) Offset(axisPx[0].toFloat(), axisPx[1].toFloat()) - pole else Offset.Zero
        if ((axisNow - held.axisAt).getDistance() * b * held.zoom > 2f * unit) {
            held.axisAt = axisNow; held.moves++
            held.arrived.value = false; held.settled.value = false
        }
        if (!held.on || held.adjusting != adjusting) {
            held.on = true; held.adjusting = adjusting; held.zoom = target
        } else if ((held.zoom > fits * 1.001f && (!adjusting || held.arrived.value)) || (!adjusting && target > held.zoom)) {
            held.zoomingIn = false; held.zoom = target
        } else if (target > held.zoom * ZOOM_IN_STEP && (!adjusting || held.settled.value)) {
            // Zooming in waits until the axis has landed, so the move itself is seen, then eases in slowly.
            held.zoomingIn = adjusting; held.zoom = target
        }
        floatArrayOf(tgtX, tgtY, held.zoom)
    }
    // After a move the axis glides into place, then settles once it has stayed put a moment.
    LaunchedEffect(held.moves, adjusting) {
        held.arrived.value = false; held.settled.value = false
        delay(GLIDE_MS)
        held.arrived.value = true
        delay(SETTLE_MS - GLIDE_MS)
        held.settled.value = true
    }
    // A step in zoom glides rather than jumps; zooming in on the axis is slow and soft, so it
    // reads as the view drifting closer, not as a jump.
    val autoZoom by animateFloatAsState(
        autoFrame?.get(2) ?: 1f,
        spring(stiffness = if (held.zoomingIn) ZOOM_IN_STIFFNESS else Spring.StiffnessLow),
        label = "autoZoom",
    )
    val autoOn = transform.auto && autoFrame != null
    // Eases from a hand-set view back to the automatic one (and lets go of it at once on a touch).
    val blend by animateFloatAsState(if (autoOn) 1f else 0f, if (autoOn) spring(stiffness = Spring.StiffnessMediumLow) else snap(), label = "blend")
    val autoFrameState = rememberUpdatedState(autoFrame != null)
    /** Back to the automatic view, framed afresh: following the pole and axis, or the whole image before there is one. */
    fun follow() {
        held.refits.intValue++
        if (autoFrameState.value) transform.auto = true else transform.reset()
    }
    LaunchedEffect(transform.auto) {
        // A few seconds after the last pinch or drag.
        while (!transform.auto) {
            delay(500)
            if (uptimeMs() - transform.touchedMs > FOLLOW_AGAIN_MS) follow()
        }
    }

    val tapState = rememberUpdatedState(onTap)
    val moveState = rememberUpdatedState(onChartMove)
    val chartState = rememberUpdatedState(chartMode)

    fun zoomNow(): Float = if (autoFrame == null || blend == 0f) transform.zoom else transform.zoom + (autoZoom - transform.zoom) * blend
    fun panNow(): Offset {
        val s = baseScale() * zoomNow()
        val auto = autoFrame?.let { -m(Offset((it[0] - iw / 2) * s, (it[1] - ih / 2) * s)) } ?: Offset.Zero
        val want = if (autoFrame == null || blend == 0f) transform.pan else transform.pan + (auto - transform.pan) * blend
        // Following the pole, it stays in the middle even near the image's edge (the sky past the
        // edge is dark like the sky itself). Turned, there is nothing to keep square either.
        if (oriented || (autoFrame != null && blend > 0f)) return want
        // Panned by hand: keep the image covering the screen down to the card (under it only the
        // card's words show), when it is big enough.
        val c = viewCenter()
        fun clamp(v: Float, center: Float, imageSize: Float, viewSize: Float): Float {
            val half = imageSize * s / 2
            if (half * 2 < viewSize) return v
            val lo = viewSize - center - half // right/bottom edge at the view's edge
            val hi = half - center            // left/top edge at 0
            return v.coerceIn(lo, hi)
        }
        return Offset(clamp(want.x, c.x, iw, canvasSize.width.toFloat()), clamp(want.y, c.y, ih, canvasSize.height - insetBottom))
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
    val followState = rememberUpdatedState(::follow)
    val zoomState = rememberUpdatedState(::zoomNow)
    val panState = rememberUpdatedState(::panNow)
    val toImageState = rememberUpdatedState(::toImage)

    // The gestures outlive a composition: they read the size and insets through these.
    val baseScaleState = rememberUpdatedState(::baseScale)
    val minZoomState = rememberUpdatedState(::minZoom)
    val viewCenterState = rememberUpdatedState(::viewCenter)

    Canvas(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .pointerInput(Unit) {
                detectTransformGestures { centroid, panBy, zoomBy, rotation ->
                    if (chartState.value) {
                        val s = baseScaleState.value() * transform.zoom
                        moveState.value(panBy.x / s.toDouble(), panBy.y / s.toDouble(), toRadians(rotation.toDouble()))
                    } else {
                        if (autoState.value) {
                            // Take over from the auto zoom where it is now.
                            transform.zoom = zoomState.value(); transform.pan = panState.value(); transform.auto = false
                        }
                        transform.touchedMs = uptimeMs()
                        val minZoom = minZoomState.value()
                        val newZoom = (transform.zoom * zoomBy).coerceIn(min(minZoom, transform.zoom), MAX_ZOOM)
                        val k = newZoom / transform.zoom
                        val c = viewCenterState.value()
                        transform.pan = (transform.pan - (centroid - c)) * k + (centroid - c) + panBy
                        transform.zoom = newZoom
                        if (newZoom <= minZoom) transform.pan = Offset.Zero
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
                    // Back to the automatic view, however it was zoomed or panned.
                    onDoubleTap = { followState.value() },
                )
            },
    ) {
        val s = baseScale() * zoomNow()
        val img = state.image
        if (img != null) {
            val mid = toScreen(iw / 2, ih / 2)
            withTransform({
                // Applied to the image in reverse order: turn, then mirror.
                if (mirror) scale(-1f, 1f, pivot = mid)
                rotate(toDegrees(angle.toDouble()).toFloat(), pivot = mid)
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

        // The band between the buttons and the card: markers and labels stay in it, not under them.
        val bandTop = insetTop; val bandBottom = size.height - insetBottom
        fun shown(o: Offset, r: Float) = o.y - r >= bandTop && o.y + r <= bandBottom
        // Detected stars, faintly, until the sky is recognised (then the names say more).
        if (snap?.solution == null) snap?.detection?.stars?.take(60)?.forEach { st ->
            val o = toScreen(st.x.toFloat(), st.y.toFloat())
            if (shown(o, unit * 1.6f)) ink.ring(p.sky.copy(alpha = 0.5f), unit * 1.6f, o, unit * 0.25f)
        }
        // Labels are placed last, once every marker and arrow is known, so none sit on another.
        val placer = Placer(size.width, size.height, unit, placeMemory, top = bandTop, bottom = bandBottom)
        val labels = mutableListOf<Pair<Int, () -> Unit>>()
        val labelStyle = TextStyle(fontFamily = SkyFont, fontWeight = FontWeight.Medium, color = p.sky, fontSize = LABEL_SIZE)
        val right = Offset(1f, 0f); val down = Offset(0f, 1f)
        val diag = 0.7071f
        // Star names: hidden while adjusting, when only the axis and pole matter.
        if (!adjusting) snap?.labels?.forEach { l ->
            val o = toScreen(l.x.toFloat(), l.y.toFloat())
            if (!shown(o, unit * 3.4f)) return@forEach
            ink.ring(p.sky, unit * 3f, o, unit * 0.35f)
            placer.circle(o, unit * 3.4f)
            labels += 3 to {
                val layout = text.measure(l.name, labelStyle, softWrap = false)
                val d = unit * 4f
                ink.text(layout, placer.place("star ${l.name}", layout.size, listOf(right, -right, -down, down).map { placer.centre(o, it, d, layout.size) }, o))
            }
        }
        // Manual chart.
        if (manual != null && manual.stage != ManualStage.TAP_STAR) {
            manual.chart.forEach { c ->
                val o = toScreen(c.x, c.y)
                val r = unit * max(0.8f, 3.2f - 0.45f * c.mag)
                ink.ring(p.sky, r, o, unit * 0.35f)
                if (c.name != null && c.mag < 4.5f) ink.text(text.measure(c.name, labelStyle), o + Offset(r + unit, -unit * 1.2f))
            }
        }
        manual?.taps?.forEachIndexed { i, t ->
            val o = toScreen(t[0].toFloat(), t[1].toFloat())
            ink.ring(p.sky, unit * 3f, o, unit * 0.4f)
            ink.text(text.measure("${i + 1}", labelStyle), o + Offset(unit * 3.4f, -unit * 3.4f))
        }

        val within = adjusting && (ringError ?: 99f) < state.settings.thresholdArcmin
        val tColor = if (within) p.good else p.sky
        val pole = toScreen(tgtX ?: iw / 2, tgtY ?: ih / 2)
        val axisO = axisPx?.let { if (tgtX != null && tgtY != null) toScreen(tgtX + axisDx, tgtY + axisDy) else toScreen(it[0].toFloat(), it[1].toFloat()) }
        // While adjusting, the pole's circle is the "aligned" zone, so it grows with the zoom.
        val zonePx = state.settings.thresholdArcmin.toFloat() * 60f / (snap?.solution?.scaleArcsec ?: 30.0).toFloat() * s
        val crossR = if (adjusting) max(unit * 9f, zonePx) else unit * 4.5f
        val axisR = if (adjusting) max(unit * 6f, zonePx * 0.4f) else unit * 2.4f
        // Layers, bottom to top: crosshair, axis, arrows (so an arrow's edge cuts across the others).
        if (tgtX != null) {
            ink.layer()
            crosshair(ink, pole, crossR, tColor, if (adjusting) unit * 1.4f else unit * 1.2f)
            placer.circle(pole, crossR + unit)
            placer.segment(pole - right * crossR * 1.7f, pole + right * crossR * 1.7f, unit)
            placer.segment(pole - down * crossR * 1.7f, pole + down * crossR * 1.7f, unit)
            if (!within && namesAlpha > 0.01f) labels += 1 to {
                val label = text.measure(if (snap?.north == false) "South pole" else "Pole", labelStyle.copy(color = tColor.copy(alpha = namesAlpha)), softWrap = false)
                // Past the pole, on the far side from the axis first, then anywhere else around it.
                val away = axisO?.takeIf { adjusting }?.let { pole - it }
                val side = if ((away?.x ?: 1f) >= 0f) 1f else -1f
                val arm = crossR * 1.7f + unit
                val ring = crossR + unit
                val spots = listOf(
                    Offset(side, 0f) to arm, Offset(side * diag, diag) to ring, down to arm, Offset(side * diag, -diag) to ring,
                    -down to arm, Offset(-side * diag, diag) to ring, Offset(-side, 0f) to arm, Offset(-side * diag, -diag) to ring,
                )
                ink.text(label, placer.place("pole", label.size, spots.map { (d, dist) -> placer.centre(pole, d, dist, label.size) }, pole))
            }
        }
        if (axisO != null) {
            ink.layer()
            ink.dot(if (within) p.good else p.sky, if (adjusting) unit * 1.2f else axisR * 0.5f, axisO)
            ink.ring(if (within) p.good else p.sky, axisR, axisO, if (adjusting) unit * 0.55f else unit * 0.35f)
            placer.circle(axisO, axisR + unit)
            if (!within && namesAlpha > 0.01f) labels += 2 to {
                val label = text.measure("Axis", labelStyle.copy(color = p.sky.copy(alpha = namesAlpha)), softWrap = false)
                // Behind the axis (away from the pole) first, then a little further out. When the
                // axis is in among the pole and the arrows with no room left, it goes unnamed.
                val away = (axisO - pole).let { if (it.getDistance() > 1f) it / it.getDistance() else Offset(-diag, -diag) }
                val dirs = listOf(right, -right, down, -down, Offset(diag, diag), Offset(-diag, diag), Offset(diag, -diag), Offset(-diag, -diag))
                    .sortedByDescending { it.x * away.x + it.y * away.y }
                val spots = listOf(axisR + unit, axisR + unit * 4f).flatMap { dist -> dirs.map { placer.centre(axisO, it, dist, label.size) } }
                placer.placeIfClear("axis", label.size, spots, axisO)?.let { ink.text(label, it) }
            }
        }
        if (tgtX != null && axisO != null && (adjusting && snap?.solution != null || manual?.stage == ManualStage.ADJUST)) {
            ink.layer()
            // The arrows need a location; until there is one the card says it is waiting.
            if (!within && g?.upPx != null) boltArrows(ink, placer, labels, g!!, g.upPx?.let { m(Offset(it[0].toFloat(), it[1].toFloat())) }, axisO, pole, text, tColor, unit)
        }
        // Most important first: the arrows' amounts, then the pole, the axis, star names.
        labels.sortedBy { it.first }.forEach { it.second() }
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
private const val FOLLOW_AGAIN_MS = 5000L
private const val MAX_FILL_ZOOM = 2f
private const val MAX_AUTO_ZOOM = 80f
/** Named stars this close to the pole are kept in view with it before adjusting. */
private const val NEAR_POLE_DEG = 1.5f
/** While adjusting, the view zooms so the farthest marker is this far out to the edge of the room. */
private const val FILL = 0.9f
/** The view zooms in once it could zoom this much closer. */
private const val ZOOM_IN_STEP = 1.2f
/** Once the axis has moved this far from where adjusting began, arcminutes, the pole's and axis's names fade. */
private const val NAMES_GO_ARCMIN = 0.5f
/** How long the axis takes to glide to where it moved. */
private const val GLIDE_MS = 500L
/** How long after a move the view may zoom in on the axis (once it has glided into place). */
private const val SETTLE_MS = 800L
/** How stiff the zoom in on the axis is: low, so it starts gently and takes a couple of seconds. */
private const val ZOOM_IN_STIFFNESS = 6f
/** The closest auto zoom still shows this many thresholds from the pole to the nearer edge. */
private const val MIN_FRAME_THRESHOLDS = 4f

/**
 * The move from the axis to the pole, split into the two bolts: an altitude leg along the
 * image's "up" and an azimuth leg from there to the pole, each with an arrowhead and its amount.
 * Without a location there is no up, so only the straight line is drawn.
 */
private fun DrawScope.boltArrows(
    ink: Ink, placer: Placer, labels: MutableList<Pair<Int, () -> Unit>>,
    g: Guidance, up: Offset?, axis: Offset, pole: Offset, text: TextMeasurer, c: Color, unit: Float,
) {
    val alt = g.altArcmin ?: return; val az = g.azArcmin ?: return
    val u = up ?: return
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
        placer.segment(from, to, unit * 1.2f)
        placer.circle(to - dir * (h * 0.5f), h * 0.6f)
        labels += 0 to {
            // Just beside its leg, on the side away from the other leg if there's room, sliding
            // along the leg to stay on screen and clear of the rest. Only the last leg's label may
            // slide past its point (past the pole), so the first's never reads as the second's; the
            // first's goes on its line just before the axis instead. Smaller only if nothing is clear.
            val away = if (((from + to) / 2f - (axis + pole) / 2f).let { it.x * n.x + it.y * n.y } >= 0) n else -n
            val sides = listOf(away, -away)
            val last = to == pole
            val words = "$label ${formatArcmin(amount)}"
            val big = text.measure(words, style, softWrap = false)
            placer.alongIfClear(label, big.size, from, to, sides, unit * 1.5f, last, !last)?.let { ink.text(big, it) }
                ?: text.measure(words, style.copy(fontSize = LABEL_SIZE), softWrap = false).let { small ->
                    ink.text(small, placer.along(label, small.size, from, to, sides, unit * 1.5f, last, !last))
                }
        }
        return true
    }
    val first = leg(axis, corner, if (alt >= 0) "Up" else "Down", abs(alt))
    leg(corner, pole, if (az >= 0) "Right" else "Left", abs(az), gap = if (first) unit * 1.5f else 0f)
}
