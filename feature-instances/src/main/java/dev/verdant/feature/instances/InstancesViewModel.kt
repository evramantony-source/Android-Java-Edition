package dev.verdant.feature.instances

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.launch.LaunchController
import dev.verdant.core.model.Instance
import dev.verdant.core.repo.InstanceFiles
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.core.repo.WorldInfo
import dev.verdant.core.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class SortBy { LAST_PLAYED, NAME, CREATED, PLAY_TIME, GAME_VERSION }
enum class GroupBy { NONE, LOADER, GAME_VERSION, GROUP }

data class LibraryUi(val query: String = "", val sort: SortBy = SortBy.LAST_PLAYED, val group: GroupBy = GroupBy.NONE, val grid: Boolean = true)

data class RecentWorld(val instance: Instance, val world: WorldInfo)

/** Home and Library: the instance list, play/stop and quick actions. */
@HiltViewModel
class InstancesViewModel @Inject constructor(
    private val repo: InstanceRepository,
    private val settings: SettingsRepository,
    val launcher: LaunchController,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val modpacks: dev.verdant.core.content.modpack.ModpackInstaller,
    private val tasks: dev.verdant.core.tasks.TaskQueue,
) : ViewModel() {
    val instances: StateFlow<List<Instance>> = repo.instances
    private val profilesOn = settings.settings
        .map { dev.verdant.core.settings.Feature.enabled(it, dev.verdant.core.settings.Feature.MOD_PROFILES) to it.game }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)

    /** The game folder whose mod profiles the Play long-press shows, or null when mod profiles are off. */
    fun profilesDir(i: Instance): java.io.File? = profilesOn.value?.takeIf { it.first }?.let { repo.gameDirFor(i, it.second) }
    private val _library = MutableStateFlow(LibraryUi())
    val library: StateFlow<LibraryUi> = _library.asStateFlow()
    private val _recentWorlds = MutableStateFlow<List<RecentWorld>>(emptyList())
    val recentWorlds: StateFlow<List<RecentWorld>> = _recentWorlds.asStateFlow()

    init {
        refresh()
        // The library remembers its sort, grouping and view (Zalith's *SortBy settings).
        viewModelScope.launch {
            val st = settings.current()
            _library.update {
                it.copy(
                    sort = SortBy.entries.firstOrNull { e -> e.name == st.librarySort } ?: it.sort,
                    group = GroupBy.entries.firstOrNull { e -> e.name == st.libraryGroup } ?: it.group,
                    grid = st.libraryGrid,
                )
            }
        }
    }

    /** Re-reads instance folders (play time written by the game process) and recent worlds. */
    fun refresh() = viewModelScope.launch {
        val list = repo.reload()
        launcher.refreshRunning()
        val global = settings.current().game
        _recentWorlds.value = withContext(Dispatchers.IO) {
            list.filter { it.lastPlayed > 0 }.sortedByDescending { it.lastPlayed }.take(6).flatMap { inst ->
                runCatching { InstanceFiles.worlds(repo.gameDirFor(inst, global)).take(3).map { RecentWorld(inst, it) } }.getOrDefault(emptyList())
            }.sortedByDescending { it.world.lastPlayed }.take(8)
        }
    }

    fun setQuery(q: String) = _library.update { it.copy(query = q) }
    fun setSort(s: SortBy) { _library.update { it.copy(sort = s) }; viewModelScope.launch { settings.update { it.copy(librarySort = s.name) } } }
    fun setGroup(g: GroupBy) { _library.update { it.copy(group = g) }; viewModelScope.launch { settings.update { it.copy(libraryGroup = g.name) } } }
    fun setGrid(g: Boolean) { _library.update { it.copy(grid = g) }; viewModelScope.launch { settings.update { it.copy(libraryGrid = g) } } }

    fun play(id: String) = launcher.launch(id)
    fun stop() = launcher.stopGame()
    fun cancel() = launcher.cancel()
    fun pin(i: Instance) = viewModelScope.launch { repo.setPinned(i.id, !i.pinned) }
    fun duplicate(i: Instance, name: String) = viewModelScope.launch { repo.duplicate(i.id, name) }
    fun delete(i: Instance) = viewModelScope.launch { repo.delete(i.id) }

    /**
     * Imports a modpack (.mrpack, CurseForge zip, MultiMC/Prism zip) or a launcher export as a
     * new instance. Runs as a task so it continues if the user leaves the page.
     */
    fun importPack(uri: android.net.Uri) {
        val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "modpack.zip"
        tasks.run("Importing $name") { h ->
            val tmp = java.io.File(context.cacheDir, "import/" + dev.verdant.core.repo.InstanceFiles.safeName(name)).apply { parentFile?.mkdirs() }
            try {
                h.update("Reading $name")
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    (context.contentResolver.openInputStream(uri) ?: error("Couldn't open the file.")).use { i -> tmp.outputStream().use { i.copyTo(it) } }
                }
                val r = modpacks.install(tmp) { stage, p -> h.update(stage, p) }
                if (r.manual.isEmpty()) "Created ${r.instance.name}" else "Created ${r.instance.name}; ${r.manual.size} files are still missing (see the instance's Content tab)"
            } finally {
                tmp.delete()
            }
        }
    }

    companion object {
        fun filterSortGroup(list: List<Instance>, ui: LibraryUi, other: String): List<Pair<String?, List<Instance>>> {
            val q = ui.query.trim().lowercase()
            val filtered = list.filter { q.isEmpty() || it.name.lowercase().contains(q) || it.mcVersion.contains(q) || it.loader.display.lowercase().contains(q) }
            val sorted = when (ui.sort) {
                SortBy.LAST_PLAYED -> filtered.sortedWith(compareByDescending<Instance> { it.pinned }.thenByDescending { it.lastPlayed }.thenBy { it.name.lowercase() })
                SortBy.NAME -> filtered.sortedBy { it.name.lowercase() }
                SortBy.CREATED -> filtered.sortedByDescending { it.createdAt }
                SortBy.PLAY_TIME -> filtered.sortedByDescending { it.playTimeMs }
                SortBy.GAME_VERSION -> filtered.sortedByDescending { dev.verdant.engine.versions.GameVersions.sortKey(it.mcVersion) }
            }
            return when (ui.group) {
                GroupBy.NONE -> listOf(null to sorted)
                GroupBy.LOADER -> sorted.groupBy { it.loader.display }.toList()
                GroupBy.GAME_VERSION -> sorted.groupBy { it.mcVersion }.toList().sortedByDescending { dev.verdant.engine.versions.GameVersions.sortKey(it.first) }
                GroupBy.GROUP -> sorted.groupBy { it.group?.takeIf { g -> g.isNotBlank() } ?: other }.toList()
            }
        }
    }
}
