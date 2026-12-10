package org.openpole.polefaster.core.sim

import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.core.sky.Astro
import org.openpole.polefaster.core.sky.Catalog
import org.openpole.polefaster.core.sky.SkyStar
import org.openpole.polefaster.core.sky.Vec3
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

/** Everything the simulated camera, lens, mount and sky need. Angles in degrees unless named otherwise. */
data class SimConfig(
    val latDeg: Double = 52.0,
    val lonDeg: Double = 5.0,
    val width: Int = Frame.POLEMASTER_WIDTH,
    val height: Int = Frame.POLEMASTER_HEIGHT,
    /** Plate scale, arcsec per pixel (about 11° × 8° for the PoleMaster). */
    val scaleArcsec: Double = 30.0,
    /** Radial distortion, in the same form as the solver's model. */
    val k1: Double = 0.004,
    /** Image is mirrored left-right. */
    val mirrored: Boolean = false,
    /** Mount polar axis error from the true pole, arcminutes (+ = axis too high / too far right facing the pole). */
    val altErrorArcmin: Double = 50.0,
    val azErrorArcmin: Double = -70.0,
    /** How far the camera's view is off the RA axis, degrees, and in which direction. */
    val cameraOffsetDeg: Double = 0.7,
    val cameraOffsetAngleDeg: Double = 35.0,
    val cameraRollDeg: Double = 20.0,
    val raAngleDeg: Double = 0.0,
    /** Star PSF sigma, pixels; larger looks like dew or poor focus. */
    val psfSigma: Double = 1.3,
    val background: Double = 22.0,
    val readNoise: Double = 2.5,
    /** Brightness of a magnitude-6 star in a 1 s exposure, summed over the PSF (8-bit counts). */
    val mag6Flux: Double = 3500.0,
    /** Sky transparency: 1 clear, 0 overcast. */
    val transparency: Double = 1.0,
    val lensCap: Boolean = false,
    val hotPixels: Int = 40,
    val refraction: Boolean = true,
    val seed: Int = 1,
)

/**
 * A synthetic PoleMaster on a mount: renders frames of the real sky (the
 * bundled catalog) as the camera would see it, and knows the ground truth
 * that the app is trying to measure. Used by the tests and by the app's
 * "simulated sky" mode.
 */
class SkySimulator(private val catalog: Catalog, initial: SimConfig) {
    var config: SimConfig = initial
        private set

    private val north = initial.latDeg >= 0
    private val lat = initial.latDeg * Astro.D2R
    private val lon = initial.lonDeg * Astro.D2R
    private val zenith = Astro.zenithTerrestrial(lat, lon)
    private val pole = if (north) Vec3.Z else -Vec3.Z
    private val up = (zenith - pole * (zenith dot pole)).normalized()
    private val right = pole cross up
    private var raAngle = initial.raAngleDeg * Astro.D2R
    private var altErr = initial.altErrorArcmin / 60 * Astro.D2R
    private var azErr = initial.azErrorArcmin / 60 * Astro.D2R
    private val rnd = Random(initial.seed)
    private val noise = FloatArray(1 shl 16) { gauss(rnd).toFloat() }
    private val hot = IntArray(initial.hotPixels) { rnd.nextInt(initial.width * initial.height) }
    private var skyCacheTime = Long.MIN_VALUE
    private var skyCache: List<SkyStar> = emptyList()
    private var frameSeq = 0L

    fun update(block: (SimConfig) -> SimConfig) {
        config = block(config)
    }

    /** Rotate the mount in RA by [deg]. */
    fun rotateRa(deg: Double) { raAngle += deg * Astro.D2R }

    val raAngleDeg: Double get() = raAngle / Astro.D2R

    /** Turn the bolts: + raises the polar axis / moves it right as seen facing the pole. Arcminutes. */
    fun adjust(altArcmin: Double, azArcmin: Double) {
        altErr += altArcmin / 60 * Astro.D2R
        azErr += azArcmin / 60 * Astro.D2R
    }

    /** Rotation of mount-attached vectors for the current bolt positions. */
    private fun mount(v: Vec3): Vec3 {
        // Altitude pivots about the horizontal axis (right), then azimuth turns about the zenith.
        val afterAlt = Vec3.rotate(v, right, altErr)
        val zp = (zenith cross pole).norm
        return Vec3.rotate(afterAlt, zenith, -azErr / zp)
    }

    /** The polar axis direction (Earth-fixed frame). */
    fun axis(): Vec3 = mount(pole)

    /** Camera basis (x right, y down, z boresight) in the Earth-fixed frame. */
    private fun cameraBasis(): Array<Vec3> {
        val c = config
        // Camera at RA angle 0, before any mount error: boresight near the pole.
        val perp0 = (Vec3.X - pole * (Vec3.X dot pole)).normalized()
        val offDir = Vec3.rotate(perp0, pole, c.cameraOffsetAngleDeg * Astro.D2R)
        val bore = Vec3.rotate(pole, (pole cross offDir).normalized(), c.cameraOffsetDeg * Astro.D2R)
        val x0 = (offDir - bore * (offDir dot bore)).normalized()
        val x = Vec3.rotate(x0, bore, c.cameraRollDeg * Astro.D2R)
        val y = bore cross x
        return arrayOf(x, y, bore).map { mount(Vec3.rotate(it, pole, raAngle)) }.toTypedArray()
    }

