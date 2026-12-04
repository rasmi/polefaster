package org.openpole.polefaster.core.session

import org.openpole.polefaster.core.image.Frame
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * A recorded session: frames and log lines in one file, in time order.
 * Saved sessions go into bug reports and are replayed in tests.
 *
 * Format: "PFSESS1\n", then records of
 *   byte type (1 frame, 2 log), int64 Unix ms, int32 payload length, payload.
 * Frame payload: int16 width, int16 height, int32 exposure µs, int32 gain,
 *   int64 sequence, then the pixels, deflated. Log payload: UTF-8 text.
 */
object SessionFile {
    private val MAGIC = "PFSESS1\n".toByteArray(Charsets.US_ASCII)
    private const val FRAME = 1
    private const val LOG = 2

    sealed class Entry(val timeMs: Long) {
        class FrameEntry(val frame: Frame) : Entry(frame.timeMs)
        class LogEntry(timeMs: Long, val text: String) : Entry(timeMs)
    }

    class Writer(out: OutputStream) : AutoCloseable {
        private val d = DataOutputStream(out.buffered(1 shl 16))
        private val deflater = Deflater(Deflater.BEST_SPEED)

        init { d.write(MAGIC) }

        @Synchronized
        fun frame(f: Frame) {
            deflater.reset()
            deflater.setInput(f.pixels, 0, f.width * f.height)
            deflater.finish()
            val buf = java.io.ByteArrayOutputStream(f.width * f.height / 2)
            val chunk = ByteArray(1 shl 16)
            while (!deflater.finished()) { val n = deflater.deflate(chunk); buf.write(chunk, 0, n) }
            val body = buf.toByteArray()
            d.writeByte(FRAME); d.writeLong(f.timeMs); d.writeInt(20 + body.size)
            d.writeShort(f.width); d.writeShort(f.height); d.writeInt(f.exposureUs); d.writeInt(f.gain); d.writeLong(f.seq)
            d.write(body)
        }

        @Synchronized
        fun log(timeMs: Long, text: String) {
            val b = text.toByteArray(Charsets.UTF_8)
            d.writeByte(LOG); d.writeLong(timeMs); d.writeInt(b.size); d.write(b)
        }

        override fun close() { d.close(); deflater.end() }
    }

    /** Reads every entry of a session, in order. */
    fun read(input: InputStream): Sequence<Entry> = sequence {
        DataInputStream(input.buffered(1 shl 16)).use { d ->
            val magic = ByteArray(MAGIC.size).also { d.readFully(it) }
            require(magic.contentEquals(MAGIC)) { "not a PoleFaster session file" }
            val inflater = Inflater()
            try {
                while (true) {
                    val type = try { d.readUnsignedByte() } catch (_: EOFException) { break }
                    val time = d.readLong(); val len = d.readInt()
                    when (type) {
                        FRAME -> {
                            val w = d.readUnsignedShort(); val h = d.readUnsignedShort()
                            val exp = d.readInt(); val gain = d.readInt(); val seq = d.readLong()
                            val body = ByteArray(len - 20).also { d.readFully(it) }
                            inflater.reset(); inflater.setInput(body)
                            val px = ByteArray(w * h)
                            var off = 0
                            while (off < px.size && !inflater.finished()) off += inflater.inflate(px, off, px.size - off)
                            yield(Entry.FrameEntry(Frame(w, h, px, time, exp, gain, seq)))
                        }
                        LOG -> yield(Entry.LogEntry(time, String(ByteArray(len).also { d.readFully(it) }, Charsets.UTF_8)))
                        else -> d.readFully(ByteArray(len))
                    }
                }
            } finally { inflater.end() }
        }
    }
}
