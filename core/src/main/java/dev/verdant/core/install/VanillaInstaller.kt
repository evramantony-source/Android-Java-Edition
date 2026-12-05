package dev.verdant.core.install

import dev.verdant.core.net.Http
import dev.verdant.core.net.Mirrors
import dev.verdant.core.net.isValid
import dev.verdant.core.paths.LauncherPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Installs (or repairs) a vanilla version: version JSON, client jar, libraries and assets,
 * all from Mojang endpoints and all verified by SHA-1. Re-running it only fetches what is
 * missing or corrupt, so it doubles as "repair".
 */
class VanillaInstaller(
    private val paths: LauncherPaths,
    /** Parallel downloads (settings: 1–64). */
    var concurrency: Int = 16,
    /** Versions Mojang serves but doesn't list (see [VersionCatalog]). */
    private val extraEntries: () -> List<VersionManifest.Entry> = { emptyList() },
) {
    /**
     * One file to fetch. [sha1] null means the version JSON gave no hash: it is then read from
     * the repository's `.sha1` file next to the artifact before downloading (Maven publishes one
     * for every artifact), so every library is still verified.
     */
    data class FileTask(val urls: List<String>, val target: File, val sha1: String?, val size: Long)

    suspend fun fetchManifest(): VersionManifest {
        val cache = File(paths.versions, "version_manifest_v2.json")
        return try {
            val text = Http.getString(Mirrors.urlsFor(VersionManifest.URL))
            cache.parentFile?.mkdirs(); cache.writeText(text)
            LenientJson.decodeFromString(VersionManifest.serializer(), text)
        } catch (e: Exception) {
            // Offline: fall back to the last manifest we saw.
            if (cache.isFile) LenientJson.decodeFromString(VersionManifest.serializer(), cache.readText()) else throw e
        }
    }

    /**
     * Installs or repairs [versionId]. With [skipIntegrity], files that already exist are trusted
     * without hashing (Zalith "skip game integrity check"); missing files are still downloaded and verified.
     */
    suspend fun install(versionId: String, skipIntegrity: Boolean = false, listener: ProgressListener = ProgressListener { }): VersionJson {
        val jsonFile = paths.versionJson(versionId)
        // A mod-loader version (written by a loader installer) inherits a vanilla one: install
        // the parent first, then the loader's own libraries.
        if (jsonFile.isFile) {
            val local = runCatching { LenientJson.decodeFromString(VersionJson.serializer(), jsonFile.readText()) }.getOrNull()
            if (local?.inheritsFrom != null && local.inheritsFrom != versionId) {
                install(local.inheritsFrom, skipIntegrity, listener)
                listener.onProgress(InstallProgress("Checking loader libraries"))
                val tasks = libraryTasks(local) + listOfNotNull(local.downloads?.get("client")?.let { c ->
                    FileTask(Mirrors.urlsFor(c.url), paths.clientJar(versionId), c.sha1, c.size)
                })
                runTasks(tasks, listener, skipIntegrity)
                return local
            }
        }
        listener.onProgress(InstallProgress("Reading version list"))
        val version: VersionJson = run {
            val entry = runCatching { fetchManifest().versions.firstOrNull { it.id == versionId } }.getOrNull()
                ?: extraEntries().firstOrNull { it.id == versionId }
            if (entry != null && !(jsonFile.isValid(entry.sha1)) && !(skipIntegrity && jsonFile.isFile)) {
                listener.onProgress(InstallProgress("Downloading $versionId.json"))
                Http.download(Mirrors.urlsFor(entry.url), jsonFile, entry.sha1)
            }
            check(jsonFile.isFile) { "Version $versionId is not installed and could not be downloaded (are you offline?)" }
            LenientJson.decodeFromString(VersionJson.serializer(), jsonFile.readText())
        }

        val tasks = mutableListOf<FileTask>()
        version.downloads?.get("client")?.let { c ->
            tasks += FileTask(Mirrors.urlsFor(c.url), paths.clientJar(versionId), c.sha1, c.size)
        }
        tasks += libraryTasks(version)

        val assetIndex = version.assetIndex
        if (assetIndex != null) {
            val indexFile = File(paths.assets, "indexes/${assetIndex.id}.json")
            if (!indexFile.isValid(assetIndex.sha1)) {
                listener.onProgress(InstallProgress("Downloading asset index"))
                Http.download(Mirrors.urlsFor(assetIndex.url), indexFile, assetIndex.sha1)
            }
            val index = LenientJson.decodeFromString(AssetIndex.serializer(), indexFile.readText())
            index.objects.values.distinctBy { it.hash }.forEach { obj ->
                val sub = "${obj.hash.take(2)}/${obj.hash}"
                tasks += FileTask(
                    Mirrors.urlsFor("https://resources.download.minecraft.net/$sub"),
                    File(paths.assets, "objects/$sub"), obj.hash, obj.size
                )
            }
        }

        runTasks(tasks, listener, skipIntegrity)

        if (assetIndex != null) materializeLegacyAssets(assetIndex.id)
        listener.onProgress(InstallProgress("Done", tasks.size, tasks.size))
        return version
    }

    private fun localJson(versionId: String): VersionJson? = paths.versionJson(versionId).takeIf { it.isFile }
        ?.let { f -> runCatching { LenientJson.decodeFromString(VersionJson.serializer(), f.readText()) }.getOrNull() }

    /**
     * How many files [versionId] (and the version it inherits) still has to download, counted on
     * disk without network or hashing; null when its version file isn't here yet. For the
     * pre-launch checker.
     */
    fun missingFileCount(versionId: String): Int? {
        val v = localJson(versionId) ?: return null
        var missing = libraryTasks(v).count { !it.target.isFile }
        if (v.downloads?.get("client") != null && !paths.clientJar(versionId).isFile) missing++
        v.inheritsFrom?.takeIf { it != versionId }?.let { parent -> missing += missingFileCount(parent) ?: return null }
        v.assetIndex?.let { ai ->
            val indexFile = File(paths.assets, "indexes/${ai.id}.json")
            if (!indexFile.isFile) return missing + 1
            val index = runCatching { LenientJson.decodeFromString(AssetIndex.serializer(), indexFile.readText()) }.getOrNull() ?: return missing + 1
            missing += index.objects.values.distinctBy { it.hash }.count { !File(paths.assets, "objects/${it.hash.take(2)}/${it.hash}").isFile }
        }
        return missing
    }

    /** The Java major version [versionId] asks for (following inheritsFrom); null if unknown. */
    fun requiredJava(versionId: String): Int? {
        val v = localJson(versionId) ?: return null
        return v.javaVersion?.majorVersion ?: v.inheritsFrom?.takeIf { it != versionId }?.let(::requiredJava)
    }

    fun libraryTasks(version: VersionJson): List<FileTask> = version.libraries.mapNotNull { lib ->
        if (Libraries.isFiltered(lib.name) || !Libraries.rulesAllow(lib.rules)) return@mapNotNull null
        if (lib.natives != null && lib.downloads?.artifact == null) return@mapNotNull null // natives-only entry
        Libraries.replacementFor(lib.name)?.let { r ->
            return@mapNotNull FileTask(listOf(r.url), File(paths.libraries, r.path), r.sha1, r.size)
        }
        val art = lib.downloads?.artifact
        if (art != null) {
            if (art.url.isBlank()) return@mapNotNull null // provided by an installer step
            val path = art.path ?: Libraries.pathOf(lib.name)
            FileTask(Mirrors.urlsFor(art.url), File(paths.libraries, path), art.sha1, art.size)
        } else {
            val path = Libraries.pathOf(lib.name)
            val base = (lib.url?.takeIf { it.isNotBlank() } ?: "https://libraries.minecraft.net/").let { if (it.endsWith("/")) it else "$it/" }
            FileTask(Mirrors.urlsFor(base + path), File(paths.libraries, path), lib.sha1 ?: lib.checksums?.firstOrNull(), lib.size)
        }
    }.distinctBy { it.target.path }

    suspend fun runTasks(tasks: List<FileTask>, listener: ProgressListener, skipIntegrity: Boolean = false) = withContext(Dispatchers.IO) {
        val done = AtomicInteger(0)
        val bytes = AtomicLong(0)
        val total = tasks.size
        val gate = Semaphore(concurrency.coerceIn(1, 64))
        listener.onProgress(InstallProgress("Checking files", 0, total))
        coroutineScope {
            tasks.map { t ->
                async {
                    gate.withPermit {
                        val present = if (skipIntegrity) t.target.isFile && (t.size <= 0 || t.target.length() == t.size)
                            else t.target.isFile && t.target.isValid(t.sha1 ?: localSha1(t) ?: sidecarSha1(t), t.size)
                        if (!present) {
                            val hash = t.sha1 ?: sidecarSha1(t)
                            Http.download(t.urls, t.target, hash, t.size) { bytes.addAndGet(it) }
                            if (t.sha1 == null) runCatching { File(t.target.path + ".sha1").writeText(hash) }
                        }
                        val d = done.incrementAndGet()
                        if (d % 25 == 0 || d == total) listener.onProgress(InstallProgress("Downloading game files", d, total, bytes.get()))
                    }
                }
            }.awaitAll()
        }
    }

    private val sidecars = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** A hash fetched earlier and kept next to the file, so offline launches need no network. */
    private fun localSha1(t: FileTask): String? =
        runCatching { File(t.target.path + ".sha1").readText().trim().takeIf { it.length == 40 } }.getOrNull()

    /** The SHA-1 a Maven repository publishes next to an artifact (`<file>.sha1`). */
    private suspend fun sidecarSha1(t: FileTask): String = sidecars[t.target.path] ?: run {
        val text = try {
            Http.getString(t.urls.map { "$it.sha1" })
        } catch (e: Exception) {
            throw java.io.IOException("Couldn't verify ${t.target.name}: its repository publishes no SHA-1 for it (${e.message}).", e)
        }
        val hash = Regex("[0-9a-fA-F]{40}").find(text)?.value?.lowercase()
            ?: throw java.io.IOException("Couldn't verify ${t.target.name}: the published SHA-1 file is not valid.")
        sidecars[t.target.path] = hash
        hash
    }

    /** Pre-1.7 versions read assets from a virtual tree or from resources/. */
    private fun materializeLegacyAssets(indexId: String) {
        val indexFile = File(paths.assets, "indexes/$indexId.json")
        val index = LenientJson.decodeFromString(AssetIndex.serializer(), indexFile.readText())
        if (!index.virtual && !index.mapToResources) return
        val virtualRoot = File(paths.assets, "virtual/$indexId")
        index.objects.forEach { (name, obj) ->
            val src = File(paths.assets, "objects/${obj.hash.take(2)}/${obj.hash}")
            val dst = File(virtualRoot, name)
            if (!dst.isValid(obj.hash, obj.size)) { dst.parentFile?.mkdirs(); src.copyTo(dst, overwrite = true) }
        }
    }
}
