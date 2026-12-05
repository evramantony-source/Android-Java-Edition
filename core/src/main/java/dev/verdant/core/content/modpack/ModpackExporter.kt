package dev.verdant.core.content.modpack

import dev.verdant.core.content.ContentException
import dev.verdant.core.content.ContentIndex
import dev.verdant.core.content.IndexEntry
import dev.verdant.core.content.Platform
import dev.verdant.core.install.LenientJson
import dev.verdant.core.install.loader.ForgeLikeProvider
import dev.verdant.core.model.Instance
import dev.verdant.core.model.LoaderType
import dev.verdant.core.repo.InstanceRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Exports an instance as a Modrinth .mrpack, a CurseForge pack, a MultiMC/Prism instance or a full launcher zip. */
object ModpackExporter {
    /** Folders and files never exported: launcher bookkeeping, logs and caches. */
    private val SKIP_TOP = setOf(
        "logs", "crash-reports", ".verdant", "natives", ".fabric", ".mixin.out", ".cache", "debug",
        InstanceRepository.FILE, "${InstanceRepository.FILE}.tmp", ".instance.lock", "usercache.json", "usernamecache.json",
    )

    data class Options(val includeWorlds: Boolean = false, val includeScreenshots: Boolean = false)

    fun exportedFiles(gameDir: File, opt: Options): List<File> = gameDir.walkTopDown().onEnter { dir ->
        val top = dir.relativeTo(gameDir).invariantSeparatorsPath.substringBefore('/')
        dir == gameDir || (top !in SKIP_TOP && (opt.includeWorlds || top != "saves") && (opt.includeScreenshots || top != "screenshots"))
    }.filter { f ->
        f.isFile && f.relativeTo(gameDir).invariantSeparatorsPath.let { rel -> rel.substringBefore('/') !in SKIP_TOP && !rel.endsWith(".part") && rel != "icon.png" }
    }.toList()

    /**
     * Writes a Modrinth pack. Files installed from Modrinth (and still unchanged) are listed as
     * downloads; everything else goes into overrides/.
     */
    suspend fun exportMrpack(instance: Instance, gameDir: File, out: OutputStream, version: String, summary: String?, opt: Options) = withContext(Dispatchers.IO) {
        val loaderKey = when (instance.loader) {
            LoaderType.VANILLA -> null
            LoaderType.FABRIC -> "fabric-loader"
            LoaderType.QUILT -> "quilt-loader"
            LoaderType.FORGE -> "forge"
            LoaderType.NEOFORGE -> "neoforge"
            else -> throw ContentException("Modrinth packs can't describe ${instance.loader.display}.", "Export as a launcher zip instead.")
        }
        val loaderVersion = instance.loaderVersion?.let { if (instance.loader == LoaderType.FORGE) ForgeLikeProvider.shortForge(it, instance.mcVersion) else it }
        val index = ContentIndex.read(gameDir).filter { e ->
            val f = e.file(gameDir)
            val host = e.url?.let { runCatching { java.net.URI(it).host }.getOrNull() }
            // Only unchanged files can be listed as downloads.
            f.isFile && host in Packs.MRPACK_HOSTS && e.sha1 != null && hash(f, "SHA-1").equals(e.sha1, ignoreCase = true)
        }.associateBy { it.file(gameDir).canonicalPath }
        val all = exportedFiles(gameDir, opt)
        ZipOutputStream(out).use { zip ->
            val json = buildJsonObject {
                put("formatVersion", 1)
                put("game", "minecraft")
                put("versionId", version)
                put("name", instance.name)
                summary?.takeIf { it.isNotBlank() }?.let { put("summary", it) }
                put("files", buildJsonArray {
                    all.mapNotNull { index[it.canonicalPath]?.let { e -> it to e } }.forEach { (f, e) ->
                        add(buildJsonObject {
                            put("path", f.relativeTo(gameDir).invariantSeparatorsPath)
                            putJsonObject("hashes") { put("sha1", hash(f, "SHA-1")); put("sha512", hash(f, "SHA-512")) }
                            putJsonObject("env") { put("client", "required"); put("server", "required") }
                            put("downloads", buildJsonArray { add(JsonPrimitive(e.url)) })
                            put("fileSize", f.length())
                        })
                    }
                })
                putJsonObject("dependencies") {
                    put("minecraft", instance.mcVersion)
                    if (loaderKey != null && loaderVersion != null) put(loaderKey, loaderVersion)
                }
            }
            zip.putNextEntry(ZipEntry(Packs.MR_INDEX)); zip.write(json.toString().toByteArray()); zip.closeEntry()
            all.filter { it.canonicalPath !in index }.forEach { f -> add(zip, "overrides/" + f.relativeTo(gameDir).invariantSeparatorsPath, f) }
        }
    }

