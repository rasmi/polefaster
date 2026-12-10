package org.openpole.polefaster.core.align

import org.openpole.polefaster.core.image.Detection
import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.core.image.StarDetector
import org.openpole.polefaster.core.sky.Astro
import org.openpole.polefaster.core.sky.Catalog
import org.openpole.polefaster.core.sky.SkyStar
import org.openpole.polefaster.core.solve.PlateSolver
import org.openpole.polefaster.core.solve.Solution
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.time.TimeSource

data class EngineConfig(
    /** Aligned when the error is under this, arcminutes. */
    val thresholdArcmin: Double = 2.0,
    /**
     * ...for this many solved frames in a row. Frames, not seconds: exposures run from 0.1 s to
     * 4 s. The first frame after the bolts stop may have been exposed partly while they moved;
     * the next one shows where the mount settled.
     */
    val holdFrames: Int = 2,
    /** Aim at the true pole instead of the refracted pole the camera sees. */
    val aimTruePole: Boolean = false,
    /**
     * Rotation in RA needed to fit the axis, degrees. Any shift of the mount or camera between the
     * two positions turns into axis error times 1 / (2 sin(turn / 2)): 1.3× at 45°, 1× at 60°.
     */
    val minRotationDeg: Double = 45.0,
    val latDeg: Double? = null,
    val lonDeg: Double? = null,
    /** An axis measured on an earlier night with this camera and mount. */
    val savedAxis: AxisCalibration? = null,
)

enum class Phase { SEARCHING, AXIS, ADJUST, DONE }

enum class AxisStage { ROTATE, KEEP_ROTATING, SETTLING }

/** Where the RA axis crosses the image, and the lens it was measured with. */
data class AxisCalibration(val x: Double, val y: Double, val scaleArcsec: Double, val parity: Int)

data class Label(val name: String, val x: Double, val y: Double)

data class AlignmentResult(val errorArcmin: Double, val elapsedMs: Long)

/** Everything the UI needs about one processed frame. */
class Snapshot(
    val phase: Phase,
    val frame: Frame,
    val detection: Detection,
    val solution: Solution?,
    val north: Boolean?,
    val problem: Problem?,
    /** Where the pole target is in this frame. */
    val polePx: DoubleArray?,
    val axisPx: DoubleArray?,
    val guidance: Guidance?,
    /** True once consecutive solves agree, so the guidance can be trusted. */
    val guidanceSteady: Boolean,
    val axisStage: AxisStage?,
    val rotationDeg: Double,
    val holdProgress: Double,
    val labels: List<Label>,
    val result: AlignmentResult?,
    val usingSavedAxis: Boolean,
    val solveMs: Long,
)

/**
 * The alignment flow, frame by frame: find the pole, find the RA axis from a
 * rotation, then guide the bolts until the axis sits on the pole. Pure
 * Kotlin, so whole sessions (simulated or recorded) run in tests.
 */
class AlignmentEngine(private val catalog: Catalog, config: EngineConfig = EngineConfig()) {
    var config: EngineConfig = config
        private set

    private val detector = StarDetector()
    private val solvers = HashMap<Boolean, PlateSolver>()
    private var solverDay = Long.MIN_VALUE

    var phase = Phase.SEARCHING; private set
    private var north: Boolean? = config.latDeg?.let { it >= 0 }
    private var last: PlacedFrame? = null
    private var lastSolution: Solution? = null
    private var sessionStart = -1L

    private var axisRef: PlacedFrame? = null
    private var axisRefSolution: Solution? = null
    private var pendingAxis: AxisFitResult? = null
    var axis: AxisCalibration? = null; private set
    private var usingSaved = false

    private var lastGuidance: Guidance? = null
    private var lastGuidanceTime = 0L
    /** The guidance last reported, held while each new solve is within the noise of it. */
    private var shown: Guidance? = null
    private var holdCount = 0
    private var result: AlignmentResult? = null

    fun updateConfig(c: EngineConfig) {
        if (c.latDeg != null) north = c.latDeg >= 0
        config = c
    }

    /** Start over from finding the pole. */
    fun restart() {
        phase = Phase.SEARCHING; sessionStart = -1; last = null; lastSolution = null
        axis = null; usingSaved = false; resetAxisSearch(); resetHold(); result = null
    }

    /** Measure the axis again (for example after moving the camera). */
    fun remeasureAxis() {
        axis = null; usingSaved = false; resetAxisSearch(); resetHold(); result = null
        phase = if (lastSolution != null) Phase.AXIS else Phase.SEARCHING
    }

    /** Use an axis found by hand (three taps on one star). */
    fun setAxis(x: Double, y: Double) {
        val s = lastSolution
        axis = AxisCalibration(x, y, s?.scaleArcsec ?: 0.0, s?.wcs?.parity ?: 0)
        usingSaved = false; resetHold(); result = null
        phase = Phase.ADJUST
    }

    /** Go back to adjusting after reaching the target. */
    private fun resetAxisSearch() { axisRef = null; axisRefSolution = null; pendingAxis = null }
    private fun resetHold() { holdCount = 0; lastGuidance = null; shown = null }

