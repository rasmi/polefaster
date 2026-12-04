package org.openpole.polefaster.core

import org.openpole.polefaster.core.sky.Catalog

object TestSky {
    val catalog: Catalog by lazy { Catalog.bundled() }
}
