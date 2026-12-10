package org.openpole.polefaster.core

import org.openpole.polefaster.core.align.AlignmentEngine
import org.openpole.polefaster.core.align.EngineConfig
import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.core.session.SessionFile
import org.openpole.polefaster.core.session.SessionFormat
import org.openpole.polefaster.core.sim.SimConfig
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import java.util.zip.Deflater

/** Session files (JVM only for now: they use java.util.zip). */
class SessionFileTest {
    @Test
    fun recordedSessionReplaysTheSame() {
        val sessions = SessionTest()
        val c = SimConfig(seed = 5)
        val cfg = EngineConfig(latDeg = c.latDeg, lonDeg = c.lonDeg)
        val bytes = ByteArrayOutputStream()
        val live = SessionFile.Writer(bytes).use { w ->
            w.log(sessions.start, "simulated session")
            sessions.run(c, cfg, onFrame = { w.frame(it) })
        }
        val frames = SessionFile.read(ByteArrayInputStream(bytes.toByteArray()))
            .filterIsInstance<SessionFile.Entry.FrameEntry>().map { it.frame }.toList()
        assertEquals(live.frames, frames.size)
        val engine = AlignmentEngine(sessions.cat, cfg)
        val replay = frames.map { f: Frame -> engine.process(f) }
        assertEquals(live.snapshots.map { it.phase }, replay.map { it.phase })
        assertEquals(live.snapshots.last().result, replay.last().result)
        println("session file: ${bytes.size() / 1024} KB for ${frames.size} frames")
    }

    /** The web app writes sessions from [SessionFormat]'s records; the JVM reader must take them. */
    @Test
    fun recordsFromTheSharedLayoutReadBack() {
        val px = ByteArray(64 * 48) { (it * 7).toByte() }
        val f = Frame(64, 48, px, 1_700_000_000_123L, 250_000, 40, 9)
        val d = Deflater().apply { setInput(px); finish() }
        val body = ByteArray(px.size * 2).let { it.copyOf(d.deflate(it)) }
        val bytes = SessionFormat.MAGIC + SessionFormat.logRecord(5L, "héllo") + SessionFormat.frameHeader(f, body.size) + body
        val entries = SessionFile.read(ByteArrayInputStream(bytes)).toList()
        assertEquals(2, entries.size)
        val log = entries[0] as SessionFile.Entry.LogEntry
        assertEquals(5L, log.timeMs); assertEquals("héllo", log.text)
        val back = (entries[1] as SessionFile.Entry.FrameEntry).frame
        assertEquals("64 48 250000 40 9 ${f.timeMs}", "${back.width} ${back.height} ${back.exposureUs} ${back.gain} ${back.seq} ${back.timeMs}")
        assertContentEquals(px, back.pixels)
        assertTrue(bytes.size < px.size)
    }
}
