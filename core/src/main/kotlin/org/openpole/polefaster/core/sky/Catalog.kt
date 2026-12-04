package org.openpole.polefaster.core.sky

import java.io.DataInputStream
import java.io.InputStream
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
        fun load(input: InputStream): Catalog {
            DataInputStream(input.buffered()).use { d ->
                val magic = ByteArray(4).also { d.readFully(it) }
                require(String(magic, Charsets.US_ASCII) == "PFSC") { "not a PoleFaster star catalog" }
                require(d.readInt() == 1) { "unsupported catalog version" }
                val epoch = d.readDouble()
                val n = d.readInt()
                val stars = ArrayList<CatalogStar>(n)
                repeat(n) {
                    val hip = d.readInt()
                    val pos = Vec3(d.readFloat().toDouble(), d.readFloat().toDouble(), d.readFloat().toDouble()).normalized()
                    stars.add(CatalogStar(hip, pos, d.readFloat(), d.readFloat(), d.readShort() / 100f))
                }
                return Catalog(epoch, stars)
            }
        }

        /** The catalog bundled in this library's resources. */
        fun bundled(): Catalog = load(
            Catalog::class.java.getResourceAsStream("/polefaster/stars.bin")
                ?: error("star catalog missing from resources"),
        )
    }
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
