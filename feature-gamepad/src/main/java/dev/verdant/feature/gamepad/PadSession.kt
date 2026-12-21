package dev.verdant.feature.gamepad

import android.content.Context
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.verdant.controls.GamepadInput
import dev.verdant.controls.McOptions
import dev.verdant.controls.PadMapping

/**
 * Controller presets in the game process: notices controllers connecting and disconnecting,
 * picks the profile for the instance and the controller's family, and gives GamepadInput the
 * mapping. Every failure here falls back to the generic preset; nothing in it can stop the game.
 */
class PadSession(
    context: Context,
    private val store: PadProfileStore,
    private val instanceProfile: String?,
    private val options: McOptions?,
    /** A controller connected ([connected] true) or the last one went away (false). */
    private val onChange: (pad: ActivePad?, connected: Boolean) -> Unit,
) : InputManager.InputDeviceListener {
    data class ActivePad(val deviceId: Int, val name: String, val family: PadFamily, val profile: PadProfile)

    private val input = context.applicationContext.getSystemService(InputManager::class.java)
    private val pads = LinkedHashMap<Int, ActivePad>()

    var settings by mutableStateOf(store.load())
        private set

    /** The controller used last, or null when none is connected. */
    var active by mutableStateOf<ActivePad?>(null)
        private set

    private var cached: ProfileMapping? = null

    /** The mapping for GamepadInput: the active controller's profile, or the generic one. */
    val mapping: PadMapping
        get() {
            val p = active?.profile ?: settings.resolve(instanceProfile, PadFamily.GENERIC)
            return cached?.takeIf { it.profile == p } ?: ProfileMapping(p, options).also { cached = it }
        }

    fun start() {
        runCatching { input?.registerInputDeviceListener(this, Handler(Looper.getMainLooper())) }
        runCatching { input?.inputDeviceIds?.forEach { add(it, announce = false) } }
        active = pads.values.lastOrNull()
        active?.let { onChange(it, true) }
    }

    fun stop() {
        runCatching { input?.unregisterInputDeviceListener(this) }
    }

    /** Re-reads the profiles (they may have been edited in the launcher). */
    fun reload() {
        settings = store.load()
        pads.replaceAll { _, p -> p.copy(profile = settings.resolve(instanceProfile, p.family)) }
        active = active?.let { pads[it.deviceId] ?: it.copy(profile = settings.resolve(instanceProfile, it.family)) }
    }

    /** An event came from [device]: switch to it if it is another controller. */
    fun noteDevice(device: InputDevice?) {
        val d = device ?: return
        if (active?.deviceId == d.id) return
        val p = pads[d.id] ?: if (isController(d)) describe(d).also { pads[d.id] = it } else return
        active = p
    }

    override fun onInputDeviceAdded(deviceId: Int) { add(deviceId, announce = true) }

    override fun onInputDeviceRemoved(deviceId: Int) {
        if (pads.remove(deviceId) == null) return
        if (active?.deviceId == deviceId) active = pads.values.lastOrNull()
        onChange(active, active != null)
    }

    override fun onInputDeviceChanged(deviceId: Int) {
        val d = runCatching { InputDevice.getDevice(deviceId) }.getOrNull() ?: return
        if (isController(d)) pads[deviceId] = describe(d)
    }

    /** CI: pretend a controller of [family] connected (null = it disconnected). */
    fun simulate(family: PadFamily?) {
        if (family == null) onInputDeviceRemoved(SIMULATED)
        else {
            val p = ActivePad(SIMULATED, "Simulated ${family.name.lowercase()} controller", family, settings.resolve(instanceProfile, family))
            pads[SIMULATED] = p
            active = p
            onChange(p, true)
        }
    }

    private fun add(deviceId: Int, announce: Boolean) {
        val d = runCatching { InputDevice.getDevice(deviceId) }.getOrNull() ?: return
        if (!isController(d)) return
        val p = describe(d)
        pads[deviceId] = p
        if (announce) { active = p; onChange(p, true) }
    }

    private fun describe(d: InputDevice): ActivePad {
        val family = PadDetect.family(d.vendorId, d.name)
        return ActivePad(d.id, d.name ?: "Controller", family, settings.resolve(instanceProfile, family))
    }

    companion object {
        const val SIMULATED = -1000

        /** A real external controller: gamepad or joystick source with face buttons, not a virtual device. */
        fun isController(d: InputDevice): Boolean = runCatching {
            !d.isVirtual && GamepadInput.isPad(d.sources) &&
                d.hasKeys(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B).any { it }
        }.getOrDefault(false)
    }
}
