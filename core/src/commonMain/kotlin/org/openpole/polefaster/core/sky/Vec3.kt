package org.openpole.polefaster.core.sky

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A 3-vector. Directions on the sky are unit vectors. */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Double) = Vec3(x * s, y * s, z * s)
    operator fun unaryMinus() = Vec3(-x, -y, -z)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    val norm: Double get() = sqrt(x * x + y * y + z * z)
    fun normalized(): Vec3 = this * (1.0 / norm)

    /** Angle to [o] in radians, accurate for small and large angles. */
    fun angleTo(o: Vec3): Double = atan2((this cross o).norm, this dot o)

    /** Right ascension in radians, 0 to 2π. */
    val ra: Double get() = atan2(y, x).let { if (it < 0) it + 2 * PI else it }

    /** Declination in radians. */
    val dec: Double get() = atan2(z, sqrt(x * x + y * y))

    companion object {
        val X = Vec3(1.0, 0.0, 0.0)
        val Y = Vec3(0.0, 1.0, 0.0)
        val Z = Vec3(0.0, 0.0, 1.0)

        fun fromRaDec(ra: Double, dec: Double) = Vec3(cos(dec) * cos(ra), cos(dec) * sin(ra), sin(dec))

        /** Rotation of [v] by [angle] about the unit [axis] (right-handed, Rodrigues). */
        fun rotate(v: Vec3, axis: Vec3, angle: Double): Vec3 {
            val c = cos(angle); val s = sin(angle)
            return v * c + (axis cross v) * s + axis * ((axis dot v) * (1 - c))
        }

        @Suppress("unused")
        fun safeAcos(x: Double) = acos(x.coerceIn(-1.0, 1.0))
    }
}

/** A 3×3 matrix, row-major. Matrices that rotate frames follow ERFA's conventions. */
class Mat3(val m: DoubleArray) {
    init { require(m.size == 9) }

    operator fun get(r: Int, c: Int) = m[r * 3 + c]

    operator fun times(v: Vec3) = Vec3(
        m[0] * v.x + m[1] * v.y + m[2] * v.z,
        m[3] * v.x + m[4] * v.y + m[5] * v.z,
        m[6] * v.x + m[7] * v.y + m[8] * v.z,
    )

    operator fun times(o: Mat3): Mat3 {
        val r = DoubleArray(9)
        for (i in 0 until 3) for (j in 0 until 3) {
            var s = 0.0
            for (k in 0 until 3) s += this[i, k] * o[k, j]
            r[i * 3 + j] = s
        }
        return Mat3(r)
    }

    fun transposed() = Mat3(doubleArrayOf(m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8]))

    fun row(i: Int) = Vec3(m[i * 3], m[i * 3 + 1], m[i * 3 + 2])

    companion object {
        val IDENTITY = Mat3(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0))

        /** ERFA's Rx: rotates the frame about x by [a]. */
        fun rx(a: Double): Mat3 {
            val c = cos(a); val s = sin(a)
            return Mat3(doubleArrayOf(1.0, 0.0, 0.0, 0.0, c, s, 0.0, -s, c))
        }

        /** ERFA's Rz: rotates the frame about z by [a]. */
        fun rz(a: Double): Mat3 {
            val c = cos(a); val s = sin(a)
            return Mat3(doubleArrayOf(c, s, 0.0, -s, c, 0.0, 0.0, 0.0, 1.0))
        }

        /** The matrix whose columns are [a], [b] and [c]. */
        fun fromColumns(a: Vec3, b: Vec3, c: Vec3) = Mat3(doubleArrayOf(a.x, b.x, c.x, a.y, b.y, c.y, a.z, b.z, c.z))
    }
}
