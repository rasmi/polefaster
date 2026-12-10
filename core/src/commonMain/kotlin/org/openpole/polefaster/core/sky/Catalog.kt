package org.openpole.polefaster.core.sky

import kotlin.math.cos
import kotlin.math.sin

/** A catalog star at the catalog epoch. Proper motions in mas/yr; pmRa includes cos(dec). */
class CatalogStar(
    val hip: Int,
    val pos: Vec3,
    val pmRa: Float,
    val pmDec: Float,
    val mag: Float,
)

/** A star placed for one night: apparent GCRS direction (proper motion and aberration applied). */
class SkyStar(val index: Int, val hip: Int, val dir: Vec3, val mag: Float, val name: String?)

/** The bundled Hipparcos subset around both celestial poles (see tools/build_catalog.py). */
class Catalog(val epoch: Double, val stars: List<CatalogStar>) {

    /**
     * Stars of one hemisphere's polar cap, moved to [unixMs]: proper motion to
     * the date, then annual aberration. Brightest first.
     */
    fun forDate(unixMs: Long, north: Boolean, maxMag: Float = 10f): List<SkyStar> {
        val dt = Astro.julianYear(unixMs) - epoch
        val v = Astro.earthVelocity(unixMs)
        val masToRad = Astro.AS2R / 1000.0
        val out = ArrayList<SkyStar>()
        for ((i, s) in stars.withIndex()) {
            if ((s.pos.z > 0) != north || s.mag > maxMag) continue
            val ra = s.pos.ra; val dec = s.pos.dec
            val eRa = Vec3(-sin(ra), cos(ra), 0.0)
            val eDec = Vec3(-sin(dec) * cos(ra), -sin(dec) * sin(ra), cos(dec))
            val moved = (s.pos + (eRa * (s.pmRa * masToRad * dt)) + (eDec * (s.pmDec * masToRad * dt))).normalized()
            out.add(SkyStar(i, s.hip, Astro.aberrate(moved, v), s.mag, StarNames.byHip[s.hip]))
        }
        return out
    }

    companion object {
        /** Parses the catalog file format written by tools/build_catalog.py (big-endian). */
        fun parse(bytes: ByteArray): Catalog {
            val r = BigEndianReader(bytes)
            require(bytes.size >= 4 && bytes.decodeToString(0, 4) == "PFSC") { "not a PoleFaster star catalog" }
            r.skip(4)
            require(r.int() == 1) { "unsupported catalog version" }
            val epoch = r.double()
            val n = r.int()
            val stars = ArrayList<CatalogStar>(n)
            repeat(n) {
                val hip = r.int()
                val pos = Vec3(r.float().toDouble(), r.float().toDouble(), r.float().toDouble()).normalized()
                stars.add(CatalogStar(hip, pos, r.float(), r.float(), r.short() / 100f))
            }
            return Catalog(epoch, stars)
        }

        /** Where the bundled catalog sits among the library's resources. */
        const val RESOURCE = "/polefaster/stars.bin"
    }
}

private class BigEndianReader(private val b: ByteArray) {
    private var pos = 0

    fun skip(n: Int) { pos += n }

    private fun u8(): Int {
        if (pos >= b.size) throw IndexOutOfBoundsException("star catalog is truncated")
        return b[pos++].toInt() and 0xFF
    }

    fun short(): Short = ((u8() shl 8) or u8()).toShort()
    fun int(): Int = (u8() shl 24) or (u8() shl 16) or (u8() shl 8) or u8()
    fun long(): Long = (int().toLong() shl 32) or (int().toLong() and 0xFFFFFFFFL)
    fun float(): Float = Float.fromBits(int())
    fun double(): Double = Double.fromBits(long())
}

/** IAU names (and a few traditional ones) for bright stars near the poles. */
object StarNames {
    val byHip: Map<Int, String> = mapOf(
        11767 to "Polaris",
        72607 to "Kochab",
        75097 to "Pherkad",
        85822 to "Yildun",
        82080 to "ε UMi",
        77055 to "ζ UMi",
        79822 to "η UMi",
        116727 to "Errai",
        106032 to "Alfirk",
        56211 to "Giausar",
        61281 to "κ Dra",
        104382 to "Polaris Australis",
        107089 to "ν Oct",
        112405 to "β Oct",
        2021 to "β Hyi",
        9236 to "α Hyi",
        17678 to "γ Hyi",
        82273 to "Atria",
        72370 to "α Aps",
        81065 to "γ Aps",
        40702 to "α Cha",
    )
}
