package dev.verdant.launcher.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.feature.accounts.AccountsScreen
import dev.verdant.feature.browse.BrowseScreen
import dev.verdant.feature.controls.ControlsScreen
import dev.verdant.feature.browse.ProjectScreen
import dev.verdant.feature.diagnostics.CrashScreen
import dev.verdant.feature.instances.CreateInstanceSheet
import dev.verdant.feature.instances.HomeScreen
import dev.verdant.feature.instances.InstanceScreen
import dev.verdant.feature.instances.LibraryScreen
import dev.verdant.core.settings.Feature
import dev.verdant.feature.skins.SkinStudioScreen
import dev.verdant.feature.skinsearch.SkinSearchScreen
import dev.verdant.feature.capes.CapeStudioScreen
import dev.verdant.feature.resourcepacks.PackCreatorScreen
import dev.verdant.feature.worlds.WorldsScreen
import dev.verdant.feature.seeds.SeedsScreen
import dev.verdant.feature.servers.ServersScreen
import dev.verdant.feature.screenshots.ScreenshotsScreen
import dev.verdant.feature.stats.StatsScreen
import dev.verdant.feature.news.NewsScreen
import dev.verdant.feature.widgets.WidgetsScreen
import dev.verdant.core.launch.QuickJoin
import dev.verdant.feature.settings.AboutScreen
import dev.verdant.feature.settings.SettingsScreen
import dev.verdant.launcher.BuildConfig
import dev.verdant.launcher.R
import dev.verdant.launcher.debug.DebugLaunchScreen
import dev.verdant.ui.components.Icons
import kotlinx.serialization.Serializable

@Serializable object HomeRoute
@Serializable object LibraryRoute
@Serializable object BrowseRoute
@Serializable object CurseForgeKeyRoute
@Serializable object AccountsRoute
@Serializable object SettingsRoute
@Serializable object StudioRoute
@Serializable data class SkinStudioRoute(val skinId: String? = null)
@Serializable object SkinSearchRoute
@Serializable object CapeStudioRoute
@Serializable object PackCreatorRoute
@Serializable object WorldsRoute
@Serializable object SeedsRoute
@Serializable object ServersRoute
@Serializable object ScreenshotsRoute
@Serializable object StatsRoute
@Serializable object NewsRoute
@Serializable object WidgetsRoute
@Serializable object EngineTestRoute
@Serializable data class InstanceRoute(val id: String)
@Serializable data class ServerRoute(val instanceId: String)
@Serializable data class InstanceBrowseRoute(val instanceId: String, val type: String, val query: String = "")
@Serializable data class ProjectRoute(val platform: String, val id: String, val instanceId: String? = null)
@Serializable data class CrashRoute(val code: Int, val signal: Boolean, val gameDir: String? = null, val instanceId: String? = null)

private val TOP = listOf(
    TopDestination(HomeRoute, R.string.nav_home, Icons.Home),
    TopDestination(LibraryRoute, R.string.nav_library, Icons.Library),
    TopDestination(BrowseRoute, R.string.nav_browse, Icons.Browse),
    TopDestination(StudioRoute, R.string.nav_studio, Icons.Palette),
    TopDestination(AccountsRoute, R.string.nav_accounts, Icons.Person),
    TopDestination(SettingsRoute, R.string.nav_settings, Icons.Settings),
)

