package dev.verdant.feature.server

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Process
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.verdant.core.install.GameInstaller
import dev.verdant.core.install.VanillaInstaller
import dev.verdant.core.install.loader.JavaRunner
import dev.verdant.core.model.Instance
import dev.verdant.core.model.LoaderType
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.core.settings.Feature
import dev.verdant.core.settings.SettingsRepository
import dev.verdant.engine.jvm.JvmJobSpec
import dev.verdant.engine.runtime.BundledRuntimes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

enum class ServerStatus { STOPPED, PREPARING, STARTING, RUNNING, STOPPING, FAILED }

data class ServerState(
    val status: ServerStatus = ServerStatus.STOPPED,
    val instanceId: String? = null,
    val name: String = "",
    val port: Int = 25565,
    val addresses: List<String> = emptyList(),
    val players: List<String> = emptyList(),
    val console: List<String> = emptyList(),
    val summary: String = "",
    val error: String? = null,
) {
    val active get() = status == ServerStatus.PREPARING || status == ServerStatus.STARTING || status == ServerStatus.RUNNING || status == ServerStatus.STOPPING
}

/**
 * One local server at a time (D-120). The server itself runs in [ServerService]'s `:server`
 * process; this follows its console log, talks to it over RCON on the phone itself, and keeps
 * the state the screen shows. If the app's process was ended while a server ran, it finds the
 * server again from `server/running.json`.
 */
