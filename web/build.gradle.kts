import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenEnvSpec
import org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenPlugin

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

/**
 * PoleFaster for the browser: the shared screens and alignment flow (ui) on
 * Compose for Web, with the camera over WebUSB. See web/README.md.
 */
kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName.set("polefaster")
        browser()
        binaries.executable()
    }

    sourceSets {
        wasmJsMain.dependencies {
            implementation(project(":ui"))
            implementation(libs.kotlinx.browser)
        }
    }
}

/** The version the guide shows: the Android app's, and the commit it was built from in CI. */
val webVersion = providers.environmentVariable("GITHUB_SHA").map { "0.1.0 (web, ${it.take(7)})" }.orElse("0.1.0 (web)")
val buildInfo by tasks.registering {
    val out = layout.buildDirectory.dir("generated/buildInfo")
    inputs.property("version", webVersion)
    outputs.dir(out)
    doLast {
        val f = out.get().file("org/openpole/polefaster/web/BuildInfo.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("package org.openpole.polefaster.web\n\ninternal const val WEB_VERSION = \"${webVersion.get()}\"\n")
    }
}
kotlin.sourceSets.named("wasmJsMain") { kotlin.srcDir(buildInfo) }

// Binaryen comes from the repository declared in settings.gradle.kts.
plugins.withType<BinaryenPlugin> { the<BinaryenEnvSpec>().downloadBaseUrl.set(null as String?) }

/**
 * The site without webpack: the optimized module, Skia's runtime, the static
 * files in site/, the star catalog and the Inter font. The Pages workflow adds
 * openpole.hex (built from the pinned OpenPole submodule) and js-joda, which
 * kotlinx-datetime imports and site/index.html maps to js-joda.esm.js.
 */
val webSite by tasks.registering(Sync::class) {
    group = "build"
    description = "Assembles the web app in build/site."
    dependsOn("compileProductionExecutableKotlinWasmJsOptimize", "unpackSkikoRuntimeForWasmJs")
    from(layout.buildDirectory.dir("compileSync/wasmJs/main/productionExecutable/optimized")) { exclude("*.map") }
    from(layout.buildDirectory.dir("compose/skiko-wasmJs-runtime")) { include("skiko.mjs", "skiko.wasm") }
    from("site")
    from(rootProject.file("core/src/commonMain/resources/polefaster/stars.bin"))
    from(rootProject.file("ui/src/androidMain/res/font/inter.ttf"))
    into(layout.buildDirectory.dir("site"))
}
