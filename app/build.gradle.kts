import com.android.build.api.variant.impl.VariantOutputImpl
import com.android.build.gradle.tasks.MergeSourceSetFolders
import groovy.json.JsonOutput
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val appName = providers.gradleProperty("app_name").get()
val appId = providers.gradleProperty("app_id").get()
val appIdentifier = providers.gradleProperty("app_identifier").get()

// ---- versioning: versionCode = commits on HEAD, versionName = latest tag --------------------
// The commit count only grows along the branch and is the same in every workflow, so an APK
// from a release always installs over an older build (a run number restarts per workflow and
// would make Android refuse the update). CI checks out full history (fetch-depth: 0).
val versionCodeValue: Int = runCatching {
    providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }.standardOutput.asText.get().trim().toInt()
}.getOrNull() ?: System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
val gitTag: String = runCatching {
    providers.exec { commandLine("git", "describe", "--tags", "--abbrev=0", "--match", "v[0-9]*") }.standardOutput.asText.get().trim()
}.getOrNull()?.takeIf { it.isNotBlank() } ?: "v0.1.0"
val shortSha: String = (System.getenv("GITHUB_SHA")?.take(7)) ?: runCatching {
    providers.exec { commandLine("git", "rev-parse", "--short=7", "HEAD") }.standardOutput.asText.get().trim()
}.getOrDefault("local")
val versionNameValue = gitTag.removePrefix("v")

