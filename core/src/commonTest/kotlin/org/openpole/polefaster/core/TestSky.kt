package org.openpole.polefaster.core

import org.openpole.polefaster.core.sky.Catalog
import kotlin.math.abs
import kotlin.math.roundToLong

/** The bytes of the bundled star catalog, read the way each platform's tests can. */
expect fun testCatalogBytes(): ByteArray

object TestSky {
    val catalog: Catalog by lazy { Catalog.parse(testCatalogBytes()) }

    /** [x] with two decimals (String.format is JVM-only). */
    fun fixed2(x: Double): String {
        val n = (abs(x) * 100).roundToLong()
        return "${if (x < 0 && n != 0L) "-" else ""}${n / 100}.${(n % 100).toString().padStart(2, '0')}"
    }
}
