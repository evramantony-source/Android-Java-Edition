package dev.verdant.launcher.game

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.verdant.launcher.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

/** The last [capacity] once-a-second FPS readings, with the figures the overlay shows. */
class FpsHistory(private val capacity: Int = 60) {
    private val values = ArrayDeque<Int>()
    val samples: List<Int> get() = values.toList()

    fun add(fps: Int) {
        values.addLast(fps.coerceAtLeast(0))
        while (values.size > capacity) values.removeFirst()
    }

    val current get() = values.lastOrNull() ?: 0
    val average get() = if (values.isEmpty()) 0 else values.average().toInt()
    /** Lowest reading, ignoring the first seconds while the game is still loading (0 FPS). */
    val minimum get() = values.filter { it > 0 }.minOrNull() ?: 0

    companion object {
        /** Average frame time in milliseconds for [fps], "–" when no frames were drawn. */
        fun frameTimeMs(fps: Int): String = if (fps <= 0) "–" else String.format(Locale.US, "%.1f", 1000f / fps)
    }
}

/** A battery and heat reading. [temperatureC] is null when the device doesn't report it. */
data class PowerReading(val percent: Int, val temperatureC: Float?, val charging: Boolean, val thermal: Int)

internal fun readPower(context: Context): PowerReading {
    val i: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val temp = i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
    val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus else -1
    return PowerReading(
        percent = if (level >= 0 && scale > 0) level * 100 / scale else -1,
        temperatureC = temp.takeIf { it != Int.MIN_VALUE }?.div(10f),
        charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
        thermal = thermal,
    )
}

/**
 * The performance overlay (enhancement 3): an FPS chart over the last minute, frame time,
 * device memory, battery level and temperature, and Android's thermal status. Sampled once a
 * second; it doesn't take touches, so it never gets in the way of the controls.
 */
@Composable
internal fun PerformanceOverlay(host: GameActivity) {
    val history = remember { FpsHistory() }
    var tick by remember { mutableStateOf(0) }
    var mem by remember { mutableStateOf(0L to 0L) }
    var power by remember { mutableStateOf<PowerReading?>(null) }
    LaunchedEffect(Unit) {
        var n = 0
        while (true) {
            history.add(host.fps.intValue)
            mem = withContext(Dispatchers.Default) { host.memoryMb() }
            if (n++ % 5 == 0) power = withContext(Dispatchers.Default) { runCatching { readPower(host) }.getOrNull() }
            tick++
            delay(1000)
        }
    }
    val thermalNames = listOf(
        stringResource(R.string.g_thermal_none), stringResource(R.string.g_thermal_light), stringResource(R.string.g_thermal_moderate),
        stringResource(R.string.g_thermal_severe), stringResource(R.string.g_thermal_critical),
    )
    // history isn't snapshot state; reading tick redraws once per sample.
    val samples = remember(tick) { history.samples }
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.TopEnd).padding(6.dp).width(170.dp)
                .background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(8.dp),
        ) {
            val style = Modifier.padding(vertical = 1.dp)
            @Composable fun line(text: String, color: Color = Color.White) =
                Text(text, style, color = color, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            line(stringResource(R.string.g_perf_fps, history.current, history.average, history.minimum), fpsColor(history.current))
            FpsChart(samples, Modifier.padding(vertical = 4.dp).size(154.dp, 36.dp))
            line(stringResource(R.string.g_perf_frame, FpsHistory.frameTimeMs(history.current)))
            line(stringResource(R.string.g_memory, mem.first.toInt(), mem.second.toInt()))
            power?.let { p ->
                if (p.percent >= 0) line(
                    stringResource(R.string.g_perf_battery, p.percent, p.temperatureC?.let { String.format(Locale.US, "%.1f", it) } ?: "–",
                        if (p.charging) stringResource(R.string.g_perf_charging) else ""),
                    if ((p.temperatureC ?: 0f) >= 42f) Color(0xFFFFB74D) else Color.White,
                )
                if (p.thermal >= 0) line(
                    stringResource(R.string.g_perf_thermal, thermalNames[p.thermal.coerceAtMost(4)]),
                    if (p.thermal >= PowerManager.THERMAL_STATUS_MODERATE) Color(0xFFFF8A65) else Color.White,
                )
            }
        }
    }
}

private fun fpsColor(fps: Int) = when {
    fps >= 50 -> Color(0xFF81C784)
    fps >= 25 -> Color(0xFFFFD54F)
    fps > 0 -> Color(0xFFE57373)
    else -> Color.White
}

@Composable
private fun FpsChart(samples: List<Int>, modifier: Modifier) {
    Canvas(modifier.background(Color(0x33FFFFFF), RoundedCornerShape(4.dp))) {
        if (samples.size < 2) return@Canvas
        val top = maxOf(60, samples.max())
        // 30 and 60 FPS guide lines.
        listOf(30, 60).filter { it <= top }.forEach { g ->
            val y = size.height * (1 - g / top.toFloat())
            drawLine(Color(0x55FFFFFF), Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        val step = size.width / 59f
        val start = size.width - step * (samples.size - 1)
        val path = Path()
        samples.forEachIndexed { i, v ->
            val x = start + i * step
            val y = size.height * (1 - v / top.toFloat())
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, fpsColor(samples.last()), style = Stroke(width = 2f))
    }
}
