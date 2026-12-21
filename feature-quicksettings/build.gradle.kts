plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// In-game quick settings (docs/DECISIONS.md D-114). The panel and the launcher side are Kotlin; the
// game side is a small Java agent (agent/src) compiled here to Java 8 bytecode and shipped as an
// asset, added to the game only while the feature is turned on.
android {
    namespace = "dev.verdant.feature.quicksettings"
    compileSdk { version = release(libs.versions.compileSdk.get().toInt()) { minorApiLevel = 2 } }
    defaultConfig { minSdk = libs.versions.minSdk.get().toInt() }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    testOptions { unitTests.isReturnDefaultValues = true }
}

val bridgeClasses = layout.buildDirectory.dir("bridge/classes")
val compileOptionsBridge = tasks.register<JavaCompile>("compileOptionsBridge") {
    source = fileTree("agent/src") { include("**/*.java") }
    classpath = files()
    destinationDirectory.set(bridgeClasses)
    options.release.set(8)
    options.compilerArgs.addAll(listOf("-Xlint:-options", "-encoding", "UTF-8"))
}

val optionsBridgeJar = tasks.register<Jar>("optionsBridgeJar") {
    from(compileOptionsBridge)
    archiveFileName.set("options-bridge.jar")
    destinationDirectory.set(layout.buildDirectory.dir("bridge/jar"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    manifest {
        attributes(
            "Premain-Class" to "dev.verdant.bridge.OptionsBridge",
            "Agent-Class" to "dev.verdant.bridge.OptionsBridge",
            "Can-Redefine-Classes" to "false",
            "Can-Retransform-Classes" to "false",
        )
    }
}

/** Puts the agent jar at assets/quicksettings/options-bridge.jar. */
abstract class BridgeAsset : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val jar: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val dir = outputDir.get().asFile.resolve("quicksettings").apply { deleteRecursively(); mkdirs() }
        jar.get().asFile.copyTo(dir.resolve("options-bridge.jar"), overwrite = true)
    }
}

val bridgeAsset = tasks.register<BridgeAsset>("optionsBridgeAsset") {
    jar.set(optionsBridgeJar.flatMap { it.archiveFile })
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(bridgeAsset, BridgeAsset::outputDir)
    }
}

// The bridge tests run the real agent jar in a child JVM against fake game classes.
tasks.withType<Test>().configureEach {
    dependsOn(optionsBridgeJar)
    systemProperty("bridgeJar", optionsBridgeJar.get().archiveFile.get().asFile.absolutePath)
    // Optional: real mapping files for BridgeNamesRealFilesTest (skipped when not set).
    System.getenv("VERDANT_MAPPINGS_DIR")?.let { systemProperty("mappingsDir", it) }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":ui"))
    implementation(libs.androidx.core.ktx)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.foundation)
    implementation(libs.androidx.material3)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}