@Composable
fun VerdantNavHost(vm: MainViewModel, crash: CrashRoute?, onCrashShown: () -> Unit, shortcut: String? = null, onShortcutHandled: () -> Unit = {}, skin: String? = null, onSkinHandled: () -> Unit = {}) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val dest = entry?.destination
    val selected = TOP.firstOrNull { t -> dest?.hasRoute(t.route::class) == true }?.route
    val chrome = dest?.let { !it.hasRoute(CrashRoute::class) && !it.hasRoute(EngineTestRoute::class) } ?: true
    var creating by rememberSaveable { mutableStateOf(false) }
    var createVersion by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(crash) { if (crash != null) { nav.navigate(crash); onCrashShown() } }

    fun top(route: Any) = nav.navigate(route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
    fun open(id: String) = nav.navigate(InstanceRoute(id)) { launchSingleTop = true }

    // A home-screen shortcut: open the instance and start it, unless a game is already running.
    val missing = androidx.compose.ui.res.stringResource(dev.verdant.launcher.R.string.shortcut_missing)
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(shortcut) {
        val id = shortcut ?: return@LaunchedEffect
        onShortcutHandled()
        if (!vm.instanceExists(id)) { android.widget.Toast.makeText(context, missing, android.widget.Toast.LENGTH_LONG).show(); return@LaunchedEffect }
        open(id)
        if (vm.launcher.running.value == null) vm.launcher.launch(id)
    }
    // The skin-of-the-day widget: open that skin in Skin Studio.
    LaunchedEffect(skin) { val id = skin ?: return@LaunchedEffect; onSkinHandled(); nav.navigate(SkinStudioRoute(id)) }
    // Hub tools that start a game: open the instance and start it (into a world or server when asked).
    fun play(id: String, join: QuickJoin?) { open(id); if (vm.launcher.running.value == null) vm.launcher.launch(id, join = join) }
    fun curseForgeKey() = nav.navigate(CurseForgeKeyRoute) { launchSingleTop = true }
    fun project(platform: String, id: String, instanceId: String?) = nav.navigate(ProjectRoute(platform, id, instanceId))

    AppShell(vm, TOP, selected, ::top, ::open, onManageAccounts = { top(AccountsRoute) }, showChrome = chrome) { modifier ->
        NavHost(nav, startDestination = HomeRoute, modifier = modifier) {
            composable<HomeRoute> { HomeScreen(onOpen = ::open, onCreate = { creating = true }, onLibrary = { top(LibraryRoute) }) }
            composable<LibraryRoute> { LibraryScreen(onOpen = ::open, onCreate = { creating = true }) }
            composable<BrowseRoute> { BrowseScreen(onOpenProject = ::project, onCurseForgeKey = ::curseForgeKey) }
            composable<InstanceBrowseRoute> { BrowseScreen(onOpenProject = ::project, onBack = { nav.popBackStack() }, onCurseForgeKey = ::curseForgeKey) }
            composable<ProjectRoute> { ProjectScreen(onBack = { nav.popBackStack() }, onCurseForgeKey = ::curseForgeKey) }
            composable<CurseForgeKeyRoute> { dev.verdant.feature.settings.CurseForgeScreen(onBack = { nav.popBackStack() }) }
            composable<AccountsRoute> { AccountsScreen() }
            composable<StudioRoute> {
                val s by vm.settings.collectAsStateWithLifecycle()
                StudioHub(s, listOf(
                    StudioTool(Feature.SKINS, R.string.hub_skins, R.string.hub_skins_sum, Icons.Face) { nav.navigate(SkinStudioRoute()) },
                    StudioTool(Feature.SKIN_SEARCH, R.string.hub_search, R.string.hub_search_sum, Icons.Search) { nav.navigate(SkinSearchRoute) },
                    StudioTool(Feature.CAPES, R.string.hub_capes, R.string.hub_capes_sum, Icons.Palette) { nav.navigate(CapeStudioRoute) },
                    StudioTool(Feature.RESOURCE_PACKS, R.string.hub_packs, R.string.hub_packs_sum, Icons.ResourcePacks) { nav.navigate(PackCreatorRoute) },
                    StudioTool(Feature.WORLDS, R.string.hub_worlds, R.string.hub_worlds_sum, Icons.Worlds, play = true) { nav.navigate(WorldsRoute) },
                    StudioTool(Feature.SEEDS, R.string.hub_seeds, R.string.hub_seeds_sum, Icons.Layers, play = true) { nav.navigate(SeedsRoute) },
                    StudioTool(Feature.SERVERS, R.string.hub_servers, R.string.hub_servers_sum, Icons.Servers, play = true) { nav.navigate(ServersRoute) },
                    StudioTool(Feature.SCREENSHOTS, R.string.hub_shots, R.string.hub_shots_sum, Icons.Screenshot, play = true) { nav.navigate(ScreenshotsRoute) },
                    StudioTool(Feature.STATS, R.string.hub_stats, R.string.hub_stats_sum, Icons.Time, play = true) { nav.navigate(StatsRoute) },
                    StudioTool(Feature.NEWS, R.string.hub_news, R.string.hub_news_sum, Icons.Info, play = true) { nav.navigate(NewsRoute) },
                    StudioTool(Feature.WIDGETS, R.string.hub_widgets, R.string.hub_widgets_sum, Icons.AddHome, play = true) { nav.navigate(WidgetsRoute) },
                ))
            }
            composable<SkinStudioRoute> {
                val s by vm.settings.collectAsStateWithLifecycle()
                FeatureGate(s, Feature.SKINS) { SkinStudioScreen(onBack = { nav.popBackStack() }) }
            }
            composable<SkinSearchRoute> {
                val s by vm.settings.collectAsStateWithLifecycle()
                FeatureGate(s, Feature.SKIN_SEARCH) { SkinSearchScreen(onBack = { nav.popBackStack() }, onOpenInStudio = { id -> nav.navigate(SkinStudioRoute(id)) }) }
            }
            composable<CapeStudioRoute> {
                val s by vm.settings.collectAsStateWithLifecycle()
                FeatureGate(s, Feature.CAPES) { CapeStudioScreen(onBack = { nav.popBackStack() }) }
            }
            composable<PackCreatorRoute> {
                val s by vm.settings.collectAsStateWithLifecycle()
                FeatureGate(s, Feature.RESOURCE_PACKS) {
                    // "Test in game": open the test instance and start it, as a home-screen shortcut does.
                    PackCreatorScreen(onBack = { nav.popBackStack() }, onPlay = { id -> open(id); if (vm.launcher.running.value == null) vm.launcher.launch(id) })
                }
            }
            composable<WorldsRoute> { Gated(vm, Feature.WORLDS) { WorldsScreen(onBack = { nav.popBackStack() }, onPlay = ::play) } }
            composable<SeedsRoute> { Gated(vm, Feature.SEEDS) { SeedsScreen(onBack = { nav.popBackStack() }, onPlay = ::play) } }
            composable<ServersRoute> { Gated(vm, Feature.SERVERS) { ServersScreen(onBack = { nav.popBackStack() }, onPlay = ::play) } }
            composable<ScreenshotsRoute> { Gated(vm, Feature.SCREENSHOTS) { ScreenshotsScreen(onBack = { nav.popBackStack() }) } }
            composable<StatsRoute> { Gated(vm, Feature.STATS) { StatsScreen(onBack = { nav.popBackStack() }, onOpenInstance = ::open) } }
            composable<NewsRoute> { Gated(vm, Feature.NEWS) { NewsScreen(onBack = { nav.popBackStack() }, onCreateInstance = { v -> createVersion = v; creating = true }) } }
            composable<WidgetsRoute> { Gated(vm, Feature.WIDGETS) { WidgetsScreen(onBack = { nav.popBackStack() }) } }
            composable<SettingsRoute> {
                SettingsScreen(
                    about = { back -> AboutScreen(BuildConfig.APP_NAME, BuildConfig.VERSION_NAME, BuildConfig.GIT_SHA, back) },
                    controls = { back -> ControlsScreen(onBack = back) },
                    controller = { back -> dev.verdant.feature.gamepad.ControllerScreen(onBack = back) },
                    sync = { back -> dev.verdant.feature.sync.SyncScreen(onBack = back) },
                    onEngineTest = { nav.navigate(EngineTestRoute) },
                )
            }
            composable<EngineTestRoute> { DebugLaunchScreen() }
            composable<InstanceRoute> { InstanceScreen(onBack = { nav.popBackStack() }, onOpen = ::open, onBrowse = { id, type -> nav.navigate(InstanceBrowseRoute(id, type)) }, onFindMod = { id, q -> nav.navigate(InstanceBrowseRoute(id, "MOD", q)) }, onHostServer = { id -> nav.navigate(ServerRoute(id)) }) }
            composable<ServerRoute> { e -> dev.verdant.feature.server.ServerScreen(e.toRoute<ServerRoute>().instanceId, onBack = { nav.popBackStack() }) }
            composable<CrashRoute> { e ->
                val r = e.toRoute<CrashRoute>()
                CrashScreen(
                    r.code, r.signal, r.gameDir,
                    onRestart = r.instanceId?.let { id -> { nav.popBackStack(); vm.launcher.launch(id); open(id) } },
                    onClose = { if (!nav.popBackStack()) top(HomeRoute) },
                    onFindMod = { id, q -> nav.navigate(InstanceBrowseRoute(id, "MOD", q)) },
                    onFixed = { r.instanceId?.let { id -> nav.popBackStack(); open(id) } },
                )
            }
        }
    }
    if (creating) CreateInstanceSheet(onDismiss = { creating = false; createVersion = null }, onCreated = { id -> creating = false; createVersion = null; open(id) }, version = createVersion)
    val settings by vm.settings.collectAsStateWithLifecycle()
    if (settings?.firstRunDone == false) WelcomeScreen(
        onAddAccount = { vm.finishWelcome(); top(AccountsRoute) },
        onSkip = { vm.finishWelcome() },
    )
}

@Composable
private fun Gated(vm: MainViewModel, feature: Feature, content: @Composable () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    FeatureGate(s, feature, content)
}

@Suppress("unused")
private fun NavHostController.isTop() = currentDestination?.let { d -> TOP.any { d.hasRoute(it.route::class) } } == true
