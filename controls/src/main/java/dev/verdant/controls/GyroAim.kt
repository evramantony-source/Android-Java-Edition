package dev.verdant.controls

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import dev.verdant.core.model.ControlSettings

/**
 * Gyroscope aiming (Zalith's GyroscopeReader): while the game hides the cursor, turning the
 * phone turns the camera. Rotation rates are mapped to screen axes for the current display
 * rotation, optionally averaged over the last few readings.
 */
class GyroAim(
    context: Context,
    private val settings: () -> ControlSettings,
    private val rotation: () -> Int,
    private val onDelta: (dx: Float, dy: Float) -> Unit,
) : SensorEventListener {
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gyro: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private var last = 0L
    private val history = ArrayDeque<Pair<Float, Float>>()
    private var running = false
    private var periodUs = 0

    val available get() = gyro != null

    /** Starts reading, or re-registers when the sample rate setting changed. */
    fun start() {
        if (gyro == null) return
        val period = settings().gyroSampleMs.coerceIn(5, 50) * 1000
        if (running && period == periodUs) return
        if (running) sensors.unregisterListener(this)
        running = true; periodUs = period; last = 0L; history.clear()
        sensors.registerListener(this, gyro, period)
    }

    fun stop() {
        if (!running) return
        running = false
        sensors.unregisterListener(this)
    }

    override fun onSensorChanged(e: SensorEvent) {
        val t = e.timestamp
        if (last == 0L) { last = t; return }
        val dt = (t - last) / 1_000_000_000f
        last = t
        if (dt <= 0f || dt > 0.25f) return
        val s = settings()
        var (dx, dy) = screenRates(rotation(), e.values[0], e.values[1])
        if (s.gyroSmoothing) {
            history.addLast(dx to dy)
            while (history.size > 4) history.removeFirst()
            dx = history.map { it.first }.average().toFloat()
            dy = history.map { it.second }.average().toFloat()
        }
        val k = PIXELS_PER_RADIAN * s.gyroSensitivity / 100f * dt
        onDelta((if (s.gyroInvertX) -dx else dx) * k, (if (s.gyroInvertY) -dy else dy) * k)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    companion object {
        /** Camera movement for one radian of rotation at 100 % sensitivity. */
        const val PIXELS_PER_RADIAN = 900f

        /**
         * Turns device rotation rates (rad/s about the device's x and y axes) into look
         * rates along the screen, like looking through a window: turning left looks left,
         * tilting the top towards you looks up. Both landscape directions are handled
         * (upstream uses the raw axes and leaves the other direction to the invert toggles).
         */
        fun screenRates(displayRotation: Int, wx: Float, wy: Float): Pair<Float, Float> = when (displayRotation) {
            Surface.ROTATION_90 -> -wx to wy
            Surface.ROTATION_270 -> wx to -wy
            Surface.ROTATION_180 -> wy to wx
            else -> -wy to -wx
        }
    }
}
