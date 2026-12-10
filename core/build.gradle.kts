import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

/**
 * The shared PoleFaster core: protocol, image, sky, solve and align. The JVM
 * target serves the Android app; the wasmJs target serves the web version.
 * Code that needs java.io or java.util.zip (SessionFile, Catalog.bundled)
 * lives in jvmMain. The tests are common, except the session-file one.
 */
kotlin {
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
        nodejs()
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test.common)
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.junit)
        }
        wasmJsTest.dependencies {
            implementation(libs.kotlinx.browser)
        }
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// The same tests run on the JVM (jvmTest) and as WebAssembly in Node.js
// (wasmJsNodeTest, which needs Node 22 or newer).
tasks.named<org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest>("wasmJsNodeTest") {
    environment("POLEFASTER_STARS", file("src/commonMain/resources/polefaster/stars.bin").absolutePath)
}

tasks.named<Test>("jvmTest") {
    maxHeapSize = "2g"
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
