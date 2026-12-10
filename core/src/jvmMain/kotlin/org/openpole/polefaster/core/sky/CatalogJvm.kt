package org.openpole.polefaster.core.sky

import java.io.InputStream

/** Reads a catalog file from [input] (and closes it). */
fun Catalog.Companion.load(input: InputStream): Catalog = Catalog.parse(input.use { it.readBytes() })

/** The catalog bundled in this library's resources. */
fun Catalog.Companion.bundled(): Catalog = load(
    Catalog::class.java.getResourceAsStream(Catalog.RESOURCE) ?: error("star catalog missing from resources"),
)
