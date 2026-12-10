package org.openpole.polefaster.bench

import org.openpole.polefaster.core.align.AlignmentEngine
import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.core.image.StarDetector
import org.openpole.polefaster.core.sim.SimConfig
import org.openpole.polefaster.core.sim.SkySimulator
import org.openpole.polefaster.core.sky.Astro
import org.openpole.polefaster.core.sky.Catalog
import org.openpole.polefaster.core.solve.PlateSolver
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

/** Timings for one step, in milliseconds. */
class Timing(val name: String) {
    val ms = ArrayList<Double>()

    inline fun <T> time(block: () -> T): T {
        val t0 = TimeSource.Monotonic.markNow()
        val r = block()
        ms.add(t0.elapsedNow().toDouble(DurationUnit.MILLISECONDS))
        return r
    }

    fun median(): Double = ms.sorted().let { if (it.isEmpty()) Double.NaN else it[it.size / 2] }
    fun p90(): Double = ms.sorted().let { if (it.isEmpty()) Double.NaN else it[minOf(it.size - 1, (it.size * 9) / 10)] }
    fun max(): Double = ms.maxOrNull() ?: Double.NaN
}

/**
 * Runs the parts of an alignment session that cost time on a phone or a
 * laptop: building the solver's index, finding stars in a 1280 × 960 frame,
 * solving it cold, and the engine's frame-by-frame loop. The frames come
 * from the sky simulator, which renders them the same way on every platform,
 * so the [checks] lines must match between the JVM and WebAssembly runs.
 */
class Bench(private val log: (String) -> Unit = {}) {
    val timings = LinkedHashMap<String, Timing>()
    val checks = ArrayList<String>()

    private fun t(name: String) = timings.getOrPut(name) { Timing(name) }

    fun run(catalogBytes: ByteArray, frames: Int = 12, rounds: Int = 2): Bench {
        val catalog = t("Parse the star catalog").time { Catalog.parse(catalogBytes) }
        log("catalog: ${catalog.stars.size} stars")
        val start = 1_765_400_000_000L // 2025-12-10, a fixed night so every run sees the same sky
        val places = listOf(
            "north" to SimConfig(latDeg = 52.0, lonDeg = 5.0),
            "south" to SimConfig(latDeg = -34.0, lonDeg = 151.0, scaleArcsec = 26.0, mirrored = true),
        )
        repeat(rounds) { round ->
            for ((label, cfg) in places) {
                val north = cfg.latDeg >= 0
                val sky = t("Stars for the date").time { catalog.forDate(start, north) }
                val pole = Astro.cip(start).let { if (north) it else -it }
                val solver = t("Build the solver index").time { PlateSolver(sky, pole, cfg.width, cfg.height) }
                val sim = SkySimulator(catalog, cfg)
                val detector = StarDetector()
                val engine = AlignmentEngine(catalog)
                t("Engine prepare (both poles)").time { engine.prepare(start) }
                for (i in 0 until frames) {
                    val time = start + i * 2_000L
                    val frame: Frame = t("Render a simulated frame").time { sim.render(time, 1_000_000) }
                    val det = t("Find stars").time { detector.detect(frame) }
                    val sol = t("Solve cold (no prior)").time { solver.solve(det.stars) }
                    val snap = t("Engine: one frame").time { engine.process(frame) }
                    if (round == 0 && i == 0) {
                        checks.add(
                            "$label: ${det.stars.size} stars, solved ${sol != null}, " +
                                "scale ${sol?.scaleArcsec?.let { fixed(it, 4) }} arcsec/px, ${sol?.matches?.size} matches, " +
                                "engine phase ${snap.phase}",
                        )
                    }
                    if (i % 3 == 2) sim.rotateRa(20.0)
                }
                log("round ${round + 1}, $label: done")
            }
        }
        return this
    }

    fun report(platform: String): String = buildString {
        appendLine("PoleFaster core benchmark on $platform")
        appendLine()
        appendLine("step | runs | median ms | p90 ms | max ms")
        for (tm in timings.values) {
            appendLine("${tm.name} | ${tm.ms.size} | ${fixed(tm.median(), 1)} | ${fixed(tm.p90(), 1)} | ${fixed(tm.max(), 1)}")
        }
        appendLine()
        appendLine("Checks (must match across platforms):")
        for (c in checks) appendLine("  $c")
    }

    companion object {
        /** [x] with [digits] decimals, without String.format (not available outside the JVM). */
        fun fixed(x: Double, digits: Int): String {
            if (x.isNaN()) return "-"
            var p = 1L
            repeat(digits) { p *= 10 }
            val n = (abs(x) * p).roundToLong()
            val sign = if (x < 0 && n != 0L) "-" else ""
            if (digits == 0) return "$sign$n"
            return "$sign${n / p}.${(n % p).toString().padStart(digits, '0')}"
        }
    }
}
