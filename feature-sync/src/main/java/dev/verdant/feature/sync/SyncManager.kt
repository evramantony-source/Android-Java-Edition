package dev.verdant.feature.sync

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.core.settings.Feature
import dev.verdant.core.settings.LauncherSettings
import dev.verdant.core.settings.SettingsRepository
import dev.verdant.core.tasks.TaskQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Backup & sync settings, kept apart from the launcher settings because they belong to this device. */
@Serializable
data class SyncConfig(
    /** content:// tree picked with the file picker, or an absolute path (CI). */
    val folder: String? = null,
    val folderLabel: String = "",
    val autoAfterSession: Boolean = false,
    val includeMods: Boolean = false,
    val includeLauncherSettings: Boolean = true,
    val keep: Int = 5,
    val deviceId: String = UUID.randomUUID().toString().replace("-", ""),
    val deviceName: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
    val lastBackupAt: Long = 0,
    val lastMessage: String = "",
)

/**
 * Backup & sync (D-119) for the app: where the folder is, backing up (by hand or after each play
 * session, as a task) and restoring. Every failure is caught and reported as a message; nothing
 * here runs on the launch path.
 */
@Singleton
class SyncManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val paths: LauncherPaths,
    private val instances: InstanceRepository,
    private val settings: SettingsRepository,
    private val tasks: TaskQueue,
) {
    private val file = File(paths.root, "sync/config.json")
    private val _config = MutableStateFlow(load())
    val config: StateFlow<SyncConfig> = _config.asStateFlow()
    /** One backup or restore at a time. */
    private val lock = Mutex()

    private fun load(): SyncConfig = runCatching { SyncEngine.json.decodeFromString(SyncConfig.serializer(), file.readText()) }.getOrNull()
        ?: SyncConfig().also { save(it) }

    private fun save(c: SyncConfig) = runCatching {
        file.parentFile?.mkdirs()
        file.writeText(SyncEngine.json.encodeToString(SyncConfig.serializer(), c))
    }

    fun update(transform: (SyncConfig) -> SyncConfig) {
        val c = transform(_config.value)
        _config.value = c
        save(c)
    }

    /** Remembers a folder picked with ACTION_OPEN_DOCUMENT_TREE, with lasting permission. */
    fun setFolder(uri: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        val label = runCatching { SafSyncFolder(context, uri).label }.getOrDefault(uri.toString())
        update { it.copy(folder = uri.toString(), folderLabel = label) }
    }

    /** For tests: a plain folder instead of a picked one. */
    fun setFolderPath(path: String) = update { it.copy(folder = path, folderLabel = path) }

    fun folder(): SyncFolder? {
        val f = _config.value.folder ?: return null
        // Everything goes into a "Verdant" folder inside the picked one, so it can be shared with other files.
        return if (f.startsWith("/")) FileSyncFolder(File(f, ROOT)) else Sub(SafSyncFolder(context, Uri.parse(f)), ROOT)
    }

    private fun engine(): SyncEngine? = folder()?.let { SyncEngine(it, instances, _config.value.deviceId, _config.value.deviceName, File(context.cacheDir, "sync")) }

    fun enabled(s: LauncherSettings) = Feature.enabled(s, Feature.BACKUP_SYNC)

    /** Backs up [ids] (all instances when empty). Returns one line per instance. */
    suspend fun backup(ids: List<String>, force: Boolean = false, progress: (String) -> Unit = {}): List<String> = lock.withLock {
        withContext(Dispatchers.IO) {
            val e = engine() ?: return@withContext listOf("Choose a backup folder first.")
            val c = _config.value
            val s = settings.current()
            val list = instances.instances.value.filter { ids.isEmpty() || it.id in ids }
            val lines = list.map { inst ->
                runCatching {
                    val r = e.backup(inst, s.game, c.includeMods, c.keep, force, progress)
                    when {
                        r.skipped -> "${inst.name}: nothing changed since the last backup"
                        else -> "${inst.name}: backed up ${r.snapshot!!.worlds.size} world(s)" + r.warnings.joinToString("") { "\n  $it" }
                    }
                }.getOrElse { "${inst.name}: backup failed (${it.message ?: it.javaClass.simpleName})" }
            }.toMutableList()
            if (c.includeLauncherSettings) runCatching {
                if (e.backupLauncherSettings(launcherJson(s), c.keep)) lines += "Launcher settings: saved"
            }.onFailure { lines += "Launcher settings: not saved (${it.message})" }
            update { it.copy(lastBackupAt = System.currentTimeMillis(), lastMessage = lines.joinToString("\n")) }
            lines
        }
    }

    /** As a task in the task list, so it runs after the screen closes. */
    fun backupInBackground(ids: List<String>, title: String) {
        tasks.run(title) { h -> backup(ids) { h.update(it, null) }.joinToString("\n") }
    }

    /** Called when the game process ends: backs that instance up if the player asked for it. Never throws. */
    suspend fun afterSession(instanceId: String) {
        runCatching {
            val c = _config.value
            if (!enabled(settings.current()) || !c.autoAfterSession || c.folder == null) return
            val name = instances.get(instanceId)?.name ?: return
            backupInBackground(listOf(instanceId), "Backing up $name")
        }
    }

    suspend fun remote(): List<RemoteInstance> = withContext(Dispatchers.IO) { engine()?.remote().orEmpty() }

    suspend fun plan(snapshot: SnapshotInfo): RestorePlan = withContext(Dispatchers.IO) { engine()!!.plan(snapshot, settings.current().game) }

    suspend fun restore(plan: RestorePlan, choices: Map<String, WorldChoice>, settingsToo: Boolean, mods: Boolean, progress: (String) -> Unit = {}): RestoreResult = lock.withLock {
        withContext(Dispatchers.IO) { engine()!!.restore(plan, choices, settingsToo, mods, settings.current().game, progress) }
    }

    /** The newest launcher settings in the folder: device name, or null when there are none. */
    suspend fun launcherSettingsFrom(): String? = withContext(Dispatchers.IO) { runCatching { engine()?.latestLauncherSettings()?.second }.getOrNull() }

    /** Applies the newest launcher settings from the folder, keeping what belongs to this device. */
    suspend fun restoreLauncherSettings(): Boolean = withContext(Dispatchers.IO) {
        val (_, _, text) = engine()?.latestLauncherSettings() ?: return@withContext false
        val remote = runCatching { SyncEngine.json.decodeFromString(LauncherSettings.serializer(), text) }.getOrNull() ?: return@withContext false
        settings.update { cur ->
            remote.copy(
                storageRoot = cur.storageRoot, defaultAccountId = cur.defaultAccountId, backgroundImage = cur.backgroundImage,
                firstRunDone = cur.firstRunDone, autoTuned = cur.autoTuned, game = remote.game.copy(ramMb = cur.game.ramMb),
            )
        }
        true
    }

    /** The launcher settings as saved to the folder: no accounts are in them (they live elsewhere). */
    private fun launcherJson(s: LauncherSettings) = SyncEngine.json.encodeToString(LauncherSettings.serializer(), s)

    /** A sub-folder of another [SyncFolder]. */
    private class Sub(private val parent: SyncFolder, private val prefix: String) : SyncFolder {
        override val label get() = parent.label
        private fun p(path: String) = if (path.isEmpty()) prefix else "$prefix/$path"
        override fun list(dir: String) = parent.list(p(dir))
        override fun read(path: String) = parent.read(p(path))
        override fun write(path: String, body: (java.io.OutputStream) -> Unit) = parent.write(p(path), body)
        override fun delete(path: String) = parent.delete(p(path))
    }

    companion object {
        const val ROOT = "Verdant backups"
    }
}
