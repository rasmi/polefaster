package org.openpole.polefaster.core

import org.openpole.polefaster.core.align.AlignmentEngine
import org.openpole.polefaster.core.align.AxisCalibration
import org.openpole.polefaster.core.align.AxisFit
import org.openpole.polefaster.core.align.EngineConfig
import org.openpole.polefaster.core.align.Phase
import org.openpole.polefaster.core.align.PlacedFrame
import org.openpole.polefaster.core.align.Snapshot
import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.core.image.StarDetector
import org.openpole.polefaster.core.session.SessionFile
import org.openpole.polefaster.core.sim.SimConfig
import org.openpole.polefaster.core.sim.SkySimulator
import org.openpole.polefaster.core.sky.Astro
import org.openpole.polefaster.core.solve.PlateSolver
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Whole alignment sessions on a simulated mount: a scripted user rotates RA
 * when asked and turns the bolts by what the app says (imperfectly). The
 * final error is checked against the simulator's ground truth, not against
 * the app's own estimate.
 */
class SessionTest {
    private val cat = TestSky.catalog
    private val start = 1796360400000L

    class Run(val frames: Int, val snapshots: List<Snapshot>, val sim: SkySimulator, val endMs: Long)

    private fun run(
        c: SimConfig,
        cfg: EngineConfig,
        recorder: SessionFile.Writer? = null,
        bolt: Double = 0.8,
        maxFrames: Int = 120,
    ): Run {
        val sim = SkySimulator(cat, c)
        val engine = AlignmentEngine(cat, cfg)
        val snaps = ArrayList<Snapshot>()
        var t = start
        var rotated = 0.0
        for (i in 0 until maxFrames) {
            val f = sim.render(t, 1_000_000)
            recorder?.frame(f)
            val s = engine.process(f)
            snaps.add(s)
            when (s.phase) {
                Phase.AXIS -> if (rotated < 60 && s.solution != null) { sim.rotateRa(30.0); rotated += 30 }
                Phase.ADJUST -> {
                    val g = s.guidance
                    if (g != null && s.guidanceSteady && g.totalArcmin > cfg.thresholdArcmin * 0.6) {
                        sim.adjust(g.altArcmin!! * bolt, g.azArcmin!! * bolt)
                    }
                }
                Phase.DONE -> return Run(i + 1, snaps, sim, t)
                else -> Unit
            }
            t += 1500
        }
        return Run(maxFrames, snaps, sim, t)
    }

    private fun assertAligned(r: Run, aimTrue: Boolean, threshold: Double = 2.0) {
        val last = r.snapshots.last()
        assertEquals(Phase.DONE, last.phase, "did not finish in ${r.frames} frames: ${r.snapshots.map { it.phase }.distinct()}")
        val result = assertNotNull(last.result)
        val truth = r.sim.trueErrorArcmin(r.endMs, aimTrue)
        println("finished in ${r.frames} frames (${result.elapsedMs / 1000} s): app says ${"%.2f".format(result.errorArcmin)}′, truth ${"%.2f".format(truth)}′")
        assertTrue(truth < threshold, "true error $truth′")
        assertTrue(kotlin.math.abs(truth - result.errorArcmin) < 0.5, "app ${result.errorArcmin}′ vs truth $truth′")
        assertTrue(result.elapsedMs < 180_000, "took ${result.elapsedMs} ms")
    }

    @Test
    fun alignsNorth() {
        val c = SimConfig(latDeg = 52.0, lonDeg = 5.0)
        assertAligned(run(c, EngineConfig(latDeg = c.latDeg, lonDeg = c.lonDeg)), aimTrue = false)
    }

    @Test
    fun alignsSouthToTheTruePole() {
        val c = SimConfig(latDeg = -33.9, lonDeg = 151.2, altErrorArcmin = -120.0, azErrorArcmin = 90.0, cameraRollDeg = 200.0)
        assertAligned(run(c, EngineConfig(latDeg = c.latDeg, lonDeg = c.lonDeg, aimTruePole = true)), aimTrue = true)
    }

    @Test
    fun alignsWithAMirroredLowAltitudeView() {
        val c = SimConfig(latDeg = 22.0, lonDeg = -110.0, mirrored = true, scaleArcsec = 35.0, k1 = 0.008)
        assertAligned(run(c, EngineConfig(latDeg = c.latDeg, lonDeg = c.lonDeg)), aimTrue = false)
    }

    @Test
    fun movingOffAfterAligningBringsBackTheArrows() {
        val c = SimConfig(latDeg = 52.0, lonDeg = 5.0)
        val cfg = EngineConfig(latDeg = c.latDeg, lonDeg = c.lonDeg)
        val sim = SkySimulator(cat, c)
        val engine = AlignmentEngine(cat, cfg)
        var t = start
        var rotated = 0.0
        val phases = mutableListOf<Phase>()
        var bumped = false
        for (i in 0 until 160) {
            val s = engine.process(sim.render(t, 1_000_000))
            phases.add(s.phase)
            when (s.phase) {
                Phase.AXIS -> if (rotated < 60 && s.solution != null) { sim.rotateRa(30.0); rotated += 30 }
                Phase.ADJUST -> if (bumped) break else s.guidance?.takeIf { s.guidanceSteady && it.totalArcmin > 1.2 }
                    ?.let { sim.adjust(it.altArcmin!! * 0.8, it.azArcmin!! * 0.8) }
                // A knock on the mount after aligning.
                Phase.DONE -> if (!bumped) { sim.adjust(8.0, 0.0); bumped = true }
                else -> Unit
            }
            t += 1500
        }
        assertTrue(bumped, "never aligned: ${phases.distinct()}")
        assertEquals(Phase.ADJUST, phases.last(), "stayed aligned after the bump")
    }

