package org.openpole.polefaster.ui

import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.time.TimeSource

/** This number with [digits] decimals, rounded half up, as `String.format(Locale.US, "%.Nf")` gives on the JVM. */
fun Double.fixed(digits: Int): String {
    if (isNaN()) return "NaN"
    var p = 1L
    repeat(digits) { p *= 10 }
    val n = (abs(this) * p).roundToLong()
    val sign = if (this < 0 && n != 0L) "-" else ""
    if (digits == 0) return "$sign$n"
    return "$sign${n / p}.${(n % p).toString().padStart(digits, '0')}"
}

private val uptimeStart = TimeSource.Monotonic.markNow()

/** Milliseconds on a clock that only moves forward, for timing gestures. */
fun uptimeMs(): Long = uptimeStart.elapsedNow().inWholeMilliseconds

/** Degrees to radians, as java.lang.Math does it. */
fun toRadians(deg: Double): Double = deg * (kotlin.math.PI / 180.0)

/** Radians to degrees, as java.lang.Math does it. */
fun toDegrees(rad: Double): Double = rad * (180.0 / kotlin.math.PI)