    private fun solverFor(n: Boolean, timeMs: Long, w: Int, h: Int): PlateSolver {
        val day = timeMs / 86_400_000L
        if (day != solverDay) { solvers.clear(); solverDay = day }
        return solvers.getOrPut(n) {
            val sky: List<SkyStar> = catalog.forDate(timeMs, n)
            PlateSolver(sky, Astro.cip(timeMs).let { if (n) it else -it }, w, h)
        }
    }

    /** Builds the solver index ahead of the first frame (it takes a moment on a phone). */
    fun prepare(timeMs: Long, w: Int = Frame.POLEMASTER_WIDTH, h: Int = Frame.POLEMASTER_HEIGHT) {
        val n = north
        if (n == null) { solverFor(true, timeMs, w, h); solverFor(false, timeMs, w, h) } else solverFor(n, timeMs, w, h)
    }

    fun process(frame: Frame): Snapshot {
        if (sessionStart < 0) sessionStart = frame.timeMs
        val det = detector.detect(frame)
        val t0 = TimeSource.Monotonic.markNow()
        val sol = solve(frame, det)
        val solveMs = t0.elapsedNow().inWholeMilliseconds
        val placed = sol?.let { PlacedFrame(it.wcs, frame.timeMs) }
        val problem = if (sol == null) Diagnosis.of(det, true) else null

        var axisStage: AxisStage? = null
        var rotation = 0.0
        var guidance: Guidance? = null
        var steady = false
        var hold = 0.0
        val prev = last

        if (sol != null && placed != null) {
            when (phase) {
                Phase.SEARCHING -> {
                    val saved = config.savedAxis
                    if (saved != null && saved.parity == sol.wcs.parity &&
                        abs(saved.scaleArcsec - sol.scaleArcsec) < 0.03 * saved.scaleArcsec
                    ) {
                        axis = saved; usingSaved = true; phase = Phase.ADJUST
                    } else {
                        phase = Phase.AXIS
                    }
                }
                else -> Unit
            }
            if (phase == Phase.AXIS) {
                val r = axisStep(placed, sol, prev)
                axisStage = r.first; rotation = r.second
            }
            if (phase == Phase.ADJUST || phase == Phase.DONE) {
                val a = axis!!
                val zen = zenith(frame.timeMs)
                val target = GuidanceMath.target(frame.timeMs, zen, north ?: true, config.aimTruePole)
                guidance = GuidanceMath.compute(sol.wcs, a.x, a.y, target, zen)
                if (guidance != null) {
                    val lg = lastGuidance
                    steady = lg != null && frame.timeMs - lastGuidanceTime < 15_000 &&
                        abs(lg.totalArcmin - guidance.totalArcmin) < max(0.5, 0.25 * guidance.totalArcmin) &&
                        sol.matches.size >= 8
                    lastGuidance = guidance; lastGuidanceTime = frame.timeMs
                    if (phase == Phase.ADJUST) {
                        if (steady && guidance.totalArcmin < config.thresholdArcmin) {
                            holdCount++
                            hold = (holdCount.toDouble() / config.holdFrames).coerceAtMost(1.0)
                            if (hold >= 1.0) {
                                phase = Phase.DONE
                                result = AlignmentResult(guidance.totalArcmin, frame.timeMs - sessionStart)
                            }
                        } else if (guidance.totalArcmin >= config.thresholdArcmin) {
                            holdCount = 0
                        }
                    } else if (steady && guidance.totalArcmin >= config.thresholdArcmin * LEAVE_FACTOR) {
                        // Moved off after aligning (a bump, or turning the bolts again): back to the arrows.
                        phase = Phase.ADJUST; resetHold(); result = null
                    } else {
                        hold = 1.0
                    }
                }
            }
            last = placed; lastSolution = sol
        } else if (phase == Phase.AXIS) {
            axisStage = AxisStage.SETTLING
        }

        val zen = sol?.let { zenith(frame.timeMs) }
        val poleTarget = sol?.let {
            GuidanceMath.target(frame.timeMs, zen, north ?: true, config.aimTruePole).let { t -> it.wcs.skyToPixel(t) }
        }
        val a = axis
        return Snapshot(
            phase = phase, frame = frame, detection = det, solution = sol, north = north, problem = problem,
            polePx = poleTarget, axisPx = a?.let { doubleArrayOf(it.x, it.y) },
            guidance = guidance?.let { steadied(it, sol!!.scaleArcsec) }, guidanceSteady = steady, axisStage = axisStage, rotationDeg = rotation,
            holdProgress = hold, labels = sol?.let { labels(it, frame) } ?: emptyList(), result = result,
            usingSavedAxis = usingSaved, solveMs = solveMs,
        )
    }

