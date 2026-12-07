package dev.verdant.engine.runtime

import com.movtery.zalithlauncher.utils.device.Architecture
import com.movtery.zalithlauncher.utils.logging.Logger
import dev.verdant.core.compat.JavaSource
import dev.verdant.core.net.Http
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
 *    name, checked against the SHA-256 digest GitHub publishes for that asset;
 *  - "github-files": a folder in a GitHub repository holding Zalith's split runtime
 *    (`universal.tar.xz` + `bin-<cpu>.tar.xz` + `version`), each file checked against the git
 *    SHA-1 GitHub publishes for it.
 * Files are accepted only when their checksum matches, then unpacked and checked to be that Java
 * version for this device's CPU. scripts/ci/check-java-sources.py repeats this logic every week.
 */
class JavaDownloader(private val cacheDir: File) {
    class NotAvailable(message: String) : Exception(message)

    /** One file to download; [hash] is "sha256:<hex>" or "gitsha1:<hex>". */
    private data class Part(val url: String, val hash: String)
    /** One archive ([bin] null) or a split pack; [version] is the pack's version text. */
    private data class Pack(val main: Part, val bin: Part?, val version: String?)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Installs Java [major] as "Downloaded-<major>" and returns that runtime name. */
    suspend fun ensure(major: Int, sources: List<JavaSource>, onStatus: (String) -> Unit): String {
        val name = "Downloaded-$major"
        if (RuntimesManager.isRuntimeExists(name) && RuntimesManager.forceReload(name).let { it.javaVersion >= major && it.isCompatible() }) return name
        val arch = Architecture.archAsString(Architecture.getDeviceArchitecture())
        val tried = mutableListOf<String>()
        for (source in sources) {
            val label = source.repo ?: source.url ?: source.type
            val pack = runCatching { packFor(source, major, arch) }
                .onFailure { tried += "$label: ${it.message}" }.getOrNull() ?: continue
            onStatus("Downloading Java $major…")
            val files = listOfNotNull(pack.main, pack.bin).mapIndexed { i, _ -> File(cacheDir, "java-$major-$arch.$i.download").apply { parentFile?.mkdirs() } }
            try {
                val bad = listOfNotNull(pack.main, pack.bin).zip(files).firstNotNullOfOrNull { (part, file) ->
                    Http.download(listOf(part.url), file)
                    val got = hashOf(file, part.hash.substringBefore(':'))
                    if (got.equals(part.hash.substringAfter(':'), ignoreCase = true)) null
                    else "${part.url}: ${part.hash.substringBefore(':')} $got doesn't match ${part.hash.substringAfter(':')}"
                }
                if (bad != null) { tried += bad; continue }
                onStatus("Unpacking Java $major…")
                if (pack.bin == null) files[0].inputStream().use { RuntimesManager.installRuntime(it, name) }
                else RuntimesManager.installRuntimeBinPack(files[0].inputStream(), files[1].inputStream(), name, pack.version ?: "downloaded-$major")
                val rt = RuntimesManager.forceReload(name)
                if (rt.javaVersion < major || !rt.isCompatible()) {
                    RuntimesManager.removeRuntime(name)
                    tried += "${pack.main.url}: unpacked runtime is Java ${rt.javaVersion} for ${rt.arch ?: "an unknown CPU"}, not Java $major for $arch"
                    continue
                }
                Logger.info(TAG, "Installed Java $major from ${pack.main.url}")
                return name
            } catch (e: Exception) {
                tried += "${pack.main.url}: ${e.message}"
            } finally { files.forEach { it.delete() } }
        }
        Logger.warning(TAG, "No Java $major for $arch: ${tried.joinToString("; ")}")
        throw NotAvailable(
            "This version needs Java $major, which isn't built into the app, and no download source has Java $major for this device ($arch)." +
                if (tried.isEmpty()) "" else " Tried: ${tried.joinToString("; ").take(400)}"
        )
    }

    /** What [source] offers for this Java and CPU, or null if nothing. */
    private suspend fun packFor(source: JavaSource, major: Int, arch: String): Pack? = when (source.type) {
        "url" -> if (source.major == major && (source.arch == null || source.arch == arch) && source.url != null && source.sha256 != null)
            Pack(Part(source.url!!, "sha256:" + source.sha256!!), null, null) else null
        "github-release" -> githubAsset(source, major, arch)?.let { Pack(it, null, null) }
        "github-files" -> githubFiles(source, major, arch)
        else -> null
    }

    private suspend fun githubAsset(source: JavaSource, major: Int, arch: String): Part? {
        val repo = source.repo?.takeIf { REPO.matches(it) } ?: return null
        val exact = source.asset?.let { fill(it, major, arch) }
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
                val digest = o["digest"]?.jsonPrimitive?.content?.takeIf { it.startsWith("sha256:") }
                    ?: throw NotAvailable("$name in $repo has no published SHA-256, so it isn't trusted")
                val url = o["browser_download_url"]?.jsonPrimitive?.content ?: continue
                return Part(url, digest)
            }
        }
        return null
    }

    /** Zalith's split runtime in a repository folder ([JavaSource.path], with {major}). */
    private suspend fun githubFiles(source: JavaSource, major: Int, arch: String): Pack? {
        val repo = source.repo?.takeIf { REPO.matches(it) } ?: return null
        val path = source.path?.let { fill(it, major, arch) }?.trim('/') ?: return null
        val ref = source.ref?.takeIf { REF.matches(it) } ?: "main"
        val listing = runCatching {
            json.parseToJsonElement(Http.getString("https://api.github.com/repos/$repo/contents/$path?ref=$ref")) as? JsonArray
        }.getOrNull() ?: return null // no such folder: this source has no Java $major
        val files = listing.mapNotNull { it as? JsonObject }.associateBy { it["name"]?.jsonPrimitive?.content }
        fun part(name: String): Part? = files[name]?.let { o ->
            val url = o["download_url"]?.jsonPrimitive?.content ?: return@let null
            val sha = o["sha"]?.jsonPrimitive?.content ?: return@let null
            Part(url, "gitsha1:$sha")
        }
        val universal = part("universal.tar.xz") ?: return null
        val bin = part("bin-$arch.tar.xz") ?: return null
        val version = files["version"]?.get("download_url")?.jsonPrimitive?.content
            ?.let { runCatching { Http.getString(it).trim() }.getOrNull() }
        return Pack(universal, bin, version)
    }

    private fun fill(s: String, major: Int, arch: String) = s.replace("{major}", major.toString()).replace("{arch}", arch)

    /** "sha256" of the file, or "gitsha1": the SHA-1 git gives the file's contents ("blob <size>\0" + bytes). */
    private fun hashOf(f: File, algo: String): String {
        val md = MessageDigest.getInstance(if (algo == "gitsha1") "SHA-1" else "SHA-256")
        if (algo == "gitsha1") md.update("blob ${f.length()}\u0000".toByteArray())
        f.inputStream().use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "JavaDownloader"
        private val REPO = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
        private val REF = Regex("^[A-Za-z0-9_./-]+$")
        private val ARCH_SPELLINGS = mapOf(
            "arm64" to "(?:arm64|aarch64|arm64-v8a)", "x86_64" to "(?:x86_64|amd64|x64)",
            "arm" to "(?:arm(?!64)|aarch32|armv7|armeabi)", "x86" to "(?:x86(?!_64)|i[3-6]86)",
        )
    }
}
