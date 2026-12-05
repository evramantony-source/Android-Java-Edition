package dev.verdant.core.backup

import dev.verdant.core.content.modpack.Packs
import dev.verdant.core.model.GlobalGameSettings
import dev.verdant.core.model.Instance
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.InstanceRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** What a backup zip says about itself (`verdant-backup.json`). */
@Serializable
data class BackupInfo(
    val format: Int = 1,
    val instanceId: String,
    val name: String,
    val mcVersion: String,
    val loader: String,
    val createdAt: Long,
    val note: String = "",
    val includesWorlds: Boolean = true,
    /** True when the game files came from the shared game folder (version isolation off). */
    val shared: Boolean = false,
)

data class Backup(val file: File, val info: BackupInfo) {
    val size get() = file.length()
}

/**
 * Instance backups (enhancement 4): zips in `backups/<instance id>/`. A backup holds the
 * instance folder under `instance/`; when the instance plays in the shared game folder, that
 * folder's own content (worlds, mods, configs, packs; not versions, libraries or assets) goes
 * under `shared/`. Restoring replaces the instance or makes a new one, and a backup can be
 * shared as a file and restored on another device with [importFile].
 */
@Singleton
class BackupStore @Inject constructor(
    private val paths: LauncherPaths,
    private val instances: InstanceRepository,
) {
    fun dir(instanceId: String) = File(paths.backups, instanceId)

    suspend fun list(instanceId: String): List<Backup> = withContext(Dispatchers.IO) {
        dir(instanceId).listFiles { f -> f.isFile && f.name.endsWith(".zip") }.orEmpty()
            .mapNotNull { f -> readInfo(f)?.let { Backup(f, it) } }
            .sortedByDescending { it.info.createdAt }
    }

    /** Zips the instance; [progress] gets bytes written so far and the total. */
    suspend fun create(
        instance: Instance, global: GlobalGameSettings, note: String = "", includeWorlds: Boolean = true,
        progress: (Long, Long) -> Unit = { _, _ -> },
    ): Backup = withContext(Dispatchers.IO) {
        val folder = instances.folder(instance.id)
        val gameDir = instances.gameDirFor(instance, global)
        val shared = gameDir.canonicalPath != folder.canonicalPath
        val sources = buildList {
            folder.walkTopDown().onEnter { includeWorlds || !isWorlds(folder, it) }.filter { it.isFile && keep(folder, it) }
                .forEach { add("instance/" + it.relativeTo(folder).invariantSeparatorsPath to it) }
            if (shared) gameDir.walkTopDown()
                .onEnter { it == gameDir || (it.relativeTo(gameDir).invariantSeparatorsPath.substringBefore('/') !in SHARED_SKIP && (includeWorlds || !isWorlds(gameDir, it))) }
                .filter { it.isFile && keep(gameDir, it) }
                .forEach { add("shared/" + it.relativeTo(gameDir).invariantSeparatorsPath to it) }
        }
        val total = sources.sumOf { it.second.length() }.coerceAtLeast(1)
        val info = BackupInfo(
            instanceId = instance.id, name = instance.name, mcVersion = instance.mcVersion, loader = instance.loader.name,
            createdAt = System.currentTimeMillis(), note = note.trim(), includesWorlds = includeWorlds, shared = shared,
        )
        val out = dir(instance.id).also { it.mkdirs() }
        val target = freeFile(out, STAMP.format(Date(info.createdAt)))
        val part = File(out, target.name + ".part")
        try {
            var done = 0L
            ZipOutputStream(part.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(META)); zip.write(json.encodeToString(BackupInfo.serializer(), info).toByteArray()); zip.closeEntry()
                val buf = ByteArray(64 * 1024)
                for ((name, f) in sources) {
                    if (!f.isFile) continue
                    zip.putNextEntry(ZipEntry(name).apply { time = f.lastModified() })
                    f.inputStream().use { input ->
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            zip.write(buf, 0, n); done += n
                        }
                    }
                    zip.closeEntry()
                    progress(done, total)
                }
            }
            if (!part.renameTo(target)) error("Couldn't save the backup.")
        } catch (e: Throwable) {
            part.delete(); throw e
        }
        Backup(target, info)
    }

    /**
     * Restores [backup]. With [replace] the instance it came from is overwritten (its folder is
     * swapped as a whole; shared game-folder files are written over the shared folder). Otherwise
     * a new instance named [newName] is made, with version isolation on so shared files land in
     * its own folder.
     */
    suspend fun restore(backup: Backup, replace: Boolean, newName: String?, global: GlobalGameSettings): Instance {
        val zip = withContext(Dispatchers.IO) { ZipFile(backup.file) }
        return zip.use { z ->
            val targetId = backup.info.instanceId.takeIf { replace && instances.get(it) != null }
            val inst = instances.restoreFolder(
                targetId, newName ?: backup.info.name,
                adjust = { if (targetId == null && backup.info.shared) it.copy(settings = it.settings.copy(versionIsolation = true)) else it },
            ) { staging -> extract(z, "instance/", staging) }
            if (backup.info.shared) withContext(Dispatchers.IO) { extract(z, "shared/", instances.gameDirFor(inst, global)) }
            inst
        }
    }

    suspend fun delete(backup: Backup) = withContext(Dispatchers.IO) { backup.file.delete() }

    /** Copies a backup file from elsewhere (a shared file) next to the instance's backups; null if it isn't one. */
    suspend fun importFile(file: File): Backup? = withContext(Dispatchers.IO) {
        val info = readInfo(file) ?: return@withContext null
        val target = freeFile(dir(info.instanceId).also { it.mkdirs() }, STAMP.format(Date(info.createdAt)))
        file.copyTo(target)
        Backup(target, info)
    }

    private fun extract(zip: ZipFile, prefix: String, dest: File) {
        dest.mkdirs()
        for (e in zip.entries()) {
            if (e.isDirectory || !e.name.startsWith(prefix)) continue
            val out = Packs.safeChild(dest, e.name.removePrefix(prefix)) ?: error("The backup has an unsafe path: ${e.name}")
            out.parentFile?.mkdirs()
            zip.getInputStream(e).use { input -> out.outputStream().use { input.copyTo(it) } }
            if (e.time > 0) out.setLastModified(e.time)
        }
    }

    companion object {
        const val META = "verdant-backup.json"
        /** Shared-folder content that belongs to every instance, or can be downloaded again. */
        val SHARED_SKIP = setOf("versions", "libraries", "assets", "runtimes", "logs", "crash-reports", "webcache", "webcache2")
        private val STAMP get() = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun readInfo(file: File): BackupInfo? = runCatching {
            ZipFile(file).use { z -> z.getEntry(META)?.let { e -> z.getInputStream(e).use { json.decodeFromString(BackupInfo.serializer(), it.readBytes().decodeToString()) } } }
        }.getOrNull()

        private fun isWorlds(root: File, dir: File) = dir.relativeTo(root).invariantSeparatorsPath == "saves"

        /** Leaves out logs, locks and half-written files. */
        private fun keep(root: File, f: File): Boolean {
            val rel = f.relativeTo(root).invariantSeparatorsPath
            val top = rel.substringBefore('/')
            return top != "logs" && top != "crash-reports" && f.name != ".instance.lock" && !f.name.endsWith(".tmp") && !f.name.endsWith(".part")
        }

        private fun freeFile(dir: File, base: String): File {
            var f = File(dir, "$base.zip"); var i = 2
            while (f.exists()) f = File(dir, "$base-${i++}.zip")
            return f
        }
    }
}
