package dev.verdant.core.repo

import dev.verdant.core.model.GlobalGameSettings
import dev.verdant.core.model.Instance
import dev.verdant.core.model.LoaderType
import dev.verdant.core.paths.LauncherPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.RandomAccessFile
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Instances are folders under `instances/`, each with an `instance.json` (D-008), so an
 * instance can be copied, backed up or shared as a plain folder. The list is kept in memory
 * and re-read with [reload] (for example after the game process wrote play time).
 */
@Singleton
class InstanceRepository @Inject constructor(private val paths: LauncherPaths) {
    private val mutex = Mutex()
    private val _instances = MutableStateFlow<List<Instance>>(emptyList())
    val instances: StateFlow<List<Instance>> = _instances.asStateFlow()

    suspend fun reload(): List<Instance> = mutex.withLock { withContext(Dispatchers.IO) { scan().also { _instances.value = it } } }

    fun get(id: String): Instance? = _instances.value.firstOrNull { it.id == id } ?: read(File(paths.instanceDir(id), FILE))

    suspend fun create(
        name: String,
        mcVersion: String,
        versionId: String = mcVersion,
        loader: LoaderType = LoaderType.VANILLA,
        loaderVersion: String? = null,
        /** Fixed id: reuses that folder (an existing instance there is returned as is). */
        id: String? = null,
    ): Instance = mutex.withLock {
        withContext(Dispatchers.IO) {
            val clean = name.trim().ifEmpty { mcVersion }
            if (id != null) read(File(paths.instanceDir(id), FILE))?.let { return@withContext it }
            val id = id ?: uniqueId(slug(clean))
            val inst = Instance(id = id, name = clean, mcVersion = mcVersion, versionId = versionId, loader = loader, loaderVersion = loaderVersion)
            write(inst)
            _instances.value = sort(_instances.value + inst)
            inst
        }
    }

