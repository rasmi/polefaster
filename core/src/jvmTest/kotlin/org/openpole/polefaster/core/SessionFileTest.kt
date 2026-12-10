package org.openpole.polefaster.core

import org.openpole.polefaster.core.align.AlignmentEngine
import org.openpole.polefaster.core.align.EngineConfig
import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.core.session.SessionFile
import org.openpole.polefaster.core.sim.SimConfig
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
