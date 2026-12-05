package dev.verdant.core.launch

import kotlinx.coroutines.flow.StateFlow

/** What the Play button shows. */
sealed interface LaunchState {
    data object Idle : LaunchState
    data class Working(val instanceId: String, val step: String, val progress: Float?) : LaunchState
    data class Failed(val instanceId: String, val reason: String, val fix: String?) : LaunchState
    data class Started(val instanceId: String, val notes: List<String>) : LaunchState
    /** The pre-launch checker found problems; the player fixes them or plays anyway. */
    data class NeedsAttention(val instanceId: String, val accountId: String?, val issues: List<LaunchIssue>) : LaunchState
}

/**
 * The one path from "Play" to a running game, shared by every screen. Implemented in :app
 * (it starts the game activity); feature modules only see this interface.
 */
interface LaunchController {
    val state: StateFlow<LaunchState>

    /** Instance id of the game that is running now, or null. */
    val running: StateFlow<String?>

    /**
     * Starts preparing [instanceId]; the result arrives in [state]. Ignored while another launch
     * is preparing. With [skipChecks] the pre-launch checker's findings are not shown ("Play anyway").
     */
    fun launch(instanceId: String, accountId: String? = null, skipChecks: Boolean = false)

    /** Applies a pre-launch [fix] to [instanceId], then checks and launches again. */
    fun applyFix(instanceId: String, accountId: String?, fix: LaunchFix)

    /** Cancels a launch that is still preparing. */
    fun cancel()

    /** Clears a Failed/Started state after the UI showed it. */
    fun dismiss()

    /** Ends the running game process (the "Stop" button). */
    fun stopGame()

    /** Re-checks whether the game process is alive (after returning to the launcher). */
    fun refreshRunning()
}
