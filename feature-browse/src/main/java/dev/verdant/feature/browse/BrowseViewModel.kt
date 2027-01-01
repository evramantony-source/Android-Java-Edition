package dev.verdant.feature.browse

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.content.Category
import dev.verdant.core.content.ContentException
import dev.verdant.core.content.CurseForgeKeyProblem
import dev.verdant.core.content.Favorite
import dev.verdant.core.content.FavoritesStore
import dev.verdant.core.content.InstallPlan
import dev.verdant.core.content.Platform
import dev.verdant.core.content.ProjectRefs
import dev.verdant.core.content.ProjectSummary
import dev.verdant.core.content.ProjectType
import dev.verdant.core.content.SearchQuery
import dev.verdant.core.content.SortOrder
import dev.verdant.core.content.contentLoaders
import dev.verdant.core.install.VersionCatalog
import dev.verdant.core.model.Instance
import dev.verdant.core.model.LoaderType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class BrowseUi(
    val platforms: List<Platform> = Platform.entries,
    /** Kinds of project the chosen platform offers. */
    val types: Set<ProjectType> = ProjectType.entries.toSet() - ProjectType.WORLD,
    val hasCurseForgeKey: Boolean = false,
    val platform: Platform = Platform.MODRINTH,
    val type: ProjectType = ProjectType.MOD,
    val query: String = "",
    val sort: SortOrder = SortOrder.RELEVANCE,
    val gameVersion: String? = null,
    val loader: String? = null,
    val categories: Set<String> = emptySet(),
    val categoryOptions: List<Category> = emptyList(),
    val versionOptions: List<String> = emptyList(),
    val hits: List<ProjectSummary> = emptyList(),
    val total: Int = 0,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val fix: String? = null,
    /** The error is about the CurseForge key: offer its settings page. */
    val keyProblem: Boolean = false,
    /** Instance content is installed into; filters follow it while [lockToTarget]. */
    val target: Instance? = null,
    val lockToTarget: Boolean = true,
    val installed: Set<String> = emptySet(),
    val busy: Set<String> = emptySet(),
    /** Asks the user to choose an instance for this project. */
    val pickTargetFor: ProjectSummary? = null,
    /** Asks for a world (data packs). */
    val pickWorldFor: Pair<ProjectSummary, List<String>>? = null,
    /** Shown when an install has dependencies or warnings. */
    val confirm: InstallPlan? = null,
    val confirmTitle: String = "",
    val message: String? = null,
    /** Lists saved favourites instead of searching. */
    val favoritesOnly: Boolean = false,
    val favorites: List<Favorite> = emptyList(),
    val idOpen: Boolean = false,
    val idBusy: Boolean = false,
    val idNotFound: Boolean = false,
    val idError: String? = null,
    /** A project found by ID, for the screen to open once. */
    val openProject: ProjectSummary? = null,
) {
    /** CurseForge is chosen but there is no key yet: the setup guide takes the place of the results. */
    val needsKey: Boolean get() = platform == Platform.CURSEFORGE && !hasCurseForgeKey && !favoritesOnly
    val effectiveVersion: String? get() = if (lockedTarget != null) lockedTarget!!.mcVersion else gameVersion
    val lockedTarget: Instance? get() = target?.takeIf { lockToTarget && type != ProjectType.MODPACK }
    val effectiveLoaders: List<String> get() = when {
        type == ProjectType.MOD && lockedTarget != null -> lockedTarget!!.loader.contentLoaders(lockedTarget!!.mcVersion)
        type in LOADER_TYPES && loader != null -> listOf(loader)
        else -> emptyList()
    }
    val canLoadMore get() = hits.size < total && !loading && !loadingMore && error == null

    companion object {
        val LOADER_TYPES = setOf(ProjectType.MOD, ProjectType.MODPACK, ProjectType.SHADER)
    }
}

