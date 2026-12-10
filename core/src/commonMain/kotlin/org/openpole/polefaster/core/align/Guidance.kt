package org.openpole.polefaster.core.align

import org.openpole.polefaster.core.sky.Astro
import org.openpole.polefaster.core.sky.Vec3
import org.openpole.polefaster.core.solve.Wcs
import kotlin.math.hypot

/**
 * How far the polar axis is from the target and which way to move it.
 *
 * [altArcmin] > 0 means raise the axis; [azArcmin] > 0 means move it right
 * as seen standing behind the mount facing the pole. Both are null when the
 * observer's location is unknown (the direction to the zenith is needed to
 * split the error).
 */
class Guidance(
    val totalArcmin: Double,
    val altArcmin: Double?,
    val azArcmin: Double?,
    val targetX: Double,
    val targetY: Double,
    val axisX: Double,
    val axisY: Double,
    /** Unit image vectors for "up" (toward the zenith) and "right", for drawing arrows. */
    val upPx: DoubleArray?,
    val rightPx: DoubleArray?,
)

object GuidanceMath {
    /** The target on the sky (GCRS) for tonight: the pole, or the refracted pole the camera sees. */
    fun target(timeMs: Long, zenithGcrs: Vec3?, north: Boolean, aimTruePole: Boolean): Vec3 {
        val cip = Astro.cip(timeMs).let { if (north) it else -it }
        // The solve maps catalog places onto the refracted image, so the plain
        // pole lands where the refracted pole is seen. Aiming at the true pole
        // means taking refraction back out.
        return if (aimTruePole && zenithGcrs != null) Astro.unrefract(cip, zenithGcrs) else cip
    }

    fun zenithGcrs(timeMs: Long, latDeg: Double, lonDeg: Double): Vec3 =
        Astro.gcrsToTerrestrial(timeMs).transposed() * Astro.zenithTerrestrial(latDeg * Astro.D2R, lonDeg * Astro.D2R)

    fun compute(wcs: Wcs, axisX: Double, axisY: Double, target: Vec3, zenithGcrs: Vec3?): Guidance? {
        val tp = wcs.skyToPixel(target) ?: return null
        val axisSky = wcs.pixelToSky(axisX, axisY)
        val total = axisSky.angleTo(target) / Astro.D2R * 60
        var alt: Double? = null; var az: Double? = null
        var upPx: DoubleArray? = null; var rightPx: DoubleArray? = null
        if (zenithGcrs != null) {
            val up = (zenithGcrs - target * (zenithGcrs dot target)).normalized()
            val right = target cross up
            val d = target - axisSky
            alt = (d dot up) / Astro.D2R * 60
            az = (d dot right) / Astro.D2R * 60
            upPx = unitPx(wcs, tp, target, up)
            rightPx = unitPx(wcs, tp, target, right)
        }
        return Guidance(total, alt, az, tp[0], tp[1], axisX, axisY, upPx, rightPx)
    }

    private fun unitPx(wcs: Wcs, tp: DoubleArray, at: Vec3, dir: Vec3): DoubleArray? {
        val moved = (at + dir * 1e-3).normalized()
        val p = wcs.skyToPixel(moved) ?: return null
        val dx = p[0] - tp[0]; val dy = p[1] - tp[1]
        val n = hypot(dx, dy)
        return if (n == 0.0) null else doubleArrayOf(dx / n, dy / n)
    }
}
