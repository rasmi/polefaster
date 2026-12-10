package org.openpole.polefaster.core

import org.openpole.polefaster.core.sky.Catalog

actual fun testCatalogBytes(): ByteArray =
    Catalog::class.java.getResourceAsStream(Catalog.RESOURCE)!!.use { it.readBytes() }
