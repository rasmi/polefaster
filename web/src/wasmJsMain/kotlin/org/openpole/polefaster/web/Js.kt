@file:OptIn(ExperimentalWasmJsInterop::class)

package org.openpole.polefaster.web

import org.khronos.webgl.Int8Array
import kotlin.js.Promise

/*
 * The browser services that web/site/bridge.mjs puts on globalThis.polefaster
 * before the app starts, and a few small helpers.
 */

// ---- camera ----

@JsFun("() => globalThis.polefaster.camera.supported()")
internal external fun usbSupported(): Boolean

@JsFun("(only) => globalThis.polefaster.camera.request(only)")
internal external fun usbRequest(onlyOpenPole: Boolean): Promise<JsString>

@JsFun("() => globalThis.polefaster.camera.granted()")
internal external fun usbGranted(): Promise<JsString>

@JsFun("(kind) => globalThis.polefaster.camera.open(kind)")
internal external fun usbOpen(kind: String): Promise<JsAny>

/** A field of an object, as an Int. */
@JsFun("(o, k) => o[k]")
internal external fun intField(o: JsAny, key: String): Int

@JsFun("(r, v, i, bytes) => globalThis.polefaster.camera.controlOut(r, v, i, bytes)")
internal external fun usbControlOut(request: Int, value: Int, index: Int, bytes: Int8Array): Promise<JsBoolean>

@JsFun("(r, v, i, n) => globalThis.polefaster.camera.controlIn(r, v, i, n)")
internal external fun usbControlIn(request: Int, value: Int, index: Int, length: Int): Promise<JsAny?>

@JsFun("(q, size, data, lost) => globalThis.polefaster.camera.stream(q, size, data, lost)")
internal external fun usbStream(queued: Int, readSize: Int, data: (JsAny, Int) -> Unit, lost: (String) -> Unit): Promise<JsAny?>

@JsFun("() => globalThis.polefaster.camera.close()")
internal external fun usbClose(): Promise<JsAny?>

@JsFun("(f) => globalThis.polefaster.camera.watch(f)")
internal external fun usbWatch(change: (String, Boolean) -> Unit)

@JsFun("(f) => globalThis.polefaster.camera.log(f)")
internal external fun usbLog(log: (String) -> Unit)

// ---- other services ----

@JsFun("(on) => globalThis.polefaster.keepAwake(on)")
internal external fun keepAwake(on: Boolean)

@JsFun("(kind) => globalThis.polefaster.cue(kind)")
internal external fun cue(kind: String)

@JsFun("() => globalThis.polefaster.location.permission()")
internal external fun locationPermission(): String

@JsFun("(f) => globalThis.polefaster.location.onPermission(f)")
internal external fun onLocationPermission(f: () -> Unit)

@JsFun("(fix, error) => globalThis.polefaster.location.watch(fix, error)")
internal external fun watchLocation(fix: (Double, Double, Double) -> Unit, error: (String) -> Unit): Int

@JsFun("(id) => globalThis.polefaster.location.stop(id)")
internal external fun stopLocation(id: Int)

@JsFun("(done) => globalThis.polefaster.location.ask(done)")
internal external fun askLocation(done: (Boolean) -> Unit)

@JsFun("(bytes) => globalThis.polefaster.deflate(bytes)")
internal external fun deflate(bytes: Int8Array): Promise<Int8Array>

@JsFun("(name, parts) => globalThis.polefaster.download(name, parts)")
internal external fun download(name: String, parts: JsArray<Int8Array>): String

@JsFun("(f) => globalThis.polefaster.onShake(f)")
internal external fun onShake(f: () -> Unit)

@JsFun("(k) => { try { return localStorage.getItem(k); } catch (_) { return null; } }")
internal external fun storageGet(key: String): String?

@JsFun("(k, v) => { try { if (v === null) localStorage.removeItem(k); else localStorage.setItem(k, v); } catch (_) {} }")
internal external fun storageSet(key: String, value: String?)

@JsFun("(url) => { window.open(url, '_blank', 'noopener'); }")
internal external fun openPage(url: String)

@JsFun("() => Date.now()")
internal external fun dateNow(): Double

@JsFun("(f) => addEventListener('keydown', (e) => { if (!e.ctrlKey && !e.metaKey && !e.altKey && !(e.target instanceof HTMLInputElement) && !(e.target instanceof HTMLTextAreaElement)) f(e.key); })")
internal external fun onKey(f: (String) -> Unit)

/** Fetches [url] as bytes. */
@JsFun("(url) => fetch(url).then((r) => { if (!r.ok) throw new Error(url + ': HTTP ' + r.status); return r.arrayBuffer(); }).then((b) => new DataView(b))")
internal external fun fetchBytes(url: String): Promise<JsAny>

@JsFun("(url) => fetch(url).then((r) => { if (!r.ok) throw new Error(url + ': HTTP ' + r.status); return r.text(); })")
internal external fun fetchText(url: String): Promise<JsString>

// ---- copying bytes across ----

@JsFun("(v) => v.byteLength")
private external fun byteLength(view: JsAny): Int

@JsFun("(v, i) => v.getInt32(i, true)")
private external fun int32At(view: JsAny, i: Int): Int

@JsFun("(v, i) => v.getInt8(i)")
private external fun int8At(view: JsAny, i: Int): Byte

/**
 * Copies [length] bytes of a DataView into [into], four at a time: Kotlin/Wasm
 * can't see JavaScript's memory, and this is the fastest copy the web spike found
 * (about 5 ms for a whole frame).
 */
internal fun copyView(view: JsAny, length: Int, into: ByteArray) {
    var i = 0
    val whole = length and 3.inv()
    while (i < whole) {
        val v = int32At(view, i)
        into[i] = v.toByte(); into[i + 1] = (v shr 8).toByte(); into[i + 2] = (v shr 16).toByte(); into[i + 3] = (v shr 24).toByte()
        i += 4
    }
    while (i < length) { into[i] = int8At(view, i); i++ }
}

internal fun viewBytes(view: JsAny): ByteArray = ByteArray(byteLength(view)).also { copyView(view, it.size, it) }
