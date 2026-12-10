package org.openpole.polefaster.core

import org.openpole.polefaster.core.sky.Astro
import org.openpole.polefaster.core.sky.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

import kotlin.test.Test
import kotlin.test.assertTrue

/** The sky model against ERFA (values computed with pyerfa 2.x, see the comments). */
class AstroTest {
    // Unix ms to: CIP X, Y (xy06), GAST (gst06a), ERA (era00), Earth barycentric velocity / c (epv00),
    // and the aberrated direction of (RA 37.95°, Dec 89.264°) from eraAb.
    private val reference = mapOf(
        1796360400000L to doubleArrayOf(0.0026331637957692487, 2.6240470986280456e-05, 2.5836391748993868, 2.5775788459295654, -9.59171344380178e-05, 2.837279680937944e-05, 1.2301175526586512e-05, 0.010033074730174544, 0.007927782920386107, 0.9999182404924045),
        1907791200000L to doubleArrayOf(0.002990785656497642, -2.3994942541179207e-05, 4.088105895221971, 4.081221557529119, 9.721072093504105e-05, -9.182415354656884e-06, -3.98490926131009e-06, 0.010226350326658001, 0.007890343390431504, 0.9999165786405272),
        2366841600000L to doubleArrayOf(0.004386652511495656, 1.4806342524819895e-05, 1.763751145787694, 1.7536543246461491, -9.936278346238366e-05, -1.6747085586988967e-05, -7.2562503869609755e-06, 0.010029830155819939, 0.007882820702442775, 0.9999186285117498),
        1584675000000L to doubleArrayOf(0.001931701847030301, -4.351513325825299e-06, 4.025207734942342, 4.020761818917329, -2.1919706048651493e-06, -9.15496232876205e-05, -3.968213580416633e-05, 0.010127325794373409, 0.007808269416316217, 0.9999182307573838),
    )

    private fun arcsec(rad: Double) = rad / Astro.AS2R

    private fun angleDiff(a: Double, b: Double) = abs(atan2(sin(a - b), cos(a - b)))

    @Test
    fun celestialPoleMatchesErfa() {
        for ((ms, r) in reference) {
            val cip = Astro.cip(ms)
            assertTrue(arcsec(abs(cip.x - r[0])) < 0.05, "X off by ${arcsec(cip.x - r[0])}″ at $ms")
            assertTrue(arcsec(abs(cip.y - r[1])) < 0.05, "Y off by ${arcsec(cip.y - r[1])}″ at $ms")
        }
    }

    @Test
    fun earthRotationMatchesErfa() {
        for ((ms, r) in reference) {
            assertTrue(arcsec(angleDiff(Astro.era(ms), r[3])) < 0.001, "ERA at $ms")
            assertTrue(arcsec(angleDiff(Astro.gast(ms), r[2])) < 0.05, "GAST off by ${arcsec(angleDiff(Astro.gast(ms), r[2]))}″")
        }
    }

    @Test
    fun aberrationMatchesErfa() {
        val p = Vec3.fromRaDec(37.95 * Astro.D2R, 89.264 * Astro.D2R)
        for ((ms, r) in reference) {
            val v = Astro.earthVelocity(ms)
            val dv = (v - Vec3(r[4], r[5], r[6])).norm
            assertTrue(arcsec(dv) < 0.5, "Earth velocity off by ${arcsec(dv)}″ of aberration at $ms")
            val ab = Astro.aberrate(p, v)
            val err = arcsec(ab.angleTo(Vec3(r[7], r[8], r[9])))
            assertTrue(err < 0.5, "aberrated place off by $err″ at $ms")
        }
    }

    @Test
    fun refractionMatchesErfa() {
        // eraRefco(1010 hPa, 10 °C, 0 %, 0.55 µm): R = A tan z + B tan³ z at 20°, 45° and 60° altitude.
        val erfa = mapOf(20.0 to 158.1987591412514, 45.0 to 58.00545934729256, 60.0 to 33.5144954156862)
        for ((alt, ref) in erfa) {
            // ERFA gives the refraction at the observed altitude; Saemundsson takes the true altitude.
            val trueAlt = alt - ref / 3600.0
            val r = arcsec(Astro.refraction(trueAlt * Astro.D2R))
            // ERFA's two-term model drifts from Saemundsson low down; Saemundsson also runs about 5 % high against ERFA. A few arcseconds is far below the 2′ target.
            assertTrue(abs(r - ref) < (if (alt < 30) 8.0 else 4.0), "refraction at $alt° is $r″, ERFA $ref″")
        }
    }

    @Test
    fun refractRoundTrips() {
        val zenith = Vec3.fromRaDec(0.0, 50 * Astro.D2R)
        val v = Vec3.fromRaDec(3.0, 80 * Astro.D2R)
        val r = Astro.refract(v, zenith)
        assertTrue(arcsec(r.angleTo(v)) in 20.0..80.0)
        assertTrue(arcsec(Astro.unrefract(r, zenith).angleTo(v)) < 0.01)
        // Refraction always lifts toward the zenith.
        assertTrue(r.angleTo(zenith) < v.angleTo(zenith))
    }
}
