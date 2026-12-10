package org.openpole.polefaster.core

import org.openpole.polefaster.core.sky.Catalog
import org.openpole.polefaster.core.sky.bundled

object TestSky {
    val catalog: Catalog by lazy { Catalog.bundled() }
}