    /**
     * The guidance to report: the last one reported while this solve is within the noise of it,
     * so on a still mount the arrows and numbers hold still instead of shifting with each solve.
     * (The hold and the result go by each solve as it is.)
     */
    private fun steadied(g: Guidance, scaleArcsec: Double): Guidance {
        val s = shown
        val near = s != null && s.axisX == g.axisX && s.axisY == g.axisY && (s.altArcmin == null) == (g.altArcmin == null) &&
            hypot(g.targetX - s.targetX, g.targetY - s.targetY) * scaleArcsec / 60 < NOISE_ARCMIN &&
            abs((g.altArcmin ?: 0.0) - (s.altArcmin ?: 0.0)) < NOISE_ARCMIN &&
            abs((g.azArcmin ?: 0.0) - (s.azArcmin ?: 0.0)) < NOISE_ARCMIN
        if (near) return s!!
        shown = g
        return g
    }

    private fun zenith(timeMs: Long) = config.latDeg?.let { lat ->
        config.lonDeg?.let { lon -> GuidanceMath.zenithGcrs(timeMs, lat, lon) }
    }

    private fun solve(frame: Frame, det: Detection): Solution? {
        val stars = det.stars
        if (stars.size < 6) return null
        val n = north
        val prevSol = lastSolution
        if (n != null && prevSol != null) {
            solverFor(n, frame.timeMs, frame.width, frame.height).solveNear(prevSol.wcs, stars)?.let { return it }
        }
        val order = if (n != null) listOf(n) else listOf(true, false)
        for (h in order) {
            val s = solverFor(h, frame.timeMs, frame.width, frame.height).solve(stars)
            if (s != null) {
                if (north == null) north = h
                return s
            }
        }
        return null
    }

    /** One frame of the axis step. Returns the stage and the rotation so far. */
    private fun axisStep(cur: PlacedFrame, sol: Solution, prev: PlacedFrame?): Pair<AxisStage, Double> {
        val n = north ?: true
        val still = prev != null && AxisFit.motionPx(prev, cur) < 4.0
        val ref = axisRef
        if (ref == null) {
            if (still || prev == null) { axisRef = cur; axisRefSolution = sol }
            return AxisStage.ROTATE to 0.0
        }
        val rot = AxisFit.rotationAboutPole(ref, cur, n)
        if (abs(rot) < 3.0) {
            // Not turned yet: keep the reference fresh.
            if (still) { axisRef = cur; axisRefSolution = sol }
            pendingAxis = null
            return AxisStage.ROTATE to rot
        }
        if (!still) { pendingAxis = null; return AxisStage.SETTLING to rot }
        if (abs(rot) < config.minRotationDeg) return AxisStage.KEEP_ROTATING to rot

        val guess = rigidGuess(axisRefSolution!!, sol) ?: doubleArrayOf(cur.wcs.cx, cur.wcs.cy)
        val fit = AxisFit.fit(ref, cur, guess[0], guess[1])
        if (fit == null || fit.residualPx > 3.0) { pendingAxis = null; return AxisStage.SETTLING to rot }
        val p = pendingAxis
        if (p != null && hypot(p.x - fit.x, p.y - fit.y) < AXIS_AGREE_PX) {
            // Two still frames agree: the axis is confirmed. Noise alone moves the fit about 0.1 px,
            // so a bigger change means the mount is still settling after the turn.
            axis = AxisCalibration(fit.x, fit.y, sol.scaleArcsec, sol.wcs.parity)
            usingSaved = false
            phase = Phase.ADJUST
            resetHold()
        } else {
            pendingAxis = fit
        }
        return AxisStage.SETTLING to rot
    }

    private fun rigidGuess(a: Solution, b: Solution): DoubleArray? {
        val byHip = HashMap<Int, Int>()
        for ((i, s) in a.matches) byHip[s.hip] = i
        val p1 = ArrayList<DoubleArray>(); val p2 = ArrayList<DoubleArray>()
        val ra = a.wcs; val rb = b.wcs
        for ((_, s) in b.matches) {
            if (s.hip !in byHip) continue
            val q1 = ra.skyToPixel(s.dir) ?: continue
            val q2 = rb.skyToPixel(s.dir) ?: continue
            p1.add(q1); p2.add(q2)
        }
        return AxisFit.rigidGuess(p1, p2)
    }

    private val named = HashMap<Boolean, List<SkyStar>>()
    private var namedDay = Long.MIN_VALUE

    private fun labels(sol: Solution, frame: Frame): List<Label> {
        val day = frame.timeMs / 86_400_000L
        if (day != namedDay) { named.clear(); namedDay = day }
        val n = north ?: true
        val stars = named.getOrPut(n) { catalog.forDate(frame.timeMs, n, 6.5f).filter { it.name != null } }
        val out = ArrayList<Label>()
        for (s in stars) {
            val name = s.name ?: continue
            val p = sol.wcs.skyToPixel(s.dir) ?: continue
            if (p[0] in 0.0..frame.width.toDouble() && p[1] in 0.0..frame.height.toDouble()) out.add(Label(name, p[0], p[1]))
        }
        return out
    }
}

/** Solves closer than this to the guidance shown are taken as noise, arcminutes (the last digit shown). */
private const val NOISE_ARCMIN = 0.1

/** Once aligned, the error must grow this much past the threshold to go back to adjusting, so noise near it doesn't flick between the two. */
private const val LEAVE_FACTOR = 1.25

/** How closely two fits of the axis after the turn must agree, pixels (0.5 px is 15″). */
private const val AXIS_AGREE_PX = 0.5