    /** Where a direction (Earth-fixed, as observed) lands on the sensor, or null. */
    fun project(dir: Vec3, basis: Array<Vec3> = cameraBasis()): DoubleArray? {
        val c = config
        val cz = dir dot basis[2]
        if (cz <= 0.05) return null
        val f = 1.0 / (c.scaleArcsec * Astro.AS2R)
        var u = (dir dot basis[0]) / cz * f
        val v = (dir dot basis[1]) / cz * f
        if (c.mirrored) u = -u
        // The solver models undistorted = pixel·(1 + k1·r²); invert that here.
        var s = 1.0
        val r2 = (u * u + v * v) / (1000.0 * 1000.0)
        repeat(8) { s = 1.0 / (1 + c.k1 * r2 * s * s) }
        return doubleArrayOf((c.width - 1) / 2.0 + u * s, (c.height - 1) / 2.0 + v * s)
    }

    /** Ground truth: the pixel the RA axis passes through. */
    fun axisPixel(): DoubleArray = project(axis())!!

    /** Ground truth: angle between the polar axis and the target, arcminutes. */
    fun trueErrorArcmin(timeMs: Long, aimTruePole: Boolean): Double {
        val target = if (aimTruePole) pole else Astro.refract(pole, zenith)
        return axis().angleTo(target) / Astro.D2R * 60
    }

    /** Ground truth error split into altitude (+ = axis must go up) and azimuth (+ = axis must go right). */
    fun trueCorrectionArcmin(aimTruePole: Boolean): DoubleArray {
        val target = if (aimTruePole) pole else Astro.refract(pole, zenith)
        val d = target - axis()
        return doubleArrayOf((d dot up) / Astro.D2R * 60, (d dot right) / Astro.D2R * 60)
    }

    private fun skyAt(timeMs: Long): List<SkyStar> {
        // Star places change slowly; refresh hourly.
        if (kotlin.math.abs(timeMs - skyCacheTime) > 3_600_000) {
            skyCache = catalog.forDate(timeMs, north)
            skyCacheTime = timeMs
        }
        return skyCache
    }

    /** Render one frame taken over [exposureUs] centered on [timeMs]. */
    fun render(timeMs: Long, exposureUs: Int, gain: Int = 50): Frame {
        val c = config
        val w = c.width; val h = c.height
        val img = FloatArray(w * h)
        val expS = exposureUs / 1e6
        val gainF = gain / 50.0
        val bgLevel = if (c.lensCap) 1.5 else c.background * (0.4 + 0.6 * expS.coerceAtMost(4.0)) * gainF
        img.fill(bgLevel.toFloat())
        if (!c.lensCap) {
            val toT = Astro.gcrsToTerrestrial(timeMs)
            val basis = cameraBasis()
            val sigma = c.psfSigma
            val rad = max(3, (sigma * 4).toInt())
            for (s in skyAt(timeMs)) {
                var d = toT * s.dir
                if (c.refraction) d = Astro.refract(d, zenith)
                val p = project(d, basis) ?: continue
                if (p[0] < -rad || p[1] < -rad || p[0] > w + rad || p[1] > h + rad) continue
                val flux = c.mag6Flux * 10.0.pow(-0.4 * (s.mag - 6.0)) * expS * gainF * c.transparency
                if (flux < 1.0) continue
                val norm = flux / (2 * PI * sigma * sigma)
                val ix = p[0].toInt(); val iy = p[1].toInt()
                for (y in max(0, iy - rad)..min(h - 1, iy + rad)) for (x in max(0, ix - rad)..min(w - 1, ix + rad)) {
                    val dx = x - p[0]; val dy = y - p[1]
                    img[y * w + x] += (norm * exp(-(dx * dx + dy * dy) / (2 * sigma * sigma))).toFloat()
                }
            }
        }
        val out = ByteArray(w * h)
        var k = rnd.nextInt(noise.size)
        val step = 1 + 2 * rnd.nextInt(1000)
        for (i in 0 until w * h) {
            val v = img[i]
            val sd = sqrt(c.readNoise * c.readNoise + max(0f, v) * 0.15)
            k = (k + step) and (noise.size - 1)
            val n = v + noise[k] * sd
            out[i] = n.toInt().coerceIn(0, 255).toByte()
        }
        if (!c.lensCap) for (p in hot) out[p] = (200 + (p % 55)).toByte()
        return Frame(w, h, out, timeMs, exposureUs, gain, frameSeq++)
    }

    companion object {
        private fun gauss(r: Random): Double {
            val u = r.nextDouble().coerceAtLeast(1e-12); val v = r.nextDouble()
            return sqrt(-2 * kotlin.math.ln(u)) * kotlin.math.cos(2 * PI * v)
        }
    }
}
