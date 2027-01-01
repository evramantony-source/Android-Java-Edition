package dev.verdant.launcher.launch

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Process
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.verdant.core.auth.LoginException
import dev.verdant.core.install.VanillaInstaller
import dev.verdant.core.launch.LaunchController
import dev.verdant.core.launch.LaunchState
import dev.verdant.core.launch.CheckInput
import dev.verdant.core.launch.LaunchFix
import dev.verdant.core.launch.ModJar
import dev.verdant.core.launch.PreLaunchChecker
import kotlinx.coroutines.withContext
import dev.verdant.core.model.Account
import dev.verdant.core.net.Mirrors
import dev.verdant.core.net.NetworkException
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.AccountRepository
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.core.settings.SettingsRepository
import dev.verdant.core.tasks.TaskQueue
import dev.verdant.engine.api.LaunchEngine
import dev.verdant.engine.api.LaunchRequest
import dev.verdant.engine.api.PrepareResult
import dev.verdant.launcher.game.GameActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one path from "Play" to a running game: account check, install/verify, engine prepare,
 * then the game process. Screens observe [state] and [running].
 */
@Singleton
class LaunchCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val accounts: AccountRepository,
    private val instances: InstanceRepository,
    private val installer: VanillaInstaller,
    private val gameInstaller: dev.verdant.core.install.GameInstaller,
    private val engine: LaunchEngine,
    private val paths: LauncherPaths,
    private val tasks: TaskQueue,
    private val runtimes: dev.verdant.engine.api.RuntimeManager,
    private val renderers: dev.verdant.engine.api.RendererCatalog,
    private val compat: dev.verdant.core.compat.CompatStore,
    private val modFixer: dev.verdant.feature.modadvice.ModFixer,
    private val sync: dev.verdant.feature.sync.SyncManager,
    private val packFiles: dev.verdant.core.content.modpack.PackFiles,
    private val sources: dev.verdant.core.content.ContentSources,
) : LaunchController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow<LaunchState>(LaunchState.Idle)
    override val state: StateFlow<LaunchState> = _state.asStateFlow()
    private val _running = MutableStateFlow<String?>(null)
    override val running: StateFlow<String?> = _running.asStateFlow()
    private var job: Job? = null
    /** Set by the Repair fix: the next launch hashes every file even if integrity checks are skipped. */
    @Volatile private var verifyNext = false
    private var watcher: Job? = null

    /** A quick-join asked for with the last launch, kept so a pre-launch fix's relaunch still joins. */
    @Volatile private var lastJoin: Pair<String, dev.verdant.core.launch.QuickJoin>? = null

    override fun launch(instanceId: String, accountId: String?, skipChecks: Boolean, join: dev.verdant.core.launch.QuickJoin?) {
        if (_state.value is LaunchState.Working) return
        // "Play anyway" after the pre-launch checks keeps the quick-join the first press asked for.
        val effective = join ?: lastJoin?.takeIf { skipChecks && it.first == instanceId }?.second
        lastJoin = effective?.let { instanceId to it }
        refreshRunning()
        if (_running.value != null) {
            _state.value = LaunchState.Failed(instanceId, "A game is already running.", "Stop it from the top bar first; only one game can run at a time.")
            return
        }
        val name = instances.get(instanceId)?.name ?: instanceId
        val task = tasks.start("Launching $name") { cancel() }
        job = scope.launch {
            runLaunch(instanceId, accountId, task, skipChecks, effective)
            when (val s = _state.value) {
                is LaunchState.Started -> task.done("Game started")
                is LaunchState.Failed -> task.fail(s.reason)
                is LaunchState.NeedsAttention -> task.done("Waiting for you: ${s.issues.size} thing(s) to check")
                else -> task.cancelled()
            }
        }
    }

    override fun applyFix(instanceId: String, accountId: String?, fix: LaunchFix) {
        if (_state.value is LaunchState.Working) return
        _state.value = LaunchState.Idle
        scope.launch {
            val inst = instances.get(instanceId) ?: return@launch
            when (fix) {
                is LaunchFix.SetMemory -> instances.update(instanceId) { it.copy(settings = it.settings.copy(ramMb = fix.mb)) }
                LaunchFix.AutomaticJava -> instances.update(instanceId) { it.copy(settings = it.settings.copy(javaRuntime = "")) }
                is LaunchFix.UseRenderer -> instances.update(instanceId) { it.copy(settings = it.settings.copy(renderer = fix.id)) }
                is LaunchFix.DisableMods -> {
                    val mods = File(instances.gameDirFor(inst, settings.current().game), "mods")
                    fix.files.forEach { name ->
                        val f = File(mods, name)
                        // Only plain names inside mods/ (they come from the checker, but stay careful).
                        if (!name.contains('/') && !name.contains('\\') && f.isFile) f.renameTo(File(mods, name + dev.verdant.core.repo.DISABLED))
                    }
                }
                is LaunchFix.DisableModIds -> {
                    val mods = File(instances.gameDirFor(inst, settings.current().game), "mods")
                    mods.listFiles { f -> f.isFile && f.name.endsWith(".jar") }.orEmpty()
                        .filter { f -> dev.verdant.core.repo.ModMetadata.read(f)?.id in fix.ids }
                        .forEach { f -> f.renameTo(File(mods, f.name + dev.verdant.core.repo.DISABLED)) }
                }
                LaunchFix.DisableShaders -> ShaderSwitch.off(instances.gameDirFor(inst, settings.current().game))
                LaunchFix.Repair -> verifyNext = true
                is LaunchFix.GetPackFiles -> {
                    _state.value = LaunchState.Working(instanceId, "Getting the pack's files from CurseForge", null)
                    val failed = try {
                        packFiles.fetch(instances.gameDirFor(inst, settings.current().game)) { text, p -> _state.value = LaunchState.Working(instanceId, text, p) }
                        null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        e.message ?: e.javaClass.simpleName
                    }
                    _state.value = LaunchState.Idle
                    if (failed != null) return@launch fail(instanceId, failed, "Press Play to try the remaining files again.")
                }
                is LaunchFix.UpdateLoader -> {
                    _state.value = LaunchState.Working(instanceId, "Updating ${inst.loader.display}", null)
                    val target = fix.version ?: runCatching { gameInstaller.loaderVersions(inst.loader, inst.mcVersion).firstOrNull { it.suggested }?.version }.getOrNull()
                    _state.value = LaunchState.Idle
                    if (target == null) return@launch fail(instanceId, "No ${inst.loader.display} version that works with Minecraft ${inst.mcVersion} was found.", "Check the internet connection, or pick a version in the instance settings.")
                    // versionId = the plain game version: the loader is installed again on the next launch.
                    instances.update(instanceId) { it.copy(loaderVersion = target, versionId = it.mcVersion) }
                }
                is LaunchFix.EnableMods, is LaunchFix.InstallMod, is LaunchFix.ReplaceMod -> {
                    _state.value = LaunchState.Working(instanceId, if (fix is LaunchFix.EnableMods) "Turning mods on" else "Installing ${(fix as? LaunchFix.InstallMod)?.name ?: (fix as LaunchFix.ReplaceMod).name}", null)
                    val r = runCatching { modFixer.apply(instances.gameDirFor(inst, settings.current().game), inst.mcVersion, inst.loader, fix) }
                        .getOrElse { e -> dev.verdant.feature.modadvice.ModFixer.Result.Search((fix as? LaunchFix.InstallMod)?.name ?: "", e.message ?: e.javaClass.simpleName) }
                    _state.value = LaunchState.Idle
                    if (r is dev.verdant.feature.modadvice.ModFixer.Result.Search) {
                        return@launch fail(instanceId, r.why, if (r.query.isNotBlank()) "Search for ${r.query} in Browse and install it, or tap Play and choose Play anyway." else null)
                    }
                }
                LaunchFix.OpenStorageSettings, LaunchFix.OpenBatterySaver, is LaunchFix.FindMod -> Unit // handled by the screen
            }
            launch(instanceId, accountId, false, lastJoin?.takeIf { it.first == instanceId }?.second)
        }
    }

    /** Same as [launch] but waits for the result (debug screen). */
    suspend fun launchAndWait(instanceId: String, accountId: String?) {
        launch(instanceId, accountId)
        job?.join()
    }

    override fun cancel() {
        job?.cancel()
        _state.value = LaunchState.Idle
    }

    override fun dismiss() {
        if (_state.value !is LaunchState.Working) _state.value = LaunchState.Idle
    }

    override fun stopGame() {
        gamePid()?.let { Process.killProcess(it) }
        _running.value = null
    }

    override fun refreshRunning() {
        if (gamePid() == null) _running.value = null
        else if (_running.value == null) _running.value = RunningGame.read(paths) // game started before this process (e.g. after a launcher restart)
    }

    private fun gamePid(): Int? {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val name = context.packageName + ":game"
        return am.runningAppProcesses?.firstOrNull { it.processName == name }?.pid
    }

    private suspend fun runLaunch(id: String, accountId: String?, task: TaskQueue.Handle, skipChecks: Boolean, join: dev.verdant.core.launch.QuickJoin?) {
        fun step(text: String, p: Float? = null) { _state.value = LaunchState.Working(id, text, p); task.update(text, p) }
        try {
            step("Checking account")
            val s = settings.current()
            Mirrors.source = s.downloadSource
            installer.concurrency = s.concurrentDownloads

            var instance = instances.get(id) ?: return fail(id, "This instance no longer exists.", "Refresh the list.")
            val chosen: Account = (accountId?.let { accounts.get(it) } ?: accounts.defaultAccount.first())
                ?: return fail(id, "No account selected.", "Add an offline or Microsoft account on the Accounts page first.")
            val account = accounts.ensureFresh(chosen)

            if (!skipChecks) {
                step("Checking for problems")
                val issues = PreLaunchChecker.check(checkInput(instance, s.game)) + modAdvice(instance, s)
                if (issues.isNotEmpty()) {
                    _state.value = LaunchState.NeedsAttention(id, accountId, issues)
                    return
                }
            }

            step("Checking game files", 0f)
            val skip = if (verifyNext) false.also { verifyNext = false } else instance.settings.skipIntegrityCheck ?: s.game.skipIntegrityCheck
            instance = gameInstaller.ensureInstalled(instance, skip) { p -> step(p.stage + if (p.total > 0) " ${p.done}/${p.total}" else "", if (p.total > 0) p.fraction else null) }

            step("Checking compatibility fixes")
            // A fix published in compat/overrides.json since start-up applies to this launch; offline, the cached copy does.
            kotlinx.coroutines.withTimeoutOrNull(5_000) { compat.refresh() }
            step("Preparing Java and renderer")
            // In-game quick settings (optional feature): changes kept for this launch, and the options
            // bridge's JVM argument. Never allowed to stop a launch.
            val quick = dev.verdant.core.settings.Feature.enabled(s, dev.verdant.core.settings.Feature.QUICK_SETTINGS)
            val padPresets = dev.verdant.core.settings.Feature.enabled(s, dev.verdant.core.settings.Feature.CONTROLLER_PRESETS)
            val quickDir = instances.gameDirFor(instance, s.game)
            var quickArgs = emptyList<String>()
            if (quick) runCatching {
                dev.verdant.feature.quicksettings.QuickSettingsLaunch.takeResolutionScale(quickDir)?.let { pct ->
                    instance = instances.update(instance.id) { it.copy(settings = it.settings.copy(resolutionScale = pct)) } ?: instance
                }
                val live = dev.verdant.feature.quicksettings.QuickSettingsLaunch.liveCapable(paths, instance.mcVersion)
                quickArgs = dev.verdant.feature.quicksettings.QuickSettingsLaunch.prepare(context, quickDir, withAgent = live) { android.util.Log.i("VerdantQuickSettings", it) }
            }
            val request = LaunchRequest(
                instance = instance,
                account = account,
                global = s.game,
                gameHome = paths.gameHome.absolutePath,
                gameDir = instances.gameDirFor(instance, s.game).absolutePath,
                instanceDir = paths.instanceDir(instance.id).absolutePath,
                controlsDir = paths.controls.absolutePath,
                joinServer = join?.server?.takeIf { it.isNotBlank() },
                joinWorld = join?.world?.takeIf { it.isNotBlank() },
                extraJvmArgs = quickArgs,
            )
            when (val r = engine.prepare(request) { msg -> step(msg) }) {
                is PrepareResult.Failed -> return fail(id, r.reason, r.fix)
                is PrepareResult.Ready -> {
                    instances.markLaunched(id)
                    RunningGame.write(paths, id)
                    context.startActivity(
                        Intent(context, GameActivity::class.java)
                            .putExtra(GameActivity.EXTRA_REQUEST, Json.encodeToString(LaunchRequest.serializer(), r.request))
                            .putExtra(GameActivity.EXTRA_QUICK_SETTINGS, quick)
                            .putExtra(GameActivity.EXTRA_CONTROLLER_PRESETS, padPresets)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    _running.value = id
                    _state.value = LaunchState.Started(id, r.notes)
                    watchGame()
                    // Play stats' launch history; never allowed to disturb a launch.
                    runCatching {
                        dev.verdant.core.home.LaunchHistory(java.io.File(paths.root, "home"))
                            .add(dev.verdant.core.home.LaunchRecord(System.currentTimeMillis(), id, instance.name, instance.mcVersion, instance.loader.name))
                    }
                    // Quick settings: the game's member names for obfuscated versions, in the background.
                    if (quick && quickArgs.isNotEmpty()) scope.launch {
                        dev.verdant.feature.quicksettings.QuickSettingsLaunch.resolveNames(paths, instance.mcVersion, instance.loader, quickDir) { android.util.Log.i("VerdantQuickSettings", it) }
                    }
                    // "Continue playing" widget; also never allowed to disturb a launch.
                    scope.launch { runCatching { dev.verdant.feature.widgets.HomeWidgets.updateAll(context) } }
                }
            }
        } catch (e: CancellationException) {
            _state.value = LaunchState.Idle
            throw e
        } catch (e: dev.verdant.core.install.loader.LoaderException) {
            fail(id, e.message ?: "The mod loader couldn't be installed.", e.fix)
        } catch (e: LoginException) {
            fail(id, e.message ?: "Sign-in failed.", e.fix)
        } catch (e: NetworkException) {
            fail(id, e.message ?: "Network error.", "Connect to the internet for the first launch of a version; later launches work offline.")
        } catch (e: Exception) {
            fail(id, e.message ?: e.toString(), "Share the launcher log if this keeps happening.")
        }
    }

    /** Gathers what the pre-launch checker looks at. Each probe that fails is left out rather than guessed. */
    private suspend fun checkInput(inst: dev.verdant.core.model.Instance, g: dev.verdant.core.model.GlobalGameSettings): CheckInput = withContext(Dispatchers.IO) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val gameDir = instances.gameDirFor(inst, g)
        val explicitJava = (inst.settings.javaRuntime ?: g.javaRuntime.takeIf { !g.autoPickJava })?.takeIf { it.isNotBlank() }
        val rendererId = (inst.settings.renderer ?: g.renderer).takeIf { it.isNotBlank() }
        val recommended = runCatching { renderers.recommendedRenderers(inst.mcVersion) }.getOrDefault(emptyList())
        val chosenRenderer = rendererId?.let { rid -> runCatching { renderers.renderers() }.getOrDefault(emptyList()).firstOrNull { it.id == rid } }
        val mods = File(gameDir, "mods").listFiles { f -> f.isFile && f.name.endsWith(".jar") }.orEmpty().map { f ->
            val meta = dev.verdant.core.repo.ModMetadata.read(f)
            ModJar(f.name, meta?.id, meta?.loader, f.lastModified())
        }
        val loaderProblem = inst.loaderVersion?.let { v -> runCatching { gameInstaller.loaderProblem(inst.loader, inst.mcVersion, v) }.getOrNull() }?.takeIf { it.blocks }
        // Only looked up when there is something to update; offline the rule's oldest working build is offered.
        val loaderUpdate = if (loaderProblem == null || loaderProblem.unsupported) null else kotlinx.coroutines.withTimeoutOrNull(8_000) {
            runCatching { gameInstaller.loaderVersions(inst.loader, inst.mcVersion).firstOrNull { it.suggested } }.getOrNull()?.let { it.version to it.display }
        }
        // A pack's own list of CurseForge files matters only while its checker mod is on (D-125).
        val missingPackFiles = if (mods.none { it.modId == dev.verdant.core.content.modpack.PackFiles.CHECKER_ID }) null else runCatching {
            val missing = dev.verdant.core.content.modpack.PackFiles.missing(gameDir)
            if (missing.isEmpty()) null else dev.verdant.core.launch.MissingPackFiles(missing.map { it.title }, packFiles.canFetch(packFiles.note(gameDir)), sources.curseforge != null)
        }.getOrNull()
        CheckInput(
            mcVersion = inst.mcVersion,
            loader = inst.loader,
            freeStorageBytes = runCatching { android.os.StatFs(paths.gameHome.apply { mkdirs() }.path).availableBytes }.getOrNull(),
            missingFiles = runCatching { installer.missingFileCount(inst.versionId) }.getOrNull(),
            online = isOnline(),
            totalRamMb = (mem.totalMem / 1_048_576).toInt(),
            availableRamMb = (mem.availMem / 1_048_576).toInt(),
            allocatedRamMb = inst.settings.ramMb ?: g.ramMb,
            requiredJava = runCatching { installer.requiredJava(inst.versionId) }.getOrNull(),
            chosenJava = explicitJava?.let { n -> runCatching { runtimes.runtimes() }.getOrDefault(emptyList()).firstOrNull { it.name == n }?.javaVersion?.takeIf { it > 0 } },
            chosenRenderer = chosenRenderer?.let { r -> Triple(r.id, r.name, recommended.any { it.id == r.id }) },
            bestRenderer = recommended.firstOrNull()?.let { it.id to it.name },
            mods = mods,
            powerSaveMode = (context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isPowerSaveMode,
            loaderVersion = inst.loaderVersion,
            loaderProblem = loaderProblem,
            loaderUpdate = loaderUpdate,
            packFiles = missingPackFiles,
        )
    }

    /** Smart mod advice (D-118) for the launch check: only what would stop the game, minus what the player waved off. Never throws. */
    private suspend fun modAdvice(inst: dev.verdant.core.model.Instance, s: dev.verdant.core.settings.LauncherSettings): List<dev.verdant.core.launch.LaunchIssue> =
        if (!dev.verdant.core.settings.Feature.enabled(s, dev.verdant.core.settings.Feature.MOD_ADVICE)) emptyList()
        else withContext(Dispatchers.IO) {
            runCatching {
                val dir = instances.gameDirFor(inst, s.game)
                dev.verdant.feature.modadvice.ModAdvisor.check(
                    inst.mcVersion, inst.loader, dev.verdant.feature.modadvice.ModScan.scan(dir), compat.current().androidMods,
                    dev.verdant.feature.modadvice.ModScan.ignored(dir), launchOnly = true,
                )
            }.getOrElse { e -> android.util.Log.w("LaunchCoordinator", "mod advice skipped", e); emptyList() }
        }

    private fun isOnline(): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(true)

    /** Clears [running] once the game process is gone. */
    private fun watchGame() {
        watcher?.cancel()
        watcher = scope.launch {
            // Which instance this session plays; refreshRunning() may clear _running before this loop notices the exit.
            val ended = _running.value
            delay(5000) // the game process takes a moment to appear
            while (isActive && gamePid() != null) delay(2000)
            _running.value = null
            // Backup & sync: back the instance up after the session if the player asked for it (never throws).
            if (isActive && ended != null) sync.afterSession(ended)
        }
    }

    private fun fail(id: String, reason: String, fix: String?) { _state.value = LaunchState.Failed(id, reason, fix) }
}

/** Remembers which instance the game process runs, so a restarted launcher can show it. */
internal object RunningGame {
    private fun file(paths: LauncherPaths) = File(paths.root, ".running")
    fun write(paths: LauncherPaths, id: String) = runCatching { file(paths).writeText(id) }
    fun read(paths: LauncherPaths): String? = runCatching { file(paths).readText().trim().ifEmpty { null } }.getOrNull()
}

/** Turns shaders off for Iris (`config/iris.properties`) and OptiFine (`optionsshaders.txt`). */
internal object ShaderSwitch {
    fun off(gameDir: File) {
        setKey(File(gameDir, "config/iris.properties"), "enableShaders", "false")
        File(gameDir, "optionsshaders.txt").takeIf { it.isFile }?.let { setKey(it, "shaderPack", "OFF") }
    }

    /** Sets `key=value` in a properties-style file, keeping every other line. */
    fun setKey(f: File, key: String, value: String) {
        val lines = if (f.isFile) f.readLines() else emptyList()
        val out = lines.filterNot { it.substringBefore('=').trim() == key } + "$key=$value"
        f.parentFile?.mkdirs()
        f.writeText(out.joinToString("\n", postfix = "\n"))
    }
}
