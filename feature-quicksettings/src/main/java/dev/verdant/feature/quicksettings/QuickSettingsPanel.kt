package dev.verdant.feature.quicksettings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.verdant.ui.components.SliderRow
import dev.verdant.ui.components.SwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** What the game screen gives the panel. */
interface QuickSettingsHost {
    val gameDir: File
    /** e.g. "MobileGlues". */
    val rendererText: String
    /** e.g. "Vulkan active (system libvulkan.so)" or "OpenGL". */
    val backendText: String
    /** Whether this launch has the options bridge (the feature was on when the game started). */
    val bridgeLoaded: Boolean
    val resolutionScale: Int
    fun setResolutionScale(percent: Int)
    val perfOverlay: Boolean
    fun setPerfOverlay(on: Boolean)
    /** The largest GUI scale the game allows on this screen (Minecraft: at least 320×240 GUI pixels). */
    val maxGuiScale: Int get() = 6
}

/**
 * The in-game quick settings: the renderer and graphics backend at the top, then the options.
 * With the bridge working, game options change at once through the game's own option objects;
 * otherwise (older versions, a mod loader it can't reach, the bridge not loaded) they are marked
 * "next launch" and kept for the next start of this instance.
 */
@Composable
fun QuickSettingsPanel(host: QuickSettingsHost) {
    val scope = rememberCoroutineScope()
    val client = remember(host.gameDir) { BridgeClient(host.gameDir) }
    val pendingStore = remember(host.gameDir) { PendingOptions(host.gameDir) }
    var state by remember { mutableStateOf<BridgeClient.State?>(null) }
    var connecting by remember { mutableStateOf(host.bridgeLoaded) }
    var values by remember { mutableStateOf(emptyMap<QuickOption, Float>()) }
    var shaders by remember { mutableStateOf<Boolean?>(null) }
    var staged by remember { mutableStateOf(emptyMap<String, String>()) }
    var saved by remember { mutableStateOf(emptyMap<String, String>()) }
    var errors by remember { mutableStateOf(emptyMap<String, String>()) }
    var savedNote by remember { mutableStateOf(false) }
    val shaderKind = remember(host.gameDir) { Shaders.detect(host.gameDir) }
    val res = LocalResources.current
    val unlimitedText = stringResource(R.string.qs_unlimited)
    val autoText = stringResource(R.string.qs_auto)
    val chunks: (Int) -> String = { n -> res.getString(R.string.qs_chunks, n) }

    LaunchedEffect(host.gameDir) {
        // Starting values: options.txt with the changes already kept for the next launch over it.
        withContext(Dispatchers.IO) {
            val disk = PendingOptions.readOptions(File(host.gameDir, "options.txt"))
            saved = pendingStore.read()
            val merged = disk + saved
            values = QuickOption.entries.mapNotNull { o -> o.parse(merged[o.optionsTxt])?.let { o to it } }.toMap()
            shaders = saved["shaders"]?.toBooleanStrictOrNull() ?: Shaders.isOnDisk(host.gameDir)
        }
        if (!host.bridgeLoaded) return@LaunchedEffect
        // The game may still be starting: ask a few times.
        repeat(10) {
            val s = client.refresh()
            if (s != null) {
                state = s
                if (s.live) {
                    values = values + QuickOption.entries.mapNotNull { o -> o.parse(s.values[o.key])?.let { o to it } }
                    s.values["shaders"]?.toBooleanStrictOrNull()?.let { shaders = it }
                }
                if (s.status != "waiting") { connecting = false; return@LaunchedEffect }
            }
            delay(2000)
        }
        connecting = false
    }

    val live = state?.live == true
    fun isLive(o: QuickOption) = live && state?.values?.containsKey(o.key) == true
    val shadersLive = live && state?.values?.get("shaders").let { it == "true" || it == "false" }

    fun change(o: QuickOption, v: Float) {
        values = values + (o to v)
        errors = errors - o.key
        if (isLive(o)) scope.launch {
            val s = client.send(mapOf("set.${o.key}" to o.format(v)))
            if (s == null) {
                errors = errors + (o.key to "no answer from the game")
                staged = staged + (o.optionsTxt to o.format(v))
            } else {
                state = s
                o.parse(s.values[o.key])?.let { values = values + (o to it) }
                s.results[o.key]?.takeIf { it != "ok" }?.let { errors = errors + (o.key to it) }
            }
        } else staged = staged + (o.optionsTxt to o.format(v))
    }

    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text(stringResource(R.string.qs_renderer, host.rendererText), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.qs_backend, host.backendText), style = MaterialTheme.typography.bodyMedium)
                val status = when {
                    !host.bridgeLoaded -> stringResource(R.string.qs_status_not_loaded)
                    connecting -> stringResource(R.string.qs_status_connecting)
                    live -> stringResource(R.string.qs_status_live)
                    else -> stringResource(R.string.qs_status_next, state?.error?.takeIf { it.isNotBlank() } ?: stringResource(R.string.qs_no_answer))
                }
                Text(status, style = MaterialTheme.typography.bodySmall, color = if (live) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        fun tag(o: QuickOption): String? = if (isLive(o)) null else "next"
        @Composable fun note(o: QuickOption) = buildString {
            if (tag(o) != null) append(stringResource(R.string.qs_next_launch))
            errors[o.key]?.let { if (isNotEmpty()) append(" · "); append(it) }
        }.ifEmpty { null }

        val fps = values[QuickOption.FPS] ?: 120f
        SliderRow(stringResource(R.string.qs_fps), fps.roundToInt(), 10..260, { change(QuickOption.FPS, it.toFloat()) }, step = 10,
            format = { if (it >= QuickOption.FPS_UNLIMITED.toInt()) unlimitedText else it.toString() }, summary = note(QuickOption.FPS))
        SliderRow(stringResource(R.string.qs_render_distance), (values[QuickOption.RENDER_DISTANCE] ?: 8f).roundToInt(), 2..32,
            { change(QuickOption.RENDER_DISTANCE, it.toFloat()) }, format = { chunks(it) }, summary = note(QuickOption.RENDER_DISTANCE))
        SliderRow(stringResource(R.string.qs_simulation_distance), (values[QuickOption.SIMULATION_DISTANCE] ?: 8f).roundToInt(), 5..32,
            { change(QuickOption.SIMULATION_DISTANCE, it.toFloat()) }, format = { chunks(it) }, summary = note(QuickOption.SIMULATION_DISTANCE))
        SliderRow(stringResource(R.string.qs_gui_scale), (values[QuickOption.GUI_SCALE] ?: 0f).roundToInt().coerceAtMost(host.maxGuiScale.coerceIn(1, 6)), 0..host.maxGuiScale.coerceIn(1, 6),
            { change(QuickOption.GUI_SCALE, it.toFloat()) }, format = { if (it == 0) autoText else it.toString() }, summary = note(QuickOption.GUI_SCALE))
        SliderRow(stringResource(R.string.qs_sensitivity), ((values[QuickOption.SENSITIVITY] ?: 0.5f) * 200).roundToInt(), 0..200,
            { change(QuickOption.SENSITIVITY, it / 200f) }, format = { "$it%" }, summary = note(QuickOption.SENSITIVITY))
        SliderRow(stringResource(R.string.qs_resolution), host.resolutionScale, 25..100, { host.setResolutionScale(it) }, step = 5, format = { "$it%" })
        if (shaderKind == null) {
            SwitchRow(stringResource(R.string.qs_shaders), false, {}, summary = stringResource(R.string.qs_shaders_none), enabled = false)
        } else {
            SwitchRow(stringResource(R.string.qs_shaders), shaders == true, { on ->
                shaders = on
                errors = errors - "shaders"
                if (shadersLive) scope.launch {
                    val s = client.send(mapOf("set.shaders" to on.toString()), timeoutMs = 15_000)
                    if (s != null) { state = s; s.results["shaders"]?.takeIf { it != "ok" }?.let { errors = errors + ("shaders" to it) } }
                    else { errors = errors + ("shaders" to "no answer from the game"); staged = staged + ("shaders" to on.toString()) }
                } else staged = staged + ("shaders" to on.toString())
            }, summary = listOfNotNull(if (shadersLive) null else stringResource(R.string.qs_next_launch), errors["shaders"]).joinToString(" · ").ifEmpty { null })
        }
        SwitchRow(stringResource(R.string.qs_perf_overlay), host.perfOverlay, { host.setPerfOverlay(it) })

        if (staged.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.qs_staged, staged.size), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { staged = emptyMap() }) { Text(stringResource(R.string.qs_discard)) }
                TextButton(onClick = {
                    val toSave = staged
                    scope.launch {
                        withContext(Dispatchers.IO) { pendingStore.put(toSave) }
                        saved = saved + toSave
                        staged = emptyMap()
                        savedNote = true
                    }
                }) { Text(stringResource(R.string.qs_apply_next)) }
            }
        }
        if (savedNote || saved.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.qs_saved_for_next, saved.size), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { scope.launch { withContext(Dispatchers.IO) { pendingStore.clear() }; saved = emptyMap(); savedNote = false } }) { Text(stringResource(R.string.qs_discard)) }
            }
        }
    }
}

