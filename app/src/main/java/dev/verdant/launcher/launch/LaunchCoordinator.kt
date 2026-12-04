package dev.verdant.launcher.launch

import android.content.Context
import android.content.Intent
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.verdant.core.auth.LoginException
import dev.verdant.core.install.VanillaInstaller
import dev.verdant.core.model.Account
import dev.verdant.core.net.Mirrors
import dev.verdant.core.net.NetworkException
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.AccountRepository
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.core.settings.SettingsRepository
import dev.verdant.engine.api.LaunchEngine
import dev.verdant.engine.api.LaunchRequest
import dev.verdant.engine.api.PrepareResult
import dev.verdant.launcher.game.GameActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

sealed interface LaunchState {
    data object Idle : LaunchState
    data class Working(val instanceId: String, val step: String, val progress: Float?) : LaunchState
    data class Failed(val instanceId: String, val reason: String, val fix: String?) : LaunchState
    data class Started(val instanceId: String, val notes: List<String>) : LaunchState
}

/**
 * The one path from "Play" to a running game: account check, install/verify, engine prepare,
 * then the game process. UI only observes [state].
 */
@Singleton
class LaunchCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val accounts: AccountRepository,
    private val instances: InstanceRepository,
    private val installer: VanillaInstaller,
    private val engine: LaunchEngine,
    private val paths: LauncherPaths,
) {
    private val _state = MutableStateFlow<LaunchState>(LaunchState.Idle)
    val state: StateFlow<LaunchState> = _state.asStateFlow()

    suspend fun launch(instanceId: String, accountId: String? = null) {
        val id = instanceId
        fun step(text: String, p: Float? = null) { _state.value = LaunchState.Working(id, text, p) }
        try {
            val s = settings.current()
            Mirrors.source = s.downloadSource
            installer.concurrency = s.concurrentDownloads

            val instance = instances.get(id) ?: return fail(id, "This instance no longer exists.", "Refresh the list.")
            step("Checking account")
            val chosen: Account = (accountId?.let { accounts.get(it) } ?: accounts.defaultAccount.first())
                ?: return fail(id, "No account selected.", "Add an offline or Microsoft account first.")
            val account = accounts.ensureFresh(chosen)

            step("Checking game files", 0f)
            val skip = instance.settings.skipIntegrityCheck ?: s.game.skipIntegrityCheck
            installer.install(instance.versionId, skipIntegrity = skip) { p -> step(p.stage + if (p.total > 0) " ${p.done}/${p.total}" else "", p.fraction) }

            step("Preparing Java and renderer")
            val request = LaunchRequest(
                instance = instance,
                account = account,
                global = s.game,
                gameHome = paths.gameHome.absolutePath,
                gameDir = instances.gameDirFor(instance, s.game).absolutePath,
                instanceDir = paths.instanceDir(instance.id).absolutePath,
            )
            when (val r = engine.prepare(request) { msg -> step(msg) }) {
                is PrepareResult.Failed -> return fail(id, r.reason, r.fix)
                is PrepareResult.Ready -> {
                    instances.markLaunched(id)
                    context.startActivity(
                        Intent(context, GameActivity::class.java)
                            .putExtra(GameActivity.EXTRA_REQUEST, Json.encodeToString(LaunchRequest.serializer(), r.request))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    _state.value = LaunchState.Started(id, r.notes)
                }
            }
        } catch (e: CancellationException) {
            _state.value = LaunchState.Idle
            throw e
        } catch (e: LoginException) {
            fail(id, e.message ?: "Sign-in failed.", e.fix)
        } catch (e: NetworkException) {
            fail(id, e.message ?: "Network error.", "Connect to the internet for the first launch of a version; later launches work offline.")
        } catch (e: Exception) {
            fail(id, e.message ?: e.toString(), "Share the launcher log if this keeps happening.")
        }
    }

    fun reset() { _state.value = LaunchState.Idle }

    private fun fail(id: String, reason: String, fix: String?) { _state.value = LaunchState.Failed(id, reason, fix) }
}
