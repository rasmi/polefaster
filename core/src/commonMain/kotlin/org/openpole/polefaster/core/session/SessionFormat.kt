package org.openpole.polefaster.core.session

import org.openpole.polefaster.core.image.Frame

/**
 * The byte layout of a session file, for every platform's writer (SessionFile
 * on the JVM; the web app builds the file in the browser). Format:
 * "PFSESS1\n", then records of byte type (1 frame, 2 log), int64 Unix ms,
 * int32 payload length, payload; all numbers big-endian. Frame payload: int16
 * width, int16 height, int32 exposure µs, int32 gain, int64 sequence, then the
 * pixels, zlib-deflated. Log payload: UTF-8 text.
 */
object SessionFormat {
    val MAGIC: ByteArray = "PFSESS1\n".encodeToByteArray()
    const val FRAME = 1
    const val LOG = 2
    /** The frame payload's fields before the pixels. */
    const val FRAME_FIELDS = 20

    /** A whole log record. */
    fun logRecord(timeMs: Long, text: String): ByteArray {
        val b = text.encodeToByteArray()
        return Out(13 + b.size).apply { byte(LOG); long(timeMs); int(b.size); bytes(b) }.buf
    }

    /** A frame record up to its pixels, which follow as [deflatedSize] bytes. */
    fun frameHeader(f: Frame, deflatedSize: Int): ByteArray =
        Out(13 + FRAME_FIELDS).apply {
            byte(FRAME); long(f.timeMs); int(FRAME_FIELDS + deflatedSize)
            short(f.width); short(f.height); int(f.exposureUs); int(f.gain); long(f.seq)
        }.buf

    private class Out(size: Int) {
        val buf = ByteArray(size)
        private var i = 0
        fun byte(v: Int) { buf[i++] = v.toByte() }
        fun short(v: Int) { byte(v shr 8); byte(v) }
        fun int(v: Int) { short(v shr 16); short(v) }
        fun long(v: Long) { int((v shr 32).toInt()); int(v.toInt()) }
        fun bytes(b: ByteArray) { b.copyInto(buf, i); i += b.size }
    }
}
