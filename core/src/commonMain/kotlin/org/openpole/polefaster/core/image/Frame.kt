package org.openpole.polefaster.core.image

/**
 * One 8-bit monochrome frame.
 *
 * [timeMs] is the Unix time of the middle of the exposure, which is what the
 * sky model needs. [exposureUs] and [gain] are the settings it was taken with.
 */
class Frame(
    val width: Int,
    val height: Int,
    val pixels: ByteArray,
    val timeMs: Long,
    val exposureUs: Int,
    val gain: Int,
    val seq: Long = 0,
) {
    init { require(pixels.size >= width * height) }

    fun at(x: Int, y: Int): Int = pixels[y * width + x].toInt() and 0xFF

    companion object {
        const val POLEMASTER_WIDTH = 1280
        const val POLEMASTER_HEIGHT = 960
    }
}