// ---- signing: from CI secrets, else debug key (see docs/DECISIONS.md D-009) -----------------
val keystoreFile = System.getenv("KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.isFile }
val hasReleaseKey = keystoreFile != null && !System.getenv("KEYSTORE_PASSWORD").isNullOrEmpty()

android {
    namespace = "dev.verdant.launcher"
    compileSdk { version = release(libs.versions.compileSdk.get().toInt()) { minorApiLevel = 2 } }
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = appId
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = versionCodeValue
        versionName = versionNameValue
        manifestPlaceholders["app_name"] = appName
        buildConfigField("String", "APP_NAME", "\"$appName\"")
        buildConfigField("String", "APP_IDENTIFIER", "\"$appIdentifier\"")
        buildConfigField("String", "GIT_SHA", "\"$shortSha\"")
        buildConfigField("String", "MS_CLIENT_ID", "\"${System.getenv("MS_CLIENT_ID") ?: ""}\"")
        // Optional; without it Browse offers Modrinth only. CurseForge keys contain "$", which is fine in a Java string.
        buildConfigField("String", "CURSEFORGE_API_KEY", "\"${(System.getenv("CURSEFORGE_API_KEY") ?: "").replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = keystoreFile
                // Trimmed: a phone keyboard easily adds a space or line break when the secrets are typed.
                storePassword = System.getenv("KEYSTORE_PASSWORD")?.trim()
                // SIGNING_KEY_ALIAS: the alias CI found in the keystore (build.yml); KEY_ALIAS otherwise.
                keyAlias = (System.getenv("SIGNING_KEY_ALIAS") ?: System.getenv("KEY_ALIAS"))?.trim()
                keyPassword = System.getenv(if (System.getenv("SIGNING_KEY_PASSWORD_FROM_STORE") == "true") "KEYSTORE_PASSWORD" else "KEY_PASSWORD")?.trim()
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

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    packaging {
        // The JVM dlopen()s renderer and runtime libraries by path: they must be extracted.
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += listOf("**/libbytehook.so", "**/libc++_shared.so")
        }
        resources { excludes += listOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/OSGI-INF/MANIFEST.MF") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
        warningsAsErrors = false
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

// ---- asset post-processing (port of Zalith Launcher 2's build logic, GPL-3.0) ---------------
fun File.sha1Hex(): String {
    val md = MessageDigest.getInstance("SHA-1")
    inputStream().use { s -> val b = ByteArray(8192); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
    return md.digest().joinToString("") { "%02x".format(it) }
}

fun writeAssetManifest(assetsDir: File, component: String) {
    val dir = File(assetsDir, component)
    if (!dir.isDirectory) return
    val files = dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(dir).invariantSeparatorsPath }
        .filter { it != "version" && it != "manifest.json" }.sorted()
        .map { linkedMapOf("path" to it, "size" to File(dir, it).length(), "sha1" to File(dir, it).sha1Hex()) }.toList()
    if (files.isEmpty()) return
    File(dir, "manifest.json").writeText(
        JsonOutput.prettyPrint(JsonOutput.toJson(linkedMapOf("formatVersion" to 1, "component" to component, "algorithm" to "SHA-1", "files" to files))) + "\n"
    )
}

androidComponents {
    onVariants { variant ->
        val flavor = variant.productFlavors.firstOrNull { it.first == "abi" }?.second ?: "universal"
        val abi = if (flavor == "arm64") "arm64-v8a" else null
        val arch = if (flavor == "arm64") "arm64" else null
        val variantName = variant.name.replaceFirstChar { it.uppercaseChar() }
        afterEvaluate {
            tasks.named("merge${variantName}Assets", MergeSourceSetFolders::class.java).configure {
                inputs.property("abiFlavor", flavor)
                val overrides = rootProject.file("compat/overrides.json")
                inputs.file(overrides)
                doLast {
                    val assetsDir = outputDir.get().asFile
                    // Built-in copy of compat/overrides.json, used until the app has downloaded one.
                    overrides.copyTo(File(assetsDir, "compat/overrides.json"), overwrite = true)
                    if (arch != null) {
                        // Every bundled JRE folder (jre-8, jre-17, ... and any an engine update adds).
                        File(assetsDir, "runtimes").listFiles { f -> f.isDirectory && f.name.startsWith("jre-") }.orEmpty().forEach { jreDir ->
                            jreDir.listFiles()?.forEach {
                                if (it.name != "version" && !it.name.contains("universal") && it.name != "bin-$arch.tar.xz") it.delete()
                            }
                        }
                        File(assetsDir, "app_runtime/lwjgl").listFiles()?.forEach { v ->
                            File(v, "natives").listFiles()?.forEach { d -> if (d.isDirectory && d.name != abi) d.deleteRecursively() }
                        }
                        File(assetsDir, "runtimes/jna").listFiles()?.forEach { v ->
                            File(v, "natives").listFiles()?.forEach { d -> if (d.isDirectory && d.name != abi) d.deleteRecursively() }
                        }
                    }
                    val components = mutableListOf("components/auth_libs", "components/caciocavallo", "components/caciocavallo17", "components/launcher", "runtimes/jna")
                    File(assetsDir, "app_runtime/lwjgl").listFiles()?.filter { it.isDirectory }?.forEach { components += "app_runtime/lwjgl/${it.name}" }
                    components.forEach { writeAssetManifest(assetsDir, it) }
                }
            }
        }
        variant.outputs.forEach { output ->
            if (output is VariantOutputImpl) {
                val signed = if (variant.buildType == "release" && !hasReleaseKey) "-unsigned-release" else ""
                val type = if (variant.buildType == "debug") "-debug" else ""
                output.outputFileName.set("$appIdentifier-$versionNameValue-$shortSha-$flavor$type$signed.apk")
            }
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":engine"))
    // Engine natives and assets: renderers, OpenAL, SDL, LWJGL natives (pinned Zalith Launcher 2 submodule).
    implementation(fileTree(mapOf("dir" to rootProject.file("third_party/zalith/ZalithLauncher/libs"), "include" to listOf("*.aar"))))
    implementation(project(":ui"))
    implementation(project(":feature-accounts"))
    implementation(project(":feature-instances"))
    implementation(project(":feature-browse"))
    implementation(project(":controls"))
    implementation(project(":feature-controls"))
    implementation(project(":feature-settings"))
    implementation(project(":feature-diagnostics"))
    implementation(project(":feature-skins"))
    implementation(project(":feature-skin-search"))
    implementation(project(":feature-capes"))
    implementation(project(":feature-resourcepacks"))
    implementation(project(":feature-worlds"))
    implementation(project(":feature-seeds"))
    implementation(project(":feature-servers"))
    implementation(project(":feature-screenshots"))
    implementation(project(":feature-stats"))
    implementation(project(":feature-news"))
    implementation(project(":feature-widgets"))
    implementation(project(":feature-quicksettings"))
    implementation(project(":feature-gamepad"))
    implementation(project(":feature-modprofiles"))
    implementation(project(":feature-modadvice"))
    implementation(project(":feature-sync"))
    implementation(project(":feature-server"))
    implementation(project(":studio-kit"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    debugImplementation(libs.androidx.ui.tooling)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.dagger.hilt.android)
    ksp(libs.dagger.hilt.compiler)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    // Real-device launch test (Firebase Test Lab, .github/workflows/device-test.yml).
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
