import javax.inject.Inject

/*
 * :controls — on-screen control layouts. The layout model, renderer and editor canvas are
 * Zalith Launcher 2's LayerController module (with InputMap from :inputmap), compiled from the pinned
 * submodule (GPL-3.0) without changes, so Zalith layout files work as they are.
 * Our own glue lives in src/main/java.
 */
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val zalith = rootProject.file("third_party/zalith")

android {
    namespace = "dev.verdant.controls"
    compileSdk { version = release(libs.versions.compileSdk.get().toInt()) { minorApiLevel = 2 } }
    defaultConfig { minSdk = libs.versions.minSdk.get().toInt() }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    sourceSets {
        getByName("main") {
            // Upstream keeps Java and Kotlin together under src/main/java. InputMap comes from :inputmap.
            java.directories.add(File(zalith, "LayerController/src/main/java").path)
            kotlin.directories.add(File(zalith, "LayerController/src/main/java").path)
        }
    }
    testOptions { unitTests.isReturnDefaultValues = true }
    // Upstream code is compiled unchanged; its lint findings are upstream's to fix.
    lint { abortOnError = false }
}

/** Copies upstream's default layout into the assets as controls/default_layout.json. */
abstract class CopyDefaultLayout : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val fs: FileSystemOperations

    @TaskAction
    fun run() {
        fs.sync {
            from(source) { into("controls") }
            into(outputDir)
        }
    }
}

val copyDefaultLayout = tasks.register<CopyDefaultLayout>("copyDefaultLayout") {
    source.set(File(zalith, "ZalithLauncher/src/main/assets/default_layout.json"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyDefaultLayout, CopyDefaultLayout::outputDir)
    }
}

dependencies {
    api(project(":core"))
    api(project(":inputmap"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    api(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    api(libs.androidx.material3)
    api(libs.kotlinx.serialization.json)
    // TouchController mod support (LGPL-3.0), as in Zalith.
    api(libs.touchcontroller.proxy.client)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
