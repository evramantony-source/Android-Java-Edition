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
        listener.onProgress(InstallProgress("Reading version list"))
        val jsonFile = paths.versionJson(versionId)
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
            val base = (lib.url ?: "https://libraries.minecraft.net/").let { if (it.endsWith("/")) it else "$it/" }
            FileTask(Mirrors.urlsFor(base + path), File(paths.libraries, path), lib.sha1, lib.size)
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
                        val present = if (skipIntegrity) t.target.isFile && (t.size <= 0 || t.target.length() == t.size) else t.target.isValid(t.sha1, t.size)
                        if (!present) {
                            Http.download(t.urls, t.target, t.sha1, t.size) { bytes.addAndGet(it) }
                        }
                        val d = done.incrementAndGet()
                        if (d % 25 == 0 || d == total) listener.onProgress(InstallProgress("Downloading game files", d, total, bytes.get()))
                    }
                }
            }.awaitAll()
        }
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
