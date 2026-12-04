import javax.inject.Inject

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "org.openpole.polefaster.usb"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig { minSdk = 31 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core"))
    api(libs.kotlinx.coroutines.android)
}

/**
 * Builds the OpenPole firmware from the git submodule with SDCC (see
 * openpole/README.md) and bundles the HEX file as an asset. Pass
 * -Ppolefaster.firmwareHex=path/to/openpole.hex to use a prebuilt file instead.
 */
abstract class BuildFirmware : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Internal
    abstract val repo: DirectoryProperty

    @get:Internal
    abstract val workDir: DirectoryProperty

    @get:Input
    abstract val usbVid: Property<String>

    @get:Input
    abstract val usbPid: Property<String>

    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val prebuilt: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val exec: ExecOperations

    @TaskAction
    fun build() {
        val out = outputDir.get().asFile.also { it.mkdirs() }.resolve("openpole.hex")
        if (prebuilt.isPresent) {
            prebuilt.get().asFile.copyTo(out, overwrite = true)
            return
        }
        val repoDir = repo.get().asFile
        if (!repoDir.resolve("Makefile").exists()) {
            throw GradleException("The OpenPole submodule is missing: run `git submodule update --init`.")
        }
        val build = workDir.get().asFile
        exec.exec {
            commandLine("make", "-C", repoDir.absolutePath, "BUILD=${build.absolutePath}", "USB_VID=${usbVid.get()}", "USB_PID=${usbPid.get()}")
        }
        build.resolve("openpole.hex").copyTo(out, overwrite = true)
    }
}

val openpoleDir = rootProject.layout.projectDirectory.dir("openpole")
val buildFirmware = tasks.register<BuildFirmware>("buildFirmware") {
    sources.from(openpoleDir.dir("firmware"), openpoleDir.file("Makefile"))
    repo.set(openpoleDir)
    workDir.set(layout.buildDirectory.dir("openpole"))
    usbVid.set(providers.gradleProperty("polefaster.usbVid").orElse("0x1209"))
    usbPid.set(providers.gradleProperty("polefaster.usbPid").orElse("0x0001"))
    providers.gradleProperty("polefaster.firmwareHex").orNull?.let { prebuilt.set(file(it)) }
    outputDir.set(layout.buildDirectory.dir("generated/firmware"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(buildFirmware, BuildFirmware::outputDir)
    }
}