/** Loader filter choices per project type (Modrinth names). */
fun loaderOptions(type: ProjectType, platform: Platform): List<Pair<String, String>> = when (type) {
    ProjectType.MOD, ProjectType.MODPACK -> listOf("fabric" to "Fabric", "quilt" to "Quilt", "forge" to "Forge", "neoforge" to "NeoForge") +
        if (platform == Platform.MODRINTH && type == ProjectType.MOD) listOf("legacy-fabric" to "Legacy Fabric") else emptyList()
    ProjectType.SHADER -> if (platform == Platform.MODRINTH) listOf("iris" to "Iris", "optifine" to "OptiFine", "canvas" to "Canvas", "vanilla" to "Vanilla") else emptyList()
    else -> emptyList()
}

@HiltViewModel
class BrowseViewModel @Inject constructor(
    private val actions: ContentActions,
    private val catalog: VersionCatalog,
    private val favoriteStore: FavoritesStore,
    saved: SavedStateHandle,
) : ViewModel() {
    private val _ui = MutableStateFlow(BrowseUi(hasCurseForgeKey = actions.hasCurseForgeKey.value))
    val ui: StateFlow<BrowseUi> = _ui.asStateFlow()
    private var searchJob: Job? = null
    val instances get() = actions.instanceList

    init {
        val target = actions.instance(saved.get<String>("instanceId"))
        val type = saved.get<String>("type")?.let { t -> ProjectType.entries.firstOrNull { it.name == t } }
            ?: if (target?.loader == LoaderType.VANILLA) ProjectType.RESOURCE_PACK else ProjectType.MOD
        // A crash fix can open Browse already searching for a missing mod.
        val query = saved.get<String>("query").orEmpty()
        _ui.update { it.copy(target = target, type = type, query = query) }
        viewModelScope.launch { actions.busy.collect { b -> _ui.update { it.copy(busy = b) } } }
        viewModelScope.launch { actions.changes.drop(1).collect { refreshInstalled() } }
        viewModelScope.launch {
            runCatching { catalog.load() }.getOrNull()?.let { c -> _ui.update { it.copy(versionOptions = c.versions.filter { v -> v.kind == VersionCatalog.Kind.RELEASE }.map { v -> v.id }) } }
        }
        viewModelScope.launch {
            favoriteStore.load()
            favoriteStore.items.collect { f -> _ui.update { it.copy(favorites = f) }; if (_ui.value.favoritesOnly) showFavorites() }
        }
        viewModelScope.launch {
            val last = runCatching { actions.lastPlatform() }.getOrDefault(Platform.MODRINTH)
            // A crash fix that searches for a missing mod must find something, key or not.
            val platform = if (query.isNotEmpty() && last == Platform.CURSEFORGE && !_ui.value.hasCurseForgeKey) Platform.MODRINTH else last
            _ui.update { it.copy(platform = platform) }
            reload()
            actions.curseForgeKeyChanges.drop(1).collect {
                _ui.update { it.copy(hasCurseForgeKey = actions.hasCurseForgeKey.value) }
                if (_ui.value.platform == Platform.CURSEFORGE) reload()
            }
        }
    }

    val blocked get() = actions.blocked
    fun importBlocked(uris: List<android.net.Uri>) = viewModelScope.launch { actions.importBlocked(uris) }
    fun dismissBlocked() = actions.dismissBlocked()

    private fun reload() { loadTypes(); loadCategories(); search(); refreshInstalled() }

    private fun loadTypes() = viewModelScope.launch {
        val p = _ui.value.platform
        val known = if (p == Platform.CURSEFORGE) ProjectType.entries.toSet() else ProjectType.entries.toSet() - ProjectType.WORLD
        setTypes(known)
        if (p != Platform.CURSEFORGE || _ui.value.needsKey) return@launch
        val offered = runCatching { actions.sources[p].types() }.getOrDefault(known)
        if (_ui.value.platform == p) setTypes(offered)
    }

    private fun setTypes(types: Set<ProjectType>) {
        _ui.update { it.copy(types = types) }
        if (_ui.value.type !in types) setType(ProjectType.MOD)
    }

    // Favourites (Zalith parity) ---------------------------------------------------------------

    /** Fresh stats for favourites, fetched when the list is opened. */
    private var fresh: Map<Pair<Platform, String>, ProjectSummary> = emptyMap()

    fun setFavoritesOnly(on: Boolean) {
        if (on == _ui.value.favoritesOnly) return
        _ui.update { it.copy(favoritesOnly = on) }
        if (on) { showFavorites(); refreshFavorites() } else search()
    }

    private fun showFavorites() {
        searchJob?.cancel()
        val s = _ui.value
        val q = s.query.trim()
        val list = s.favorites.filter { it.type == s.type && (q.isEmpty() || it.title.contains(q, ignoreCase = true)) }
            .map { f -> fresh[f.platform to f.id] ?: f.toSummary() }
        _ui.update { it.copy(hits = list, total = list.size, loading = false, loadingMore = false, error = null, fix = null, keyProblem = false) }
    }

    private fun refreshFavorites() = viewModelScope.launch {
        val found = _ui.value.favorites.groupBy { it.platform }.flatMap { (p, list) ->
            if (p !in actions.sources.available) emptyList()
            else runCatching { list.chunked(100).flatMap { c -> actions.sources[p].projects(c.map { it.id }) } }.getOrDefault(emptyList())
        }
        if (found.isEmpty()) return@launch
        fresh = found.associateBy { it.platform to it.id }
        favoriteStore.refresh(found)
        if (_ui.value.favoritesOnly) showFavorites()
    }

    // Open by ID or link (Zalith's search by ID) -----------------------------------------------

    fun openIdDialog(open: Boolean) = _ui.update { it.copy(idOpen = open, idBusy = false, idNotFound = false, idError = null) }

    fun lookup(text: String, platform: Platform) = viewModelScope.launch {
        val ref = ProjectRefs.parse(text, platform) ?: return@launch _ui.update { it.copy(idNotFound = true, idError = null) }
        _ui.update { it.copy(idBusy = true, idNotFound = false, idError = null) }
        try {
            val p = actions.resolve(ref)
            _ui.update { if (p == null) it.copy(idBusy = false, idNotFound = true) else it.copy(idBusy = false, idOpen = false, openProject = p) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.update { it.copy(idBusy = false, idError = listOfNotNull(e.message, (e as? ContentException)?.fix).joinToString("\n")) }
        }
    }

    fun projectOpened() = _ui.update { it.copy(openProject = null) }

    private fun refreshInstalled() = viewModelScope.launch {
        val s = _ui.value
        _ui.update { it.copy(installed = actions.installedIds(s.target, s.platform)) }
    }

    private fun loadCategories() = viewModelScope.launch {
        val s = _ui.value
        _ui.update { it.copy(categoryOptions = emptyList()) }
        if (s.needsKey) return@launch
        val cats = runCatching { actions.sources[s.platform].categories(s.type) }.getOrDefault(emptyList())
        if (_ui.value.platform == s.platform && _ui.value.type == s.type) _ui.update { it.copy(categoryOptions = cats) }
    }

    private fun query(s: BrowseUi, offset: Int) = SearchQuery(s.query, s.type, s.effectiveVersion, s.effectiveLoaders, s.categories.toList(), s.sort, offset, PAGE)

    fun search(debounce: Long = 0) {
        if (_ui.value.favoritesOnly) return showFavorites()
        searchJob?.cancel()
        if (_ui.value.needsKey) { _ui.update { it.copy(hits = emptyList(), total = 0, loading = false, loadingMore = false, error = null, fix = null, keyProblem = false) }; return }
        searchJob = viewModelScope.launch {
            if (debounce > 0) delay(debounce)
            _ui.update { it.copy(loading = true, error = null, fix = null, keyProblem = false) }
            val s = _ui.value
            try {
                val page = actions.sources[s.platform].search(query(s, 0))
                _ui.update { it.copy(hits = page.hits, total = page.total, loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ContentException) {
                _ui.update { it.copy(loading = false, hits = emptyList(), total = 0, error = e.message, fix = e.fix, keyProblem = e is CurseForgeKeyProblem) }
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, hits = emptyList(), total = 0, error = e.message ?: e.toString(), fix = null) }
            }
        }
    }

    fun loadMore() {
        val s = _ui.value
        if (!s.canLoadMore) return
        searchJob = viewModelScope.launch {
            _ui.update { it.copy(loadingMore = true) }
            try {
                val page = actions.sources[s.platform].search(query(s, s.hits.size))
                _ui.update { it.copy(hits = (it.hits + page.hits).distinctBy { h -> h.id }, total = if (page.hits.isEmpty()) it.hits.size else page.total, loadingMore = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(loadingMore = false, message = e.message) }
            }
        }
    }

    fun setQuery(q: String) { _ui.update { it.copy(query = q) }; search(350) }
    fun setType(t: ProjectType) {
        if (t == _ui.value.type) return
        _ui.update { it.copy(type = t, categories = emptySet(), loader = it.loader?.takeIf { l -> loaderOptions(t, it.platform).any { o -> o.first == l } }) }
        loadCategories(); search()
    }
    fun setPlatform(p: Platform) {
        if (p == _ui.value.platform) return
        _ui.update { it.copy(platform = p, categories = emptySet(), loader = it.loader?.takeIf { l -> loaderOptions(it.type, p).any { o -> o.first == l } }) }
        viewModelScope.launch { actions.rememberPlatform(p) }
        reload()
    }
    fun setSort(s: SortOrder) { _ui.update { it.copy(sort = s) }; search() }
    fun setGameVersion(v: String?) { _ui.update { it.copy(gameVersion = v) }; search() }
    fun setLoader(l: String?) { _ui.update { it.copy(loader = l) }; search() }
    fun toggleCategory(c: String) { _ui.update { it.copy(categories = if (c in it.categories) it.categories - c else it.categories + c) }; search() }
    fun clearFilters() { _ui.update { it.copy(gameVersion = null, loader = null, categories = emptySet()) }; search() }
    fun setLock(lock: Boolean) { _ui.update { it.copy(lockToTarget = lock) }; search() }
    fun setTarget(id: String?) {
        _ui.update { it.copy(target = actions.instance(id)) }
        search(); refreshInstalled()
    }

    // Install flow ---------------------------------------------------------------------------

    fun install(p: ProjectSummary) {
        if (p.type == ProjectType.MODPACK) { actions.installModpack(p, null, null); _ui.update { it.copy(message = "Installing ${p.title} as a new instance…") }; return }
        val target = _ui.value.target ?: return _ui.update { it.copy(pickTargetFor = p) }
        installInto(target, p)
    }

    fun pickTarget(instanceId: String) {
        val p = _ui.value.pickTargetFor ?: return
        val inst = actions.instance(instanceId) ?: return
        _ui.update { it.copy(pickTargetFor = null) }
        installInto(inst, p)
    }

    private fun installInto(target: Instance, p: ProjectSummary, world: String? = null) = viewModelScope.launch {
        if (p.type == ProjectType.DATAPACK && world == null) {
            val worlds = actions.worlds(target)
            if (worlds.isEmpty()) { _ui.update { it.copy(message = "${target.name} has no worlds yet. Play once and create a world, then add data packs.") }; return@launch }
            _ui.update { it.copy(pickWorldFor = p to worlds, pickTargetFor = null) }
            pendingTarget = target
            return@launch
        }
        try {
            val plan = actions.plan(target, p, null, world)
            if (plan.simple) actions.install(plan, p.title)
            else _ui.update { it.copy(confirm = plan, confirmTitle = p.title) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.update { it.copy(message = listOfNotNull(e.message, (e as? ContentException)?.fix).joinToString("\n")) }
        }
    }

    private var pendingTarget: Instance? = null

    fun pickWorld(world: String) {
        val (p, _) = _ui.value.pickWorldFor ?: return
        val t = pendingTarget ?: return
        _ui.update { it.copy(pickWorldFor = null) }
        installInto(t, p, world)
    }

    fun confirmInstall() {
        val plan = _ui.value.confirm ?: return
        actions.install(plan, _ui.value.confirmTitle)
        _ui.update { it.copy(confirm = null) }
    }

    fun installAlternative(slug: String, name: String) {
        val plan = _ui.value.confirm ?: return
        actions.installAlternative(plan, slug, name)
        _ui.update { it.copy(confirm = null) }
    }

    fun dismissDialogs() = _ui.update { it.copy(pickTargetFor = null, pickWorldFor = null, confirm = null) }
    fun clearMessage() = _ui.update { it.copy(message = null) }

    companion object { const val PAGE = 20 }
}