@Singleton
class ServerManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val paths: LauncherPaths,
    private val instances: InstanceRepository,
    private val settings: SettingsRepository,
    games: GameInstaller,
    vanilla: VanillaInstaller,
    runner: JavaRunner,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prep = ServerPrep(paths, games, vanilla, runner)
    private val runningFile = File(paths.root, "server/running.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _state = MutableStateFlow(ServerState())
    val state: StateFlow<ServerState> = _state.asStateFlow()
    private var job: Job? = null
    @Volatile private var restartAfterStop = false

    /** Latest launcher settings, kept up to date so screens can read them without suspending. */
    @Volatile private var latest: dev.verdant.core.settings.LauncherSettings? = null

    init {
        scope.launch { settings.settings.collect { latest = it } }
        scope.launch { reattach() }
    }

    private fun current() = latest ?: runBlocking { settings.current() }.also { latest = it }

    fun enabled() = Feature.enabled(current(), Feature.LOCAL_SERVER)

    fun serverDir(instanceId: String) = File(paths.instanceDir(instanceId), "server")
    fun settingsFor(instanceId: String) = ServerFiles.loadSettings(serverDir(instanceId))
    fun save(instanceId: String, s: ServerSettings) = ServerFiles.saveSettings(serverDir(instanceId), s)

    /** Singleplayer worlds of the instance that can be copied in as the server world. */
    fun singleplayerWorlds(instance: Instance): List<String> =
        File(instances.gameDirFor(instance, current().game), "saves").listFiles { f -> File(f, "level.dat").isFile }.orEmpty()
            .sortedByDescending { it.lastModified() }.map { it.name }

    fun serverWorldExists(instanceId: String) = File(serverDir(instanceId), settingsFor(instanceId).world + "/level.dat").isFile

    /** Mods of the instance and whether each goes to the server (client-only ones don't). */
    fun mods(instance: Instance): List<ServerFiles.ServerMod> =
        if (instance.loader == LoaderType.VANILLA) emptyList() else ServerFiles.serverMods(File(instances.gameDirFor(instance, current().game), "mods"))

    fun supported(instance: Instance) = instance.loader in SUPPORTED

    fun defaultRamMb(): Int {
        val mi = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        return ((mi.totalMem / (1024 * 1024)) / 4).toInt().coerceIn(768, 2048)
    }

    fun start(instanceId: String) {
        if (_state.value.active) return
        val instance = instances.get(instanceId) ?: return
        restartAfterStop = false
        _state.value = ServerState(ServerStatus.PREPARING, instanceId, instance.name, settingsFor(instanceId).port, ServerFiles.localAddresses())
        job = scope.launch {
            try {
                launchServer(instance)
            } catch (e: CancellationException) {
                _state.update { it.copy(status = ServerStatus.STOPPED) } // Stop while getting ready
                throw e
            } catch (e: Exception) {
                log("[Verdant] ${e.message ?: e.javaClass.simpleName}")
                _state.update { it.copy(status = ServerStatus.FAILED, error = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    private suspend fun launchServer(instance: Instance) {
        if (!enabled()) throw ServerException(context.getString(R.string.sv_err_off))
        if (!supported(instance)) throw ServerException(context.getString(R.string.sv_err_loader, instance.loader.display))
        val dir = serverDir(instance.id)
        var s = settingsFor(instance.id)
        if (!s.eulaAccepted) throw ServerException(context.getString(R.string.sv_err_eula))
        val launch = prep.prepare(instance, dir, ::log)
        _state.update { it.copy(summary = launch.summary) }
        val gameDir = instances.gameDirFor(instance, current().game)
        var copied = false
        s.copyFrom?.let { from ->
            val src = File(gameDir, "saves/$from")
            if (File(src, "level.dat").isFile) {
                ServerFiles.backupWorld(dir, s.world, s.backupsToKeep)
                log("[Verdant] Copying the world \"$from\" to the server")
                ServerFiles.copyWorld(src, dir, s.world)
                copied = true
            }
            s = s.copy(copyFrom = null); ServerFiles.saveSettings(dir, s)
        }
        // A world copied just now still exists in singleplayer; backing it up too could push out an older backup.
        if (!copied) ServerFiles.backupWorld(dir, s.world, s.backupsToKeep)?.let { log("[Verdant] World backed up: ${it.name}") }
        if (instance.loader != LoaderType.VANILLA) {
            val mods = ServerFiles.syncMods(File(gameDir, "mods"), dir)
            val off = mods.filterNot { it.onServer }
            log("[Verdant] ${mods.count { it.onServer }} mods copied to the server" + if (off.isEmpty()) "" else "; client-only, not copied: " + off.joinToString { it.name })
        }
        val password = ServerFiles.newPassword()
        ServerFiles.writeProperties(dir, s, password, instance.name)
        ServerFiles.writeEula(dir)
        val runtime = BundledRuntimes.ensureFor(context, launch.javaMajor) { log("[Verdant] $it") }
            ?: throw ServerException(context.getString(R.string.sv_err_java, launch.javaMajor))
        val log = File(dir, "logs/verdant-console.log").apply { parentFile?.mkdirs(); delete() }
        val result = File(dir, ".verdant-result").apply { delete() }
        val ram = if (s.ramMb > 0) s.ramMb else defaultRamMb()
        val run = ServerRun(
            instance.id, instance.name, JvmJobSpec(runtime, launch.args, dir.absolutePath, log.absolutePath, result.absolutePath, ram),
            s.port, password, s.motd.ifBlank { instance.name }, System.currentTimeMillis(),
        )
        // After a restart the old process may still be ending; it would swallow the new start.
        var waited = 0
        while (pid() != null) { delay(250); waited += 250; if (waited == 10_000) kill() }
        withContext(Dispatchers.IO) {
            runningFile.parentFile?.mkdirs()
            runningFile.writeText(json.encodeToString(ServerRun.serializer(), run))
        }
        log("[Verdant] Starting with Java ${launch.javaMajor} ($runtime), ${ram} MB")
        _state.update { it.copy(status = ServerStatus.STARTING, port = s.port) }
        context.startForegroundService(Intent(context, ServerService::class.java).putExtra(ServerService.EXTRA_RUN, json.encodeToString(ServerRun.serializer(), run)))
        follow(run, fromStart = true)
    }

    /** Reads the console log until the server process ends. */
    private suspend fun follow(run: ServerRun, fromStart: Boolean) {
        val tail = LineTail(File(run.job.logFile))
        val result = File(run.job.resultFile)
        var seenProcess = !fromStart
        var lastPoll = 0L
        val started = System.currentTimeMillis()
        while (true) {
            delay(400)
            tail.next().filterNot(ServerFiles::isNoise).forEach { line ->
                appendConsole(line)
                // Not when Stop was already pressed: the line may arrive while it is stopping.
                if (ServerFiles.isReady(line)) _state.update { if (it.status == ServerStatus.STARTING) it.copy(status = ServerStatus.RUNNING, addresses = ServerFiles.localAddresses()) else it }
                _state.update { it.copy(players = ServerFiles.playersAfter(line, it.players)) }
            }
            val now = System.currentTimeMillis()
            if (_state.value.status == ServerStatus.RUNNING && now - lastPoll > 10_000) {
                lastPoll = now
                rcon(run, "list")?.let(ServerFiles::parseList)?.let { p -> _state.update { it.copy(players = p) } }
            }
            val alive = pid() != null
            if (alive) seenProcess = true
            val ended = result.isFile || (seenProcess && !alive) || (!seenProcess && now - started > 30_000)
            if (ended) {
                delay(300)
                val code = result.takeIf { it.isFile }?.readText()?.substringAfter("exit=")?.trim()?.toIntOrNull()
                runCatching { runningFile.delete() }
                val wasReady = _state.value.status == ServerStatus.RUNNING || _state.value.status == ServerStatus.STOPPING
                val stopping = _state.value.status == ServerStatus.STOPPING
                val failed = !stopping && (code == null || code != 0 || !wasReady)
                appendConsole("[Verdant] The server stopped" + (code?.let { " (exit $it)" } ?: ""))
                _state.update {
                    it.copy(
                        status = if (failed) ServerStatus.FAILED else ServerStatus.STOPPED, players = emptyList(),
                        error = if (failed) context.getString(R.string.sv_err_stopped) else null,
                    )
                }
                if (restartAfterStop) { restartAfterStop = false; run.instanceId.let { id -> scope.launch { delay(500); start(id) } } }
                return
            }
        }
    }

    private suspend fun reattach() {
        val run = runCatching { json.decodeFromString(ServerRun.serializer(), runningFile.readText()) }.getOrNull() ?: return
        if (pid() == null || File(run.job.resultFile).isFile) { runningFile.delete(); return }
        _state.value = ServerState(ServerStatus.STARTING, run.instanceId, run.name, run.port, ServerFiles.localAddresses())
        follow(run, fromStart = false)
    }

    private fun currentRun(): ServerRun? = runCatching { json.decodeFromString(ServerRun.serializer(), runningFile.readText()) }.getOrNull()

    /** Sends a console command; the reply is shown in the console. */
    fun command(text: String) {
        val cmd = text.trim().removePrefix("/")
        if (cmd.isEmpty()) return
        val run = currentRun() ?: return
        appendConsole("> $cmd")
        scope.launch {
            val reply = rcon(run, cmd)
            if (reply == null) appendConsole("[Verdant] " + context.getString(R.string.sv_err_console))
            else reply.lines().filter { it.isNotBlank() }.forEach { appendConsole(it) }
        }
    }

    private suspend fun rcon(run: ServerRun, cmd: String): String? = withContext(Dispatchers.IO) {
        runCatching { Rcon("127.0.0.1", run.port + ServerFiles.RCON_OFFSET, run.rconPassword).use { it.connect(); it.command(cmd) } }.getOrNull()
    }

    fun stop() {
        val st = _state.value
        when (st.status) {
            ServerStatus.PREPARING -> {
                job?.cancel()
                _state.update { it.copy(status = ServerStatus.STOPPED) }
            }
            ServerStatus.STARTING, ServerStatus.RUNNING -> {
                _state.update { it.copy(status = ServerStatus.STOPPING) }
                appendConsole("[Verdant] Saving the world and stopping…")
                context.startService(Intent(context, ServerService::class.java).setAction(ServerService.ACTION_STOP))
            }
            else -> Unit
        }
    }

    /** Ends the server process at once, without saving (only for a server that won't stop). */
    fun kill() { pid()?.let { Process.killProcess(it) } }

    fun restart() {
        val id = _state.value.instanceId ?: return
        if (_state.value.status == ServerStatus.RUNNING || _state.value.status == ServerStatus.STARTING) {
            restartAfterStop = true; stop()
        } else if (!_state.value.active) start(id)
    }

    fun clearError() = _state.update { if (it.active) it else it.copy(error = null) }

    private fun log(line: String) = appendConsole(line)

    private fun appendConsole(line: String) = _state.update { s -> s.copy(console = (s.console + line).takeLast(CONSOLE_LINES)) }

    private fun pid(): Int? {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return am.runningAppProcesses?.firstOrNull { it.processName == context.packageName + ServerService.PROCESS_SUFFIX }?.pid
    }

    companion object {
        val SUPPORTED = setOf(LoaderType.VANILLA, LoaderType.FABRIC, LoaderType.QUILT, LoaderType.FORGE, LoaderType.NEOFORGE)
        private const val CONSOLE_LINES = 800
    }
}