    @Test
    fun guidanceHoldsStillOnAStillMountAndFollowsATurn() {
        val c = SimConfig(latDeg = -33.9, lonDeg = 151.2)
        val sim = SkySimulator(cat, c)
        val engine = AlignmentEngine(cat, EngineConfig(latDeg = c.latDeg, lonDeg = c.lonDeg))
        var t = start
        var rotated = 0
        var s = engine.process(sim.render(t, 1_000_000))
        while (!(s.phase == Phase.ADJUST && s.guidanceSteady) && t < start + 120_000) {
            t += 1500; s = engine.process(sim.render(t, 1_000_000))
            if (s.phase == Phase.AXIS && s.solution != null && rotated < 2) { sim.rotateRa(30.0); rotated++ }
        }
        // Close to the pole, where the last digit shows each solve's noise: a short exposure, many frames.
        val g0 = s.guidance!!
        sim.adjust(g0.altArcmin!! * 0.97, g0.azArcmin!! * 0.97)
        val shown = (0 until 20).map { t += 530; engine.process(sim.render(t, 400_000)).guidance!! }.drop(1)
        assertEquals(1, shown.distinct().size, "the same guidance every frame")
        // A small turn of a bolt shows at once.
        sim.adjust(0.0, 0.5)
        t += 530
        val after = engine.process(sim.render(t, 400_000)).guidance!!
        assertTrue(abs(after.azArcmin!! - shown.last().azArcmin!! + 0.5) < 0.1, "az ${shown.last().azArcmin} to ${after.azArcmin}")
    }

    @Test
    fun axisFitFindsTheTrueAxis() {
        val c = SimConfig()
        val sim = SkySimulator(cat, c)
        val solver = PlateSolver(cat.forDate(start, true), Astro.cip(start), c.width, c.height)
        val det = StarDetector()
        val f1 = sim.render(start, 1_000_000)
        val s1 = solver.solve(det.detect(f1).stars)!!
        sim.rotateRa(-55.0)
        val t2 = start + 40_000 // Earth turns 10′ in between; the fit must not care.
        val f2 = sim.render(t2, 1_000_000)
        val s2 = solver.solve(det.detect(f2).stars)!!
        val fit = AxisFit.fit(PlacedFrame(s1.wcs, start), PlacedFrame(s2.wcs, t2), 640.0, 480.0)!!
        val truth = sim.axisPixel()
        val err = hypot(fit.x - truth[0], fit.y - truth[1])
        println("axis off by $err px, rotation ${fit.rotationDeg}°")
        assertTrue(err < 1.0, "axis off by $err px")
        assertTrue(kotlin.math.abs(kotlin.math.abs(fit.rotationDeg) - 55.0) < 0.5)
    }

    @Test
    fun savedAxisSkipsTheRotation() {
        val c = SimConfig()
        val sim = SkySimulator(cat, c)
        val axis = sim.axisPixel()
        val saved = AxisCalibration(axis[0], axis[1], c.scaleArcsec, 1)
        val engine = AlignmentEngine(cat, EngineConfig(latDeg = c.latDeg, lonDeg = c.lonDeg, savedAxis = saved))
        val s = engine.process(sim.render(start, 1_000_000))
        assertEquals(Phase.ADJUST, s.phase)
        assertTrue(s.usingSavedAxis)
        val g = assertNotNull(s.guidance)
        val truth = sim.trueCorrectionArcmin(false)
        assertTrue(kotlin.math.abs(g.altArcmin!! - truth[0]) < 0.5 && kotlin.math.abs(g.azArcmin!! - truth[1]) < 0.5, "guidance ${g.altArcmin}, ${g.azArcmin} vs $truth")
    }

    @Test
    fun recordedSessionReplaysTheSame() {
        val c = SimConfig(seed = 5)
        val cfg = EngineConfig(latDeg = c.latDeg, lonDeg = c.lonDeg)
        val bytes = ByteArrayOutputStream()
        val live = SessionFile.Writer(bytes).use { w -> w.log(start, "simulated session"); run(c, cfg, recorder = w) }
        val frames = SessionFile.read(ByteArrayInputStream(bytes.toByteArray()))
            .filterIsInstance<SessionFile.Entry.FrameEntry>().map { it.frame }.toList()
        assertEquals(live.frames, frames.size)
        val engine = AlignmentEngine(cat, cfg)
        val replay = frames.map { f: Frame -> engine.process(f) }
        assertEquals(live.snapshots.map { it.phase }, replay.map { it.phase })
        assertEquals(live.snapshots.last().result, replay.last().result)
        println("session file: ${bytes.size() / 1024} KB for ${frames.size} frames")
    }
}
