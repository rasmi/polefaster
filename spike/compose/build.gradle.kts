import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenEnvSpec
import org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenPlugin

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

/**
 * A bare Compose Multiplatform page for the browser, to measure what Compose
 * costs to download before any of PoleFaster's own UI is added.
 */
kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName.set("hello")
        browser()
        binaries.executable()
    }

    sourceSets {
        wasmJsMain.dependencies {
            implementation(libs.cmp.runtime)
            implementation(libs.cmp.foundation)
            implementation(libs.cmp.material3)
            implementation(libs.cmp.ui)
        }
    }
}

// Binaryen comes from the repository declared in settings.gradle.kts.
plugins.withType<BinaryenPlugin> { the<BinaryenEnvSpec>().downloadBaseUrl.set(null as String?) }

/**
 * The page without webpack: the optimized module, Skia's runtime and web/index.html,
 * whose import map points @js-joda/core (from kotlinx-datetime, via Material 3) at
 * js-joda.esm.js. The Pages workflow adds that file from npm.
 */
val composeSite by tasks.registering(Sync::class) {
    group = "build"
    description = "Assembles the bare Compose page in build/site."
    dependsOn("compileProductionExecutableKotlinWasmJsOptimize", "unpackSkikoRuntimeForWasmJs")
    from(layout.buildDirectory.dir("compileSync/wasmJs/main/productionExecutable/optimized")) { exclude("*.map") }
    from(layout.buildDirectory.dir("compose/skiko-wasmJs-runtime")) { include("skiko.mjs", "skiko.wasm") }
    from("web")
    into(layout.buildDirectory.dir("site"))
}
