package org.openpole.polefaster.core.sky

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The sky model: time scales, precession-nutation, Earth rotation, annual
 * aberration and refraction. Accuracy is a fraction of an arcsecond for the
 * pole and about an arcsecond for star places, far below the 2′ target.
 * Checked against ERFA in the tests.
 */
object Astro {
    const val AS2R = PI / (180.0 * 3600.0)
    const val D2R = PI / 180.0
    const val J2000 = 2451545.0
    private const val TT_MINUS_UTC_S = 69.184 // 37 leap seconds + 32.184 s; UT1 is taken as UTC

    /** Julian date (UTC) from Unix milliseconds. */
    fun jdUtc(unixMs: Long): Double = 2440587.5 + unixMs / 86_400_000.0

    fun jdTt(unixMs: Long): Double = jdUtc(unixMs) + TT_MINUS_UTC_S / 86400.0

    /** Julian centuries of TT since J2000. */
    fun centuriesTt(unixMs: Long): Double = (jdTt(unixMs) - J2000) / 36525.0

    /** Julian year (TT), as used for proper motion. */
    fun julianYear(unixMs: Long): Double = 2000.0 + (jdTt(unixMs) - J2000) / 365.25

    private fun poly(t: Double, vararg c: Double): Double {
        var r = 0.0
        for (i in c.indices.reversed()) r = r * t + c[i]
        return r
    }

    /** IAU 2006 Fukushima-Williams angles (radians): gamma-bar, phi-bar, psi-bar, eps_A. */
    fun fwAngles(t: Double): DoubleArray = doubleArrayOf(
        poly(t, -0.052928, 10.556378, 0.4932044, -0.00031238, -0.000002788, 0.0000000260) * AS2R,
        poly(t, 84381.412819, -46.811016, 0.0511268, 0.00053289, -0.000000440, -0.0000000176) * AS2R,
        poly(t, -0.041775, 5038.481484, 1.5584175, -0.00018522, -0.000026452, -0.0000000148) * AS2R,
        poly(t, 84381.406, -46.836769, -0.0001831, 0.00200340, -0.000000576, -0.0000000434) * AS2R,
    )

