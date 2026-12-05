/*
 * Port of Zalith Launcher 2 game/multirt/{Runtime,RuntimesManager}.kt and
 * components/jre/{Jre,UnpackJreTask}.kt (GPL-3.0), itself modified from PojavLauncher's
 * MultiRTUtils (LGPL-3.0). Modified for Verdant Launcher: no Android resources, no MMKV.
 *
 * Original code Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors.
 * This file is part of Verdant Launcher and is licensed under GPL-3.0-or-later.
 */
package dev.verdant.engine.runtime

import android.content.Context
import android.system.Os
import com.movtery.zalithlauncher.utils.device.Architecture
import com.movtery.zalithlauncher.utils.logging.Logger
import dev.verdant.engine.internal.EnginePaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.apache.commons.io.FileUtils
import org.apache.commons.io.IOUtils
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "Runtimes"

data class Runtime(
    val name: String,
    val versionString: String?,
    val arch: String?,
    val javaVersion: Int,
    val isProvidedByLauncher: Boolean,
    val isJDK8: Boolean,
) {
    constructor(name: String) : this(name, null, null, 0, false, false)

    fun isCompatible(): Boolean =
        versionString != null && Architecture.getDeviceArchitecture() == Architecture.archAsInt(arch)
}

/** Bundled runtimes (upstream assets runtimes/jre-N). 25 is required by the newest Minecraft. */
/**
 * A Java runtime bundled in the APK. The list isn't fixed: every `assets/runtimes/jre-<major>`
 * folder the build packaged is one (8, 17, 21 and 25 today; an engine update that adds jre-29
 * brings Java 29 with no code change).
 */
data class Jre(val jreName: String, val jrePath: String, val majorVersion: Int) {
    companion object {
        private val NAME = Regex("^jre-(\\d+)$")
        @Volatile private var cached: List<Jre>? = null

        fun bundled(context: Context): List<Jre> = cached ?: runCatching {
            context.assets.list("runtimes").orEmpty().mapNotNull { dir ->
                NAME.find(dir)?.groupValues?.get(1)?.toIntOrNull()?.let { Jre("Internal-$it", "runtimes/$dir", it) }
            }.sortedBy { it.majorVersion }
        }.getOrDefault(emptyList()).also { cached = it }

        fun isBundledName(context: Context, name: String) = bundled(context).any { it.jreName == name }
    }
}

object RuntimesManager {
    private val cache = ConcurrentHashMap<String, Runtime>()
    private val folder get() = EnginePaths.multirt
    private const val JAVA_VERSION_STR = "JAVA_VERSION=\""
    private const val OS_ARCH_STR = "OS_ARCH=\""

    fun getRuntimes(forceLoad: Boolean = false): List<Runtime> =
        folder.listFiles()?.filter { it.isDirectory }?.map { loadRuntime(it.name, forceLoad) }
            ?.sortedByDescending { it.javaVersion } ?: emptyList()

    /** Smallest installed, compatible runtime whose major version is >= [majorVersion]. */
    fun getNearestJreName(majorVersion: Int): String? =
        getRuntimes().filter { it.javaVersion >= majorVersion && it.isCompatible() }
            .minByOrNull { it.javaVersion }?.name

    fun isRuntimeExists(name: String) = name.isNotEmpty() && File(folder, name).isDirectory

    fun forceReload(name: String): Runtime { cache.remove(name); return loadRuntime(name) }

    fun loadRuntime(name: String, forceLoad: Boolean = false): Runtime {
        cache[name]?.takeIf { !forceLoad }?.let { return it }
        val dir = File(folder, name)
        val release = File(dir, "release")
        val runtime = if (!release.exists()) Runtime(name) else runCatching {
            val content = release.readText()
            val javaVersion = content.extract(JAVA_VERSION_STR)
            val osArch = content.extract(OS_ARCH_STR)
            if (javaVersion != null && osArch != null) {
                val parts = javaVersion.split('.')
                val major = if (parts.first() == "1") parts.getOrNull(1)?.toIntOrNull() ?: 0 else parts.first().toIntOrNull() ?: 0
                Runtime(name, javaVersion, osArch, major, name.startsWith("Internal-"), isJDK8(dir.absolutePath))
            } else Runtime(name)
        }.getOrElse { Logger.error(TAG, "Failed to load runtime $name", it); Runtime(name) }
        cache[name] = runtime
        return runtime
    }

    private fun String.extract(prefix: String): String? {
        val i = indexOf(prefix); if (i < 0) return null
        val s = i + prefix.length; val e = indexOf('"', s); if (e < 0) return null
        return substring(s, e)
    }

    fun getRuntimeHome(name: String): File {
        val dest = File(folder, name)
        if (!dest.exists() || forceReload(name).versionString == null) throw IOException("Java runtime \"$name\" is broken or missing")
        return dest
    }

    fun loadInternalRuntimeVersion(name: String): String? =
        File(folder, "$name/version").takeIf { it.exists() }?.runCatching { readText() }?.getOrNull()

    fun removeRuntime(name: String) { File(folder, name).takeIf { it.exists() }?.let { FileUtils.deleteDirectory(it) }; cache.remove(name) }

    fun isJDK8(runtimeDir: String) = File(runtimeDir, "jre").exists() && File(runtimeDir, "bin/javac").exists()

    /** Imports a user-supplied runtime (.tar.xz), like Zalith's "custom runtime import". */
    suspend fun installRuntime(input: InputStream, name: String) = withContext(Dispatchers.IO) {
        val dest = File(folder, name)
        try {
            if (dest.exists()) FileUtils.deleteDirectory(dest)
            uncompressTarXZ(input, dest)
            unpack200(EnginePaths.nativeLib, dest.absolutePath)
            postPrepare(loadRuntime(name, forceLoad = true))
        } catch (e: Exception) { FileUtils.deleteDirectory(dest); throw e }
    }

