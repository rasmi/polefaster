@file:OptIn(ExperimentalJsExport::class)

package org.openpole.polefaster.bench

import kotlin.time.DurationUnit
import kotlin.time.TimeSource
import org.khronos.webgl.Int8Array
import org.khronos.webgl.toByteArray

// The page runs this module in a Web Worker (see worker.mjs), as the web app
// will: solving never blocks the page's own thread.

@JsFun("(a) => a.length")
private external fun lengthOf(a: JsAny): Int

@JsFun("(a, i) => a[i]")
private external fun byteAt(a: JsAny, i: Int): Byte

@JsFun("(a, i) => a.getInt32(i, true)")
private external fun int32At(view: JsAny, i: Int): Int

@JsFun("(a) => new DataView(a.buffer, a.byteOffset, a.byteLength)")
private external fun dataViewOf(a: JsAny): JsAny

@JsFun("(m) => { if (globalThis.benchLog) globalThis.benchLog(m); }")
private external fun benchLog(m: String)

@JsFun("() => (globalThis.navigator && navigator.userAgent) || 'unknown'")
private external fun userAgent(): String

/** Copies a JS Uint8Array into a Kotlin ByteArray one element at a time across the JS boundary. */
fun copyPerByte(a: JsAny): ByteArray {
    val n = lengthOf(a)
    return ByteArray(n) { byteAt(a, it) }
}

/** Copies a JS Uint8Array into a Kotlin ByteArray four bytes at a time, through a DataView (what WebUSB returns). */
fun copyInt32(a: JsAny): ByteArray {
    val n = lengthOf(a)
    val view = dataViewOf(a)
    val out = ByteArray(n)
    var i = 0
    while (i + 4 <= n) {
        val v = int32At(view, i)
        out[i] = v.toByte(); out[i + 1] = (v shr 8).toByte(); out[i + 2] = (v shr 16).toByte(); out[i + 3] = (v shr 24).toByte()
        i += 4
    }
    while (i < n) { out[i] = byteAt(a, i); i++ }
    return out
}

/** Copies with kotlinx-browser's Int8Array.toByteArray(). */
@JsFun("(a) => new Int8Array(a.buffer, a.byteOffset, a.byteLength)")
private external fun int8View(a: JsAny): Int8Array

fun copyLibrary(a: JsAny): ByteArray = int8View(a).toByteArray()

/** Runs the benchmark on [catalog] (the bytes of stars.bin, as a Uint8Array) and returns the report. */
@JsExport
fun runBench(catalog: JsAny, frames: Int, rounds: Int): String {
    val bytes = copyLibrary(catalog)
    benchLog("warming up")
    val cold = Bench().run(bytes, frames = 6, rounds = 1)
    benchLog("first pass: find stars ${Bench.fixed(cold.timings.getValue("Find stars").median(), 1)} ms, " +
        "engine ${Bench.fixed(cold.timings.getValue("Engine: one frame").median(), 1)} ms per frame (median)")
    return Bench { benchLog(it) }.run(bytes, frames, rounds).report("WebAssembly in ${userAgent()}")
}

/** Times the ways of bringing a camera frame (a Uint8Array) into Kotlin; returns a report line. */
@JsExport
fun timeFrameCopy(frame: JsAny, repeats: Int): String {
    val ways = listOf<Pair<String, (JsAny) -> ByteArray>>(
        "element by element" to ::copyPerByte,
        "four bytes per call through a DataView" to ::copyInt32,
        "kotlinx-browser Int8Array.toByteArray()" to ::copyLibrary,
    )
    val reference = copyPerByte(frame)
    return buildString {
        append("Copy a ${lengthOf(frame)}-byte frame into Kotlin (median of $repeats):")
        for ((name, copy) in ways) {
            val t = Timing(name)
            repeat(repeats) { val out = t.time { copy(frame) }; check(out.contentEquals(reference)) { "$name copied wrongly" } }
            append("\n  $name: ${Bench.fixed(t.median(), 2)} ms")
        }
    }
}

/** How long TimeSource takes to read, to show the timer's resolution in this browser. */
@JsExport
fun timerResolution(): String {
    val t0 = TimeSource.Monotonic.markNow()
    var n = 0
    var d = 0.0
    while (d == 0.0) { d = t0.elapsedNow().toDouble(DurationUnit.MILLISECONDS); n++ }
    return "${Bench.fixed(d, 4)} ms after $n reads"
}

fun main() {}
