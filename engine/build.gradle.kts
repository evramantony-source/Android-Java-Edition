import javax.inject.Inject

/*
 * :engine — the launch engine. Everything under third_party/zalith is the pinned
 * Zalith Launcher 2 engine (GPL-3.0); see docs/ENGINE_DECISION.md.
 */
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val zalith = rootProject.file("third_party/zalith/ZalithLauncher")

android {
    namespace = "dev.verdant.engine"
    compileSdk { version = release(libs.versions.compileSdk.get().toInt()) { minorApiLevel = 2 } }
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")
        externalNativeBuild {
            ndkBuild {
                arguments += listOf("-j${Runtime.getRuntime().availableProcessors()}")
            }
        }
    }

    flavorDimensions += "abi"
    productFlavors {
        create("arm64") {
            dimension = "abi"
            ndk { abiFilters += listOf("arm64-v8a") }
        }
        create("universal") {
            dimension = "abi"
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64") }
        }
    }

    externalNativeBuild {
        ndkBuild { path = File(zalith, "src/main/jni/Android.mk") }
    }

    sourceSets {
        getByName("main") {
            jniLibs.srcDir(File(zalith, "src/main/jniLibs"))
        }
    }

    buildFeatures {
        prefab = true
        buildConfig = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isReturnDefaultValues = true }
    lint { abortOnError = false }
}

/**
 * Copies the engine assets we need out of the pinned submodule (runtimes, LWJGL jars,
 * launcher components, default options) into a generated assets folder. Per-ABI pruning
 * and SHA-1 manifest generation happen in :app after all assets are merged, exactly like
 * upstream does.
 */
abstract class CopyEngineAssets : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val fs: FileSystemOperations

    @TaskAction
    fun run() {
        fs.sync {
            from(source) {
                include("runtimes/**", "app_runtime/**", "components/**", "game/options.txt", "game/version-alias.csv", "game/unlist_versions.json")
                exclude("**/manifest.json")
            }
            into(outputDir)
        }
    }
}

val copyEngineAssets = tasks.register<CopyEngineAssets>("copyEngineAssets") {
    source.set(File(zalith, "src/main/assets"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyEngineAssets, CopyEngineAssets::outputDir)
    }
}

dependencies {
    api(project(":core"))
    api(project(":inputmap"))
    // Upstream's prebuilt renderer / audio / SDL / LWJGL-native AARs hold only .so files and
    // assets. A library module can't bundle local AARs, so :app packages them (see app/build.gradle.kts).
    implementation(libs.bytehook)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.gson)
    implementation(libs.commons.compress)
    implementation(libs.commons.io)
    implementation(libs.xz)
    testImplementation(libs.junit)
}
