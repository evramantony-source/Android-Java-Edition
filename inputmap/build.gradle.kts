/*
 * :inputmap — key code tables (GLFW, LWJGL 2, Minecraft key names). This is Zalith Launcher 2's
 * InputMap module, compiled from the pinned submodule (GPL-3.0) without changes. Both the
 * engine (keyboard input) and :controls (layout files) use it, so it is built once here.
 */
plugins {
    alias(libs.plugins.android.library)
}

val zalith = rootProject.file("third_party/zalith")

android {
    namespace = "com.movtery.inputmap"
    compileSdk { version = release(libs.versions.compileSdk.get().toInt()) { minorApiLevel = 2 } }
    defaultConfig { minSdk = libs.versions.minSdk.get().toInt() }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets {
        getByName("main") {
            java.directories.add(File(zalith, "InputMap/src/main/java").path)
            kotlin.directories.add(File(zalith, "InputMap/src/main/java").path)
        }
    }
    lint { abortOnError = false }
}

dependencies {
    implementation(libs.androidx.core.ktx)
}
