import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenEnvSpec
import org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenPlugin

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

/**
 * Times star detection and plate solving from the shared core, on the JVM
 * (./gradlew :spike-bench:benchJvm) and in the browser as WebAssembly
 * (./gradlew :spike-bench:wasmJsBrowserDistribution, then serve the output).
 */
kotlin {
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName.set("bench")
        browser {
            commonWebpackConfig { outputFileName = "bench.js" }
        }
        binaries.executable()
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":core"))
        }
        wasmJsMain.dependencies {
            implementation(libs.kotlinx.browser)
        }
    }
}

// Binaryen comes from the repository declared in settings.gradle.kts.
plugins.withType<BinaryenPlugin> { the<BinaryenEnvSpec>().downloadBaseUrl.set(null as String?) }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.register<JavaExec>("benchJvm") {
    group = "verification"
    description = "Runs the detection and solving benchmark on the JVM."
    val jvm = kotlin.jvm()
    val main = jvm.compilations.getByName("main")
    classpath(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass.set("org.openpole.polefaster.bench.MainKt")
    maxHeapSize = "1g"
}

/** The browser benchmark page: the optimized module, the star catalog and web/. Serve build/site over HTTP. */
val benchSite by tasks.registering(Sync::class) {
    group = "build"
    description = "Assembles the browser benchmark page in build/site."
    dependsOn("compileProductionExecutableKotlinWasmJsOptimize")
    from(layout.buildDirectory.dir("compileSync/wasmJs/main/productionExecutable/optimized"))
    from(project(":core").file("src/commonMain/resources/polefaster/stars.bin"))
    from("web")
    into(layout.buildDirectory.dir("site"))
}
