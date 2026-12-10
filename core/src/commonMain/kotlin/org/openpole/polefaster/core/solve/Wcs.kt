package org.openpole.polefaster.core.solve

import org.openpole.polefaster.core.sky.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/** Gnomonic (tangent-plane) projection about [t], with a fixed basis [e1], [e2]. */
class Tangent(val t: Vec3) {
    val e1: Vec3
    val e2: Vec3

    init {
        val ref = if (abs(t.x) < 0.6) Vec3.X else Vec3.Y
        e1 = (ref - t * (ref dot t)).normalized()
        e2 = t cross e1
    }

    /** Standard coordinates (radians on the plane), or null if [s] is 90° or more away. */
    fun project(s: Vec3): DoubleArray? {
        val d = s dot t
        if (d <= 1e-6) return null
        return doubleArrayOf((s dot e1) / d, (s dot e2) / d)
    }

    fun deproject(xi: Double, eta: Double): Vec3 = (t + e1 * xi + e2 * eta).normalized()
}

/**
 * Pixel ↔ sky mapping for one frame: radial distortion about the image
 * center, an affine map onto the tangent plane, then the gnomonic projection.
 * Sky directions are GCRS unit vectors in the frame's apparent places.
 */
class Wcs(
    val tangent: Tangent,
    /** ξ = a[0]·u + a[1]·v + a[2], η = a[3]·u + a[4]·v + a[5] with (u, v) the undistorted offsets from the center. */
    val affine: DoubleArray,
    val cx: Double,
    val cy: Double,
    /** Radial distortion: offsets scale by (1 + k1·r²), r in units of [R0] pixels. */
    val k1: Double = 0.0,
) {
    private val det = affine[0] * affine[4] - affine[1] * affine[3]

    /** Radians per pixel. */
    val scale: Double get() = sqrt(abs(det))

    /** +1 for a normal sky image, −1 for a mirrored one. */
    val parity: Int get() = if (det >= 0) 1 else -1

    fun pixelToSky(x: Double, y: Double): Vec3 {
        val u0 = x - cx; val v0 = y - cy
        val f = 1 + k1 * (u0 * u0 + v0 * v0) / (R0 * R0)
        val u = u0 * f; val v = v0 * f
        return tangent.deproject(affine[0] * u + affine[1] * v + affine[2], affine[3] * u + affine[4] * v + affine[5])
    }

    fun skyToPixel(s: Vec3): DoubleArray? {
        val p = tangent.project(s) ?: return null
        val xi = p[0] - affine[2]; val eta = p[1] - affine[5]
        val u = (affine[4] * xi - affine[1] * eta) / det
        val v = (-affine[3] * xi + affine[0] * eta) / det
        // Undo the radial distortion: solve r0·(1 + k1·r0²) = r.
        var f = 1.0
        if (k1 != 0.0) {
            val r2 = (u * u + v * v) / (R0 * R0)
            repeat(6) { f = 1.0 / (1 + k1 * r2 * f * f) }
        }
        return doubleArrayOf(cx + u * f, cy + v * f)
    }

    /** The image angle (radians) of the direction from pixel [x], [y] toward the sky direction [toward]. */
    fun pixelDirectionToward(x: Double, y: Double, toward: Vec3, stepRad: Double = 1e-3): DoubleArray? {
        val s = pixelToSky(x, y)
        val axis = (s cross toward)
        if (axis.norm < 1e-12) return null
        val moved = Vec3.rotate(s, axis.normalized(), stepRad)
        val p = skyToPixel(moved) ?: return null
        return doubleArrayOf(p[0] - x, p[1] - y)
    }

    /** Rotation of the image on the sky (radians): angle of the +x pixel axis in the tangent basis. */
    val rotation: Double get() = atan2(affine[3], affine[0])

    companion object {
        const val R0 = 1000.0
    }
}
