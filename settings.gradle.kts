pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Binaryen, which the Kotlin/Wasm build uses to optimize the web
        // bundles. The Kotlin plugin would add this repository to each
        // project itself, which FAIL_ON_PROJECT_REPOS forbids, so it is
        // declared here (and the plugin's own is turned off in those projects).
        exclusiveContent {
            forRepository {
                ivy("https://github.com/WebAssembly/binaryen/releases/download") {
                    name = "Binaryen"
                    patternLayout { artifact("version_[revision]/binaryen-version_[revision]-[classifier].[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter { includeModule("com.github.webassembly", "binaryen") }
        }
    }
}

rootProject.name = "PoleFaster"

include(":core", ":ui", ":usb", ":app", ":web")

// Web spike: times the shared core compiled to WebAssembly (see spike/bench).
include(":spike-bench", ":spike-compose")
project(":spike-bench").projectDir = file("spike/bench")
project(":spike-compose").projectDir = file("spike/compose")
