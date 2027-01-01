package dev.verdant.feature.browse

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.content.ContentException
import dev.verdant.core.content.FavoritesStore
import dev.verdant.core.content.InstallPlan
import dev.verdant.core.content.Platform
import dev.verdant.core.content.Project
import dev.verdant.core.content.ProjectType
import dev.verdant.core.content.ProjectVersion
import dev.verdant.core.content.contentLoaders
import dev.verdant.core.model.Instance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ProjectUi(
    val project: Project? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val fix: String? = null,
    val keyProblem: Boolean = false,
    val versions: List<ProjectVersion> = emptyList(),
    val versionsLoading: Boolean = false,
    val versionsError: String? = null,
    val target: Instance? = null,
    /** Show only versions for the target's game version and loader. */
    val compatibleOnly: Boolean = true,
    val installedVersionIds: Set<String> = emptySet(),
    val installed: Boolean = false,
    val busy: Boolean = false,
    val pickTarget: ProjectVersion? = null,
    val pickTargetOpen: Boolean = false,
    val pickWorld: List<String>? = null,
    val confirm: InstallPlan? = null,
    val message: String? = null,
    val favorite: Boolean = false,
)

@HiltViewModel
class ProjectViewModel @Inject constructor(
    private val actions: ContentActions,
    private val favorites: FavoritesStore,
    saved: SavedStateHandle,
) : ViewModel() {
    private val platform = Platform.valueOf(saved.get<String>("platform") ?: Platform.MODRINTH.name)
    private val id: String = saved.get<String>("id").orEmpty()
    private val _ui = MutableStateFlow(ProjectUi(target = actions.instance(saved.get<String>("instanceId"))))
    val ui: StateFlow<ProjectUi> = _ui.asStateFlow()
    val instances get() = actions.instanceList
    val blocked get() = actions.blocked
    fun importBlocked(uris: List<android.net.Uri>) = viewModelScope.launch { actions.importBlocked(uris) }
    fun dismissBlocked() = actions.dismissBlocked()
    private var pendingVersion: ProjectVersion? = null
    private var pendingTarget: Instance? = null

    init {
        load()
        // Back from Settings with a key: try again.
        viewModelScope.launch { actions.curseForgeKeyChanges.drop(1).collect { if (actions.hasCurseForgeKey.value && _ui.value.keyProblem) load() } }
        viewModelScope.launch { actions.busy.collect { b -> _ui.update { it.copy(busy = id in b) } } }
        viewModelScope.launch { actions.changes.drop(1).collect { refreshInstalled() } }
        viewModelScope.launch { favorites.load(); favorites.items.collect { _ui.update { it.copy(favorite = favorites.isFavorite(platform, it.project?.summary?.id ?: id)) } } }
    }

    fun toggleFavorite() = viewModelScope.launch {
        val p = _ui.value.project?.summary ?: return@launch
        favorites.toggle(p)
    }

    fun load() = viewModelScope.launch {
        _ui.update { it.copy(loading = true, error = null, fix = null, keyProblem = false) }
        try {
            val p = actions.sources[platform].project(id)
            _ui.update { it.copy(project = p, loading = false, favorite = favorites.isFavorite(platform, p.summary.id)) }
            loadVersions(); refreshInstalled()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.update { it.copy(loading = false, error = e.message ?: e.toString(), fix = (e as? ContentException)?.fix, keyProblem = e is dev.verdant.core.content.CurseForgeKeyProblem) }
        }
    }

    fun loadVersions() = viewModelScope.launch {
        val s = _ui.value
        val type = s.project?.summary?.type ?: return@launch
        val t = s.target?.takeIf { s.compatibleOnly && type != ProjectType.MODPACK }
        val loaders = when {
            t == null -> emptyList()
            type == ProjectType.MOD -> t.loader.contentLoaders(t.mcVersion)
            type == ProjectType.DATAPACK -> listOf("datapack")
            else -> emptyList()
        }
        _ui.update { it.copy(versionsLoading = true, versionsError = null) }
        try {
            val v = actions.sources[platform].versions(id, t?.mcVersion, loaders)
            _ui.update { it.copy(versions = v, versionsLoading = false) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.update { it.copy(versionsLoading = false, versionsError = e.message) }
        }
    }

    private fun refreshInstalled() = viewModelScope.launch {
        val t = _ui.value.target ?: return@launch _ui.update { it.copy(installed = false, installedVersionIds = emptySet()) }
        val dir = actions.gameDir(t)
        val entries = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { dev.verdant.core.content.ContentIndex.read(dir) }
            .filter { it.platform == platform && it.projectId == id }
        _ui.update { it.copy(installed = entries.isNotEmpty(), installedVersionIds = entries.map { e -> e.versionId }.toSet()) }
    }

    fun setCompatibleOnly(v: Boolean) { _ui.update { it.copy(compatibleOnly = v) }; loadVersions() }
    fun setTarget(instanceId: String?) { _ui.update { it.copy(target = actions.instance(instanceId)) }; loadVersions(); refreshInstalled() }

    /** Installs [version] (or the best one for the target). Modpacks become a new instance. */
    fun install(version: ProjectVersion? = null) {
        val p = _ui.value.project?.summary ?: return
        if (p.type == ProjectType.MODPACK) {
            actions.installModpack(p, version, null)
            _ui.update { it.copy(message = "Installing ${p.title} as a new instance…") }
            return
        }
        val t = _ui.value.target
        if (t == null) { pendingVersion = version; _ui.update { it.copy(pickTargetOpen = true) }; return }
        installInto(t, version, null)
    }

    fun pickTarget(instanceId: String) {
        val t = actions.instance(instanceId) ?: return
        _ui.update { it.copy(pickTargetOpen = false, target = t) }
        loadVersions(); refreshInstalled()
        installInto(t, pendingVersion, null)
    }

    private fun installInto(t: Instance, version: ProjectVersion?, world: String?) = viewModelScope.launch {
        val p = _ui.value.project?.summary ?: return@launch
        if (p.type == ProjectType.DATAPACK && world == null) {
            val worlds = actions.worlds(t)
            if (worlds.isEmpty()) return@launch _ui.update { it.copy(message = "${t.name} has no worlds yet. Play once and create a world, then add data packs.") }
            pendingTarget = t; pendingVersion = version
            _ui.update { it.copy(pickWorld = worlds) }
            return@launch
        }
        try {
            val plan = actions.plan(t, p, version, world)
            if (plan.simple) actions.install(plan, p.title)
            else _ui.update { it.copy(confirm = plan) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.update { it.copy(message = listOfNotNull(e.message, (e as? ContentException)?.fix).joinToString("\n")) }
        }
    }

    fun pickWorld(w: String) {
        val t = pendingTarget ?: return
        _ui.update { it.copy(pickWorld = null) }
        installInto(t, pendingVersion, w)
    }

    fun confirmInstall() {
        val plan = _ui.value.confirm ?: return
        actions.install(plan, _ui.value.project?.summary?.title.orEmpty())
        _ui.update { it.copy(confirm = null) }
    }

    fun installAlternative(slug: String, name: String) {
        val plan = _ui.value.confirm ?: return
        actions.installAlternative(plan, slug, name)
        _ui.update { it.copy(confirm = null) }
    }

    fun dismiss() = _ui.update { it.copy(pickTargetOpen = false, pickWorld = null, confirm = null) }
    fun clearMessage() = _ui.update { it.copy(message = null) }
}
