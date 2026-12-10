package org.openpole.polefaster.bench

import org.openpole.polefaster.core.sky.Catalog

fun main() {
    val bytes = Catalog::class.java.getResourceAsStream(Catalog.RESOURCE)!!.use { it.readBytes() }
    val vm = "${System.getProperty("java.vm.name")} ${System.getProperty("java.version")}"
    // One warm-up pass so the JIT has compiled the hot loops, as it will have on a phone mid-session.
    Bench().run(bytes, frames = 6, rounds = 1)
    println(Bench { println(it) }.run(bytes).report("the JVM ($vm)"))
}