    /**
     * Writes a CurseForge pack (`manifest.json` + overrides). Files installed from CurseForge and
     * still unchanged are listed by project and file ID; everything else goes into overrides/.
     */
    suspend fun exportCurseForge(instance: Instance, gameDir: File, out: OutputStream, version: String, author: String, opt: Options) = withContext(Dispatchers.IO) {
        val loaderId = curseForgeLoaderId(instance)
        val index = unchanged(gameDir) { e -> e.platform == Platform.CURSEFORGE && e.projectId.toLongOrNull() != null && e.versionId.toLongOrNull() != null }
        val all = exportedFiles(gameDir, opt)
        ZipOutputStream(out).use { zip ->
            val json = buildJsonObject {
                putJsonObject("minecraft") {
                    put("version", instance.mcVersion)
                    put("modLoaders", buildJsonArray {
                        if (loaderId != null) add(buildJsonObject { put("id", loaderId); put("primary", true) })
                    })
                }
                put("manifestType", "minecraftModpack")
                put("manifestVersion", 1)
                put("name", instance.name)
                put("version", version)
                put("author", author)
                put("files", buildJsonArray {
                    all.mapNotNull { index[it.canonicalPath] }.forEach { e ->
                        add(buildJsonObject { put("projectID", e.projectId.toLong()); put("fileID", e.versionId.toLong()); put("required", true) })
                    }
                })
                put("overrides", "overrides")
            }
            zip.putNextEntry(ZipEntry(Packs.CF_MANIFEST)); zip.write(json.toString().toByteArray()); zip.closeEntry()
            all.filter { it.canonicalPath !in index }.forEach { f -> add(zip, "overrides/" + f.relativeTo(gameDir).invariantSeparatorsPath, f) }
        }
    }