    suspend fun installRuntimeBinPack(universal: InputStream, platform: InputStream, name: String, version: String) =
        withContext(Dispatchers.IO) {
            val dest = File(folder, name)
            try {
                if (dest.exists()) FileUtils.deleteDirectory(dest)
                universal.use { uncompressTarXZ(it, dest) }
                platform.use { uncompressTarXZ(it, dest) }
                unpack200(EnginePaths.nativeLib, dest.absolutePath)
                File(dest, "version").writeText(version)
                postPrepare(forceReload(name))
            } catch (e: Exception) { FileUtils.deleteDirectory(dest); throw e }
        }

    fun postPrepare(runtime: Runtime) {
        val dest = File(folder, runtime.name)
        if (!dest.exists()) return
        var libFolder = "lib"
        val arch = runtime.arch
        if (arch != null && File(dest, "$libFolder/$arch").exists()) libFolder += "/$arch"
        val jdk8 = isJDK8(dest.absolutePath)
        if (jdk8) libFolder = "jre/$libFolder"
        val ftIn = File(dest, "$libFolder/libfreetype.so.6")
        val ftOut = File(dest, "$libFolder/libfreetype.so")
        if (ftIn.exists() && (!ftOut.exists() || ftIn.length() != ftOut.length())) {
            if (!ftIn.renameTo(ftOut)) throw IOException("Failed to rename freetype")
        }
        val localXawt = File(EnginePaths.nativeLib, "libawt_xawt.so")
        val targetXawt = File(dest, "$libFolder/libawt_xawt.so")
        if (localXawt.exists()) { targetXawt.delete(); FileUtils.copyFile(localXawt, targetXawt) }
        val localJsound = File(EnginePaths.nativeLib, "libjsound.so")
        if (localJsound.exists()) {
            val target = File(dest, "$libFolder/libjsound.so"); target.delete(); FileUtils.copyFile(localJsound, target)
        }
    }

    private suspend fun unpack200(nativeLibraryDir: String, runtimePath: String) = withContext(Dispatchers.Default) {
        val files = FileUtils.listFiles(File(runtimePath), arrayOf("pack"), true)
        val pb = ProcessBuilder().directory(File(nativeLibraryDir))
        files.forEach { jar ->
            ensureActive()
            runCatching {
                pb.command("./libunpack200.so", "-r", jar.absolutePath, jar.absolutePath.replace(".pack", "")).start().waitFor()
            }.onFailure { Logger.error(TAG, "Failed to unpack the runtime!", it) }
        }
    }

    private suspend fun uncompressTarXZ(input: InputStream, dest: File) = withContext(Dispatchers.IO) {
        dest.mkdirs()
        val buffer = ByteArray(8192)
        TarArchiveInputStream(XZCompressorInputStream(input)).use { tar ->
            generateSequence { tar.nextEntry }.forEach { entry ->
                ensureActive()
                val out = File(dest, entry.name)
                require(out.canonicalPath.startsWith(dest.canonicalPath)) { "Unsafe path in runtime archive: ${entry.name}" }
                out.parentFile?.mkdirs()
                when {
                    entry.isSymbolicLink -> runCatching { if (out.exists()) out.delete(); Os.symlink(entry.linkName, out.absolutePath) }
                        .onFailure { Logger.warning(TAG, "symlink ${out.path} -> ${entry.linkName} failed: ${it.message}") }
                    entry.isDirectory -> out.mkdirs()
                    !out.exists() || out.length() != entry.size -> FileOutputStream(out).use { IOUtils.copyLarge(tar, it, buffer) }
                }
            }
        }
    }
}

/** Unpacks the bundled JREs from APK assets when missing or outdated (UnpackJreTask port). */
object BundledRuntimes {
    private fun archPack() = "bin-" + Architecture.archAsString(Architecture.getDeviceArchitecture()) + ".tar.xz"

    fun isAvailableInApk(context: Context, jre: Jre): Boolean =
        runCatching { context.assets.list(jre.jrePath)?.contains(archPack()) == true }.getOrDefault(false)

    private fun apkVersion(context: Context, jre: Jre): String? =
        runCatching { context.assets.open("${jre.jrePath}/version").use { it.readBytes().decodeToString().trim() } }.getOrNull()

    fun needsInstall(context: Context, jre: Jre): Boolean {
        if (!isAvailableInApk(context, jre)) return false
        val installed = RuntimesManager.loadInternalRuntimeVersion(jre.jreName)?.trim()
        return installed == null || installed != apkVersion(context, jre) || RuntimesManager.loadRuntime(jre.jreName, true).versionString == null
    }

    suspend fun install(context: Context, jre: Jre) {
        val version = apkVersion(context, jre) ?: throw IOException("Runtime ${jre.jreName} is not bundled in this APK")
        RuntimesManager.installRuntimeBinPack(
            context.assets.open("${jre.jrePath}/universal.tar.xz"),
            context.assets.open("${jre.jrePath}/${archPack()}"),
            jre.jreName, version
        )
    }

    /** Installs only the runtime needed for [major] (keeps first launch fast). */
    suspend fun ensureFor(context: Context, major: Int, onStatus: (String) -> Unit): String? {
        val jre = Jre.bundled(context).filter { it.majorVersion >= major }.minByOrNull { it.majorVersion } ?: return null
        if (needsInstall(context, jre)) {
            onStatus("Unpacking Java ${jre.majorVersion} runtime…")
            install(context, jre)
        }
        return jre.jreName.takeIf { RuntimesManager.isRuntimeExists(it) }
    }
}