    // Leading terms of the IAU 2000 nutation series: multipliers of l, l', F, D, Om,
    // then dpsi sin, dpsi t*sin, dpsi cos, deps cos, deps t*cos, deps sin (arcsec).
    private val NUT = arrayOf(
        doubleArrayOf(0.0, 0.0, 0.0, 0.0, 1.0, -17.2064161, -0.0174666, 0.0033386, 9.2052331, 0.0009086, 0.0015377),
        doubleArrayOf(0.0, 0.0, 2.0, -2.0, 2.0, -1.3170906, -0.0001675, -0.0013696, 0.5730336, -0.0003015, -0.0004587),
        doubleArrayOf(0.0, 0.0, 2.0, 0.0, 2.0, -0.2276413, -0.0000234, 0.0002796, 0.0978459, -0.0000485, 0.0001374),
        doubleArrayOf(0.0, 0.0, 0.0, 0.0, 2.0, 0.2074554, 0.0000207, -0.0000698, -0.0897492, 0.0000470, -0.0000291),
        doubleArrayOf(0.0, 1.0, 0.0, 0.0, 0.0, 0.1475877, -0.0003633, 0.0011817, 0.0073871, -0.0000184, -0.0001924),
        doubleArrayOf(0.0, 1.0, 2.0, -2.0, 2.0, -0.0516821, 0.0001226, -0.0000524, 0.0224386, -0.0000677, -0.0000174),
        doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0, 0.0711159, 0.0000073, -0.0000872, -0.0006750, 0.0, 0.0000358),
        doubleArrayOf(0.0, 0.0, 2.0, 0.0, 1.0, -0.0387298, -0.0000367, 0.0000380, 0.0200728, 0.0000018, 0.0000318),
        doubleArrayOf(1.0, 0.0, 2.0, 0.0, 2.0, -0.0301461, -0.0000036, 0.0000816, 0.0129025, -0.0000063, 0.0000367),
        doubleArrayOf(0.0, -1.0, 2.0, -2.0, 2.0, 0.0215829, -0.0000494, 0.0000111, -0.0095929, 0.0000299, 0.0000132),
        doubleArrayOf(0.0, 0.0, 2.0, -2.0, 1.0, 0.0128227, 0.0000137, 0.0000181, -0.0068982, -0.0000009, 0.0000039),
        doubleArrayOf(-1.0, 0.0, 2.0, 0.0, 2.0, 0.0123457, 0.0000011, 0.0000019, -0.0053311, 0.0000032, -0.0000004),
        doubleArrayOf(-1.0, 0.0, 0.0, 2.0, 0.0, 0.0156994, 0.0000010, -0.0000168, -0.0001235, 0.0, 0.0000082),
        doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0063110, 0.0000063, 0.0000027, -0.0033228, 0.0, -0.0000009),
        doubleArrayOf(-1.0, 0.0, 0.0, 0.0, 1.0, -0.0057976, -0.0000063, -0.0000189, 0.0031429, 0.0, -0.0000075),
    )

    /** Nutation in longitude and obliquity (radians), truncated IAU 2000B. */
    fun nutation(t: Double): DoubleArray {
        val turn = 1296000.0
        val l = ((485868.249036 + 1717915923.2178 * t) % turn) * AS2R
        val lp = ((1287104.79305 + 129596581.0481 * t) % turn) * AS2R
        val f = ((335779.526232 + 1739527262.8478 * t) % turn) * AS2R
        val d = ((1072260.70369 + 1602961601.2090 * t) % turn) * AS2R
        val om = ((450160.398036 - 6962890.5431 * t) % turn) * AS2R
        var dpsi = 0.0; var deps = 0.0
        for (c in NUT) {
            val arg = c[0] * l + c[1] * lp + c[2] * f + c[3] * d + c[4] * om
            val s = sin(arg); val co = cos(arg)
            dpsi += (c[5] + c[6] * t) * s + c[7] * co
            deps += (c[8] + c[9] * t) * co + c[10] * s
        }
        // IAU 2000B's fixed offset for the planetary terms.
        dpsi += -0.000135; deps += 0.000388
        return doubleArrayOf(dpsi * AS2R, deps * AS2R)
    }

    /** Bias-precession-nutation matrix: GCRS to true equator and equinox of date. */
    fun npb(unixMs: Long): Mat3 {
        val t = centuriesTt(unixMs)
        val (gamb, phib, psib, epsa) = fwAngles(t).let { listOf(it[0], it[1], it[2], it[3]) }
        val (dpsi, deps) = nutation(t).let { it[0] to it[1] }
        return Mat3.rx(-(epsa + deps)) * Mat3.rz(-(psib + dpsi)) * Mat3.rx(phib) * Mat3.rz(gamb)
    }

    /** The celestial intermediate pole (true pole of date) as a GCRS unit vector. */
    fun cip(unixMs: Long): Vec3 = npb(unixMs).row(2)

    /** Earth rotation angle (radians). */
    fun era(unixMs: Long): Double {
        val d = jdUtc(unixMs) - J2000
        val f = d % 1.0
        val theta = 2 * PI * (f + 0.7790572732640 + 0.00273781191135448 * d)
        return ((theta % (2 * PI)) + 2 * PI) % (2 * PI)
    }

    /** Greenwich apparent sidereal time (radians). */
    fun gast(unixMs: Long): Double {
        val t = centuriesTt(unixMs)
        val gmst = era(unixMs) + poly(t, 0.014506, 4612.156534, 1.3915817, -0.00000044, -0.000029956, -0.0000000368) * AS2R
        val eps = fwAngles(t)[3]
        val ee = nutation(t)[0] * cos(eps)
        return (((gmst + ee) % (2 * PI)) + 2 * PI) % (2 * PI)
    }

    /** GCRS to the Earth-fixed frame (x toward Greenwich, z toward the true pole; polar motion ignored). */
    fun gcrsToTerrestrial(unixMs: Long): Mat3 = Mat3.rz(gast(unixMs)) * npb(unixMs)

    /** The observer's zenith in the Earth-fixed frame. */
    fun zenithTerrestrial(latRad: Double, lonRad: Double) = Vec3.fromRaDec(lonRad, latRad)

    /** Earth's barycentric velocity in units of c, GCRS (low precision, ~1% of the 20″ effect). */
    fun earthVelocity(unixMs: Long): Vec3 {
        val n = jdTt(unixMs) - J2000
        val g = ((357.529 + 0.98560028 * n) % 360.0) * D2R // Sun's mean anomaly
        val q = (280.459 + 0.98564736 * n) % 360.0 // Sun's mean longitude
        val lambda = (q + 1.915 * sin(g) + 0.020 * sin(2 * g)) * D2R
        val e = 0.016709
        // Velocity of the Earth around the Sun, in ecliptic coordinates.
        val k = 20.49552 * AS2R
        val perihelion = (282.94 + 0.0000470935 * n) * D2R // longitude of the Sun's perigee
        val vx = k * (sin(lambda) + e * sin(perihelion))
        val vy = -k * (cos(lambda) + e * cos(perihelion))
        val eps = 23.4392911 * D2R
        return Vec3(vx, vy * cos(eps), vy * sin(eps))
    }

    /** Apply annual aberration to the direction [u] (GCRS). */
    fun aberrate(u: Vec3, v: Vec3): Vec3 {
        val p = u dot v
        val gamma = 1.0 / sqrt(1.0 - (v dot v))
        // Relativistic form (as in ERFA's eraAb without light deflection).
        val f = 1.0 + p / (1.0 + 1.0 / gamma)
        return ((u * (1.0 / gamma)) + v * f).normalized()
    }

    /**
     * Atmospheric refraction (radians) for an object at true altitude [altRad].
     * Saemundsson's formula, scaled for pressure (hPa) and temperature (°C).
     */
    fun refraction(altRad: Double, pressureHpa: Double = 1010.0, tempC: Double = 10.0): Double {
        val h = altRad / D2R
        if (h < -1.0) return 0.0
        val rArcmin = 1.02 / tan((h + 10.3 / (h + 5.11)) * D2R)
        return rArcmin.coerceAtLeast(0.0) / 60.0 * D2R * (pressureHpa / 1010.0) * (283.0 / (273.0 + tempC))
    }

    /** Raise the direction [v] toward [zenith] by the refraction at its altitude (both unit vectors, same frame). */
    fun refract(v: Vec3, zenith: Vec3, pressureHpa: Double = 1010.0, tempC: Double = 10.0): Vec3 {
        val alt = PI / 2 - v.angleTo(zenith)
        val r = refraction(alt, pressureHpa, tempC)
        val axis = v cross zenith
        if (axis.norm < 1e-12) return v
        return Vec3.rotate(v, axis.normalized(), r)
    }

    /** Remove refraction: the true direction whose refracted place is [v]. */
    fun unrefract(v: Vec3, zenith: Vec3, pressureHpa: Double = 1010.0, tempC: Double = 10.0): Vec3 {
        var guess = v
        repeat(4) {
            val err = refract(guess, zenith, pressureHpa, tempC)
            val axis = (err cross v)
            val a = err.angleTo(v)
            if (axis.norm > 1e-15) guess = Vec3.rotate(guess, axis.normalized(), a)
        }
        return guess
    }
}
