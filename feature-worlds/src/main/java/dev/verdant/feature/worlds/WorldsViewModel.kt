package dev.verdant.feature.worlds

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.verdant.core.home.SavedSeed
import dev.verdant.core.home.SeedBook
import dev.verdant.core.home.WorldDetails
import dev.verdant.core.home.WorldMap
import dev.verdant.core.home.Worlds
import dev.verdant.core.model.Instance
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.InstanceFiles
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.core.repo.WorldInfo
import dev.verdant.core.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class Msg(@StringRes val id: Int, val args: List<Any> = emptyList(), val text: String? = null)

/** One world and the instance whose game folder holds it. */
data class WorldEntry(val instance: Instance, val gameDir: File, val info: WorldInfo) {
    val key get() = instance.id + "/" + info.folder.name
}

/** The top-down map: a picture of the explored area around the spawn point, or none yet. */
data class MapState(val loading: Boolean = true, val bitmap: Bitmap? = null)

data class WorldsUi(
    val busy: Boolean = false,
    val message: Msg? = null,
    val worlds: List<WorldEntry>? = null,
    val filter: String? = null,
    val selected: WorldEntry? = null,
    val details: WorldDetails? = null,
    val backups: List<File> = emptyList(),
    val map: MapState? = null,
)

@HiltViewModel
class WorldsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val paths: LauncherPaths,
    private val instances: InstanceRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val _ui = MutableStateFlow(WorldsUi())
    val ui: StateFlow<WorldsUi> = _ui.asStateFlow()
    val instanceList: StateFlow<List<Instance>> = instances.instances.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private var mapJob: Job? = null

    init { refresh() }

    fun dismissMessage() = _ui.update { it.copy(message = null) }
    fun setFilter(id: String?) = _ui.update { it.copy(filter = id) }

    fun refresh() = viewModelScope.launch(Dispatchers.IO) {
        val global = settings.current().game
        val list = instances.reload().flatMap { inst ->
            val dir = instances.gameDirFor(inst, global)
            runCatching { InstanceFiles.worlds(dir) }.getOrDefault(emptyList()).map { WorldEntry(inst, dir, it) }
        }
        // Instances sharing one game folder list the same world once.
        val unique = list.distinctBy { it.info.folder.canonicalPath }.sortedByDescending { it.info.lastPlayed }
        _ui.update { u -> u.copy(worlds = unique, filter = u.filter?.takeIf { f -> unique.any { it.instance.id == f } }) }
    }

    fun select(w: WorldEntry) {
        _ui.update { it.copy(selected = w, details = null, backups = emptyList(), map = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val d = runCatching { Worlds.details(w.info.folder) }.getOrNull()
            val b = Worlds.backups(backupDir(w))
            _ui.update { if (it.selected?.key == w.key) it.copy(details = d, backups = b) else it }
        }
    }

    fun closeDetails() { mapJob?.cancel(); _ui.update { it.copy(selected = null, details = null, map = null) } }

    /** Renders the 3×3 regions (1,536 blocks across) around the spawn point. */
    fun showMap() {
        val w = _ui.value.selected ?: return
        val d = _ui.value.details
        _ui.update { it.copy(map = MapState()) }
        mapJob?.cancel()
        mapJob = viewModelScope.launch(Dispatchers.Default) {
            val pic = runCatching { WorldMap.render(w.info.folder, d?.spawnX ?: 0, d?.spawnZ ?: 0) }.getOrNull()
            val bmp = pic?.let { Bitmap.createBitmap(it.pixels, it.width, it.height, Bitmap.Config.ARGB_8888) }
            _ui.update { if (it.selected?.key == w.key) it.copy(map = MapState(false, bmp)) else it }
        }
    }

    fun hideMap() { mapJob?.cancel(); _ui.update { it.copy(map = null) } }

    private fun backupDir(w: WorldEntry) = File(paths.backups, "worlds/${InstanceFiles.safeName(w.instance.id)}/${InstanceFiles.safeName(w.info.folder.name)}")

    fun backup(w: WorldEntry) = run {
        Worlds.backup(w.info.folder, backupDir(w))
        _ui.update { it.copy(backups = Worlds.backups(backupDir(w))) }
        say(Msg(R.string.worlds_backed_up, listOf(w.info.name)))
    }

    fun restore(w: WorldEntry, zip: File) = run {
        val f = Worlds.restore(zip, w.gameDir)
        say(Msg(R.string.worlds_restored, listOf(f.name)))
        reload()
    }

    fun deleteBackup(w: WorldEntry, zip: File) = run {
        zip.delete()
        _ui.update { it.copy(backups = Worlds.backups(backupDir(w))) }
    }

    fun copyTo(w: WorldEntry, target: Instance) = run {
        val dir = instances.gameDirFor(target, settings.current().game)
        if (dir.canonicalPath == w.gameDir.canonicalPath) return@run say(Msg(R.string.worlds_same_folder))
        val f = Worlds.copy(w.info.folder, dir)
        say(Msg(R.string.worlds_copied, listOf(f.name, target.name)))
        reload()
    }

    /** Zips the world for sharing; [onReady] gets the zip on the main thread. */
    fun export(w: WorldEntry, onReady: (File) -> Unit) = run {
        val dir = File(context.cacheDir, "worlds").apply { deleteRecursively(); mkdirs() }
        val zip = File(dir, InstanceFiles.safeName(w.info.name) + ".zip")
        Worlds.zip(w.info.folder, zip)
        withContext(Dispatchers.Main) { onReady(zip) }
    }

    fun importZip(uri: Uri, target: Instance) = run {
        val tmp = File(context.cacheDir, "world-import.zip")
        context.contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it) } } ?: error("open")
        try {
            val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')?.ifBlank { null } ?: "World"
            val f = InstanceFiles.importWorld(instances.gameDirFor(target, settings.current().game), tmp, name)
            say(Msg(R.string.worlds_imported, listOf(f.name, target.name)))
        } finally { tmp.delete() }
        reload()
    }

    fun saveSeed(w: WorldEntry, seed: Long) = run {
        SeedBook(File(paths.root, "home")).save(SavedSeed(text = seed.toString(), value = seed, note = w.info.name, version = w.instance.mcVersion))
        say(Msg(R.string.worlds_seed_saved))
    }

    private suspend fun reload() {
        refresh().join()
        _ui.value.selected?.let { s -> if (!s.info.folder.exists()) withContext(Dispatchers.Main) { closeDetails() } }
    }

    private fun say(m: Msg) = _ui.update { it.copy(message = m) }

    private fun run(block: suspend () -> Unit) = viewModelScope.launch(Dispatchers.IO) {
        _ui.update { it.copy(busy = true) }
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            say(Msg(R.string.worlds_failed, listOf(e.message ?: e.toString())))
        } finally { _ui.update { it.copy(busy = false) } }
    }
}
