package dev.verdant.engine.runtime

import com.movtery.zalithlauncher.utils.device.Architecture
import com.movtery.zalithlauncher.utils.logging.Logger
import dev.verdant.core.compat.JavaSource
import dev.verdant.core.net.Http
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.security.MessageDigest

/**
 * Downloads a Java runtime the APK doesn't bundle (for example Java 29 for a future Minecraft),
 * from the sources listed in compat/overrides.json, tried in order:
 *  - "url": a direct link for one Java version and CPU, with its SHA-256;
 *  - "github-release": the newest release of a GitHub repository that has an asset with the given
 *    name, checked against the SHA-256 digest GitHub publishes for that asset.
 * Files are accepted only when their SHA-256 matches, then unpacked (a `.tar.xz` of the runtime)
 * and checked to be that Java version for this device's CPU.
 */
class JavaDownloader(private val cacheDir: File) {
    class NotAvailable(message: String) : Exception(message)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Installs Java [major] as "Downloaded-<major>" and returns that runtime name. */
    suspend fun ensure(major: Int, sources: List<JavaSource>, onStatus: (String) -> Unit): String {
        val name = "Downloaded-$major"
        if (RuntimesManager.isRuntimeExists(name) && RuntimesManager.forceReload(name).let { it.javaVersion >= major && it.isCompatible() }) return name
        val arch = Architecture.archAsString(Architecture.getDeviceArchitecture())
        val tried = mutableListOf<String>()
        for (source in sources) {
            val candidate = runCatching { candidateFor(source, major, arch) }
                .onFailure { tried += "${source.repo ?: source.url}: ${it.message}" }.getOrNull() ?: continue
            onStatus("Downloading Java $major…")
            val file = File(cacheDir, "java-$major-$arch.download").apply { parentFile?.mkdirs() }
            try {
                Http.download(listOf(candidate.first), file)
                val sha = sha256(file)
                if (!sha.equals(candidate.second, ignoreCase = true)) {
                    tried += "${candidate.first}: SHA-256 $sha doesn't match ${candidate.second}"
                    continue
                }
                onStatus("Unpacking Java $major…")
                file.inputStream().use { RuntimesManager.installRuntime(it, name) }
                val rt = RuntimesManager.forceReload(name)
                if (rt.javaVersion < major || !rt.isCompatible()) {
                    RuntimesManager.removeRuntime(name)
                    tried += "${candidate.first}: unpacked runtime is Java ${rt.javaVersion} for ${rt.arch ?: "an unknown CPU"}, not Java $major for $arch"
                    continue
                }
                Logger.info(TAG, "Installed Java $major from ${candidate.first}")
                return name
            } catch (e: Exception) {
                tried += "${candidate.first}: ${e.message}"
            } finally { file.delete() }
        }
        Logger.warning(TAG, "No Java $major for $arch: ${tried.joinToString("; ")}")
        throw NotAvailable(
            "This version needs Java $major, which isn't built into the app, and no download source has Java $major for this device ($arch)." +
                if (tried.isEmpty()) "" else " Tried: ${tried.joinToString("; ").take(400)}"
        )
    }

    /** (download URL, expected SHA-256) for [source], or null if it has nothing for this Java and CPU. */
    private suspend fun candidateFor(source: JavaSource, major: Int, arch: String): Pair<String, String>? = when (source.type) {
        "url" -> if (source.major == major && (source.arch == null || source.arch == arch) && source.url != null && source.sha256 != null)
            source.url!! to source.sha256!! else null
        "github-release" -> githubAsset(source, major, arch)
        else -> null
    }

    private suspend fun githubAsset(source: JavaSource, major: Int, arch: String): Pair<String, String>? {
        val repo = source.repo?.takeIf { REPO.matches(it) } ?: return null
        val exact = source.asset?.replace("{major}", major.toString())?.replace("{arch}", arch)
        val pattern = source.assetPattern?.let { p ->
            runCatching { Regex(p.replace("{major}", major.toString()).replace("{arch}", ARCH_SPELLINGS[arch] ?: Regex.escape(arch))) }.getOrNull()
        }
        if (exact == null && pattern == null) return null
        val releases = json.parseToJsonElement(Http.getString("https://api.github.com/repos/$repo/releases?per_page=30")).jsonArray
        for (release in releases) {
            val assets = (release as? JsonObject)?.get("assets")?.jsonArray ?: continue
            for (a in assets) {
                val o = a.jsonObject
                val name = o["name"]?.jsonPrimitive?.content ?: continue
                if (name != exact && pattern?.containsMatchIn(name) != true) continue
                val wanted = name
                val digest = o["digest"]?.jsonPrimitive?.content?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
                    ?: throw NotAvailable("$wanted in $repo has no published SHA-256, so it isn't trusted")
                val url = o["browser_download_url"]?.jsonPrimitive?.content ?: continue
                return url to digest
            }
        }
        return null
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "JavaDownloader"
        private val REPO = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
        private val ARCH_SPELLINGS = mapOf(
            "arm64" to "(?:arm64|aarch64|arm64-v8a)", "x86_64" to "(?:x86_64|amd64|x64)",
            "arm" to "(?:arm(?!64)|aarch32|armv7|armeabi)", "x86" to "(?:x86(?!_64)|i[3-6]86)",
        )
    }
}