    suspend fun update(id: String, transform: (Instance) -> Instance): Instance? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val current = read(File(paths.instanceDir(id), FILE)) ?: return@withContext null
            val next = transform(current).copy(id = id)
            write(next)
            _instances.value = sort(_instances.value.map { if (it.id == id) next else it }.let { l -> if (l.none { it.id == id }) l + next else l })
            next
        }
    }

    suspend fun rename(id: String, name: String) = update(id) { it.copy(name = name.trim().ifEmpty { it.name }) }

    suspend fun setPinned(id: String, pinned: Boolean) = update(id) { it.copy(pinned = pinned) }

    suspend fun markLaunched(id: String) = update(id) { it.copy(lastPlayed = System.currentTimeMillis()) }

    /** Copies the whole folder (worlds, mods, configs) under a new name. */
    suspend fun duplicate(id: String, newName: String): Instance? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val src = read(File(paths.instanceDir(id), FILE)) ?: return@withContext null
            val newId = uniqueId(slug(newName))
            val dst = paths.instanceDir(newId)
            paths.instanceDir(id).copyRecursively(dst, overwrite = false)
            val copy = src.copy(id = newId, name = newName.trim(), pinned = false, createdAt = System.currentTimeMillis(), lastPlayed = 0, playTimeMs = 0)
            write(copy)
            _instances.value = sort(_instances.value + copy)
            copy
        }
    }

    /** Deletes the instance folder, including its worlds. Shared versions/libraries/assets are kept. */
    suspend fun delete(id: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            paths.instanceDir(id).deleteRecursively()
            _instances.value = _instances.value.filterNot { it.id == id }
        }
    }

    /** The instance's own folder (instance.json, icon, and the game files when isolated). */
    fun folder(id: String): File = paths.instanceDir(id)

    /** Where the game runs: the instance folder when isolated, else the shared .minecraft. */
    fun gameDirFor(instance: Instance, global: GlobalGameSettings): File =
        if (instance.settings.versionIsolation ?: global.versionIsolation) paths.instanceDir(instance.id).also { it.mkdirs() } else paths.gameHome

    /**
     * Restores an instance folder that [fill] writes into an empty staging folder (which must end
     * up holding an instance.json). With [targetId] the existing instance's folder is swapped for
     * it, keeping the id; otherwise it becomes a new instance named [newName]. [adjust] changes the
     * restored instance before it is saved. Nothing changes if [fill] throws.
     */
    suspend fun restoreFolder(targetId: String?, newName: String?, adjust: (Instance) -> Instance = { it }, fill: (File) -> Unit): Instance = mutex.withLock {
        withContext(Dispatchers.IO) {
            val staging = File(paths.instances, ".restore-${System.currentTimeMillis()}")
            staging.deleteRecursively(); staging.mkdirs()
            try {
                fill(staging)
                val restored = read(File(staging, FILE)) ?: error("The backup has no instance.json.")
                val inst = if (targetId != null) {
                    val dir = paths.instanceDir(targetId)
                    val old = File(paths.instances, ".old-${System.currentTimeMillis()}")
                    if (dir.exists() && !dir.renameTo(old)) error("Couldn't move the current folder aside.")
                    if (!staging.renameTo(dir)) { old.renameTo(dir); error("Couldn't move the restored folder into place.") }
                    old.deleteRecursively()
                    val current = _instances.value.firstOrNull { it.id == targetId }
                    restored.copy(id = targetId, pinned = current?.pinned ?: restored.pinned)
                } else {
                    val name = newName?.trim()?.ifEmpty { null } ?: restored.name
                    val newId = uniqueId(slug(name))
                    if (!staging.renameTo(paths.instanceDir(newId))) error("Couldn't move the restored folder into place.")
                    restored.copy(id = newId, name = name, pinned = false, createdAt = System.currentTimeMillis())
                }.let(adjust)
                write(inst)
                _instances.value = sort(_instances.value.filterNot { it.id == inst.id } + inst)
                inst
            } finally {
                staging.deleteRecursively()
            }
        }
    }

    private fun scan(): List<Instance> =
        sort(paths.instances.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.mapNotNull { read(File(it, FILE)) }.orEmpty())

    private fun write(inst: Instance) {
        val dir = paths.instanceDir(inst.id).also { it.mkdirs() }
        val tmp = File(dir, "$FILE.tmp")
        tmp.writeText(json.encodeToString(Instance.serializer(), inst))
        if (!tmp.renameTo(File(dir, FILE))) { File(dir, FILE).writeText(tmp.readText()); tmp.delete() }
    }

    private fun uniqueId(base: String): String {
        var id = base; var n = 2
        while (paths.instanceDir(id).exists()) id = "$base-${n++}"
        return id
    }

    companion object {
        const val FILE = "instance.json"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true; coerceInputValues = true }

        fun read(file: File): Instance? =
            if (!file.isFile) null else runCatching { json.decodeFromString(Instance.serializer(), file.readText()) }.getOrNull()

        fun slug(name: String): String =
            name.lowercase().replace(Regex("[^a-z0-9._-]+"), "-").trim('-', '.').take(40).ifEmpty { "instance" }

        fun sort(list: List<Instance>) = list.sortedWith(
            compareByDescending<Instance> { it.pinned }.thenByDescending { it.lastPlayed }.thenBy { it.name.lowercase() }
        )

        /**
         * Adds play time from the game process, which has no repository. Uses a file lock so it
         * can't race with the launcher process; the launcher sees it on its next [reload].
         */
        fun addPlayTime(instanceDir: File, millis: Long) {
            val file = File(instanceDir, FILE)
            if (!file.isFile || millis <= 0) return
            RandomAccessFile(File(instanceDir, ".instance.lock"), "rw").use { raf ->
                raf.channel.lock().use {
                    val inst = read(file) ?: return
                    file.writeText(json.encodeToString(Instance.serializer(), inst.copy(playTimeMs = inst.playTimeMs + millis)))
                }
            }
        }
    }
}
