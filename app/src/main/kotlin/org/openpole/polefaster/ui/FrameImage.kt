package org.openpole.polefaster.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.openpole.polefaster.core.image.Detection
import org.openpole.polefaster.core.image.Frame
import kotlin.math.max
import kotlin.math.pow

/** Turns 8-bit frames into display bitmaps: stars on a black sky, red on black at night. */
class FrameImage {
    private var buf = IntArray(0)

    fun render(f: Frame, det: Detection, red: Boolean): ImageBitmap {
        val n = f.width * f.height
        if (buf.size != n) buf = IntArray(n)
        val sd = max(1.0, det.noise)
        // Black point above the noise: the sky background and its grain go black, stars stay.
        val lo = det.background + 3 * sd
        val hi = det.background + max(40.0, 30 * sd)
        val lut = IntArray(256) { v ->
            val x = ((v - lo) / (hi - lo)).coerceIn(0.0, 1.0)
            val y = (x.pow(0.6) * 255).toInt()
            if (red) (0xFF shl 24) or (y shl 16) else (0xFF shl 24) or (y shl 16) or (y shl 8) or y
        }
        val px = f.pixels
        for (i in 0 until n) buf[i] = lut[px[i].toInt() and 0xFF]
        return Bitmap.createBitmap(buf, f.width, f.height, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}