    /** Writes a MultiMC / Prism Launcher instance: `instance.cfg`, `mmc-pack.json` and `.minecraft/`. */
    suspend fun exportMultiMc(instance: Instance, gameDir: File, out: OutputStream, opt: Options) = withContext(Dispatchers.IO) {
        val root = instance.name.replace(Regex("[^A-Za-z0-9 ._-]"), "_").trim().trim('.').ifBlank { "instance" } + "/"
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(root + "instance.cfg"))
            zip.write("InstanceType=OneSix\nname=${instance.name.replace('\n', ' ')}\n".toByteArray()); zip.closeEntry()
            zip.putNextEntry(ZipEntry(root + "mmc-pack.json"))
            zip.write(multiMcPack(instance).toByteArray()); zip.closeEntry()
            exportedFiles(gameDir, opt).forEach { f -> add(zip, root + ".minecraft/" + f.relativeTo(gameDir).invariantSeparatorsPath, f) }
        }
    }

    /** CurseForge's loader id, e.g. "forge-47.2.0"; null for vanilla. */
    fun curseForgeLoaderId(instance: Instance): String? {
        val v = instance.loaderVersion
        return when (instance.loader) {
            LoaderType.VANILLA -> null
            LoaderType.FORGE -> "forge-" + ForgeLikeProvider.shortForge(v ?: missing(instance), instance.mcVersion)
            LoaderType.NEOFORGE -> "neoforge-" + (v ?: missing(instance))
            LoaderType.FABRIC -> "fabric-" + (v ?: missing(instance))
            LoaderType.QUILT -> "quilt-" + (v ?: missing(instance))
            else -> throw ContentException("CurseForge packs can't describe ${instance.loader.display}.", "Export as a launcher zip instead.")
        }
    }

    /** The `mmc-pack.json` MultiMC and Prism read: the game and its loader as components. */
    fun multiMcPack(instance: Instance): String {
        val v = instance.loaderVersion
        fun comp(uid: String, version: String) = buildJsonObject { put("uid", uid); put("version", version) }
        val comps = buildJsonArray {
            add(buildJsonObject { put("uid", "net.minecraft"); put("version", instance.mcVersion); put("important", true) })
            when (instance.loader) {
                LoaderType.VANILLA -> Unit
                LoaderType.FORGE -> add(comp("net.minecraftforge", ForgeLikeProvider.shortForge(v ?: missing(instance), instance.mcVersion)))
                LoaderType.NEOFORGE -> add(comp("net.neoforged", v ?: missing(instance)))
                LoaderType.FABRIC -> { add(comp("net.fabricmc.intermediary", instance.mcVersion)); add(comp("net.fabricmc.fabric-loader", v ?: missing(instance))) }
                LoaderType.LEGACY_FABRIC -> { add(comp("net.legacyfabric.intermediary", instance.mcVersion)); add(comp("net.fabricmc.fabric-loader", v ?: missing(instance))) }
                LoaderType.QUILT -> { add(comp("net.fabricmc.intermediary", instance.mcVersion)); add(comp("org.quiltmc.quilt-loader", v ?: missing(instance))) }
                else -> throw ContentException("MultiMC instances can't describe ${instance.loader.display}.", "Export as a launcher zip instead.")
            }
        }
        return buildJsonObject { put("formatVersion", 1); put("components", comps) }.toString()
    }

    private fun missing(instance: Instance): Nothing =
        throw ContentException("The ${instance.loader.display} version isn't installed yet.", "Press Play once so the loader installs, then export.")

    /** Index entries matching [keep] whose file is still the one that was downloaded, by canonical path. */
    private fun unchanged(gameDir: File, keep: (IndexEntry) -> Boolean): Map<String, IndexEntry> = ContentIndex.read(gameDir).filter { e ->
        val f = e.file(gameDir)
        keep(e) && f.isFile && e.sha1 != null && hash(f, "SHA-1").equals(e.sha1, ignoreCase = true)
    }.associateBy { it.file(gameDir).canonicalPath }

    /** Writes the instance settings and its whole game folder; imported back as a new instance. */
    suspend fun exportZip(instance: Instance, gameDir: File, out: OutputStream, opt: Options) = withContext(Dispatchers.IO) {
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(Packs.VERDANT_INSTANCE))
            zip.write(LenientJson.encodeToString(Instance.serializer(), instance.copy(iconPath = null, playTimeMs = 0, lastPlayed = 0)).toByteArray())
            zip.closeEntry()
            exportedFiles(gameDir, opt).forEach { f -> add(zip, "game/" + f.relativeTo(gameDir).invariantSeparatorsPath, f) }
            ContentIndex.read(gameDir).takeIf { it.isNotEmpty() }?.let {
                val idx = File(gameDir, ".verdant/content.json")
                if (idx.isFile) add(zip, "game/.verdant/content.json", idx)
            }
        }
    }

    private fun add(zip: ZipOutputStream, name: String, f: File) {
        zip.putNextEntry(ZipEntry(name).apply { time = f.lastModified() })
        f.inputStream().use { it.copyTo(zip) }
        zip.closeEntry()
    }

    private fun hash(f: File, algo: String): String {
        val md = MessageDigest.getInstance(algo)
        f.inputStream().use { input -> val buf = ByteArray(64 * 1024); while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
