package dev.verdant.feature.gamepad

import dev.verdant.controls.McOptions
import dev.verdant.controls.PadAction
import dev.verdant.controls.PadMapping
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** The controller settings the launcher and the game process share (controls/gamepad/profiles.json). */
@Serializable
data class PadSettings(
    val custom: List<PadProfile> = emptyList(),
    /** Profile id to use for each family when the instance doesn't choose one. */
    val familyDefaults: Map<PadFamily, String> = emptyMap(),
    /** Hide the on-screen touch controls while a controller is connected. */
    val hideTouchControls: Boolean = true,
    /** Show button prompts in game when a controller connects or the screen changes. */
    val showPrompts: Boolean = true,
) {
    val all get() = PadPresets.all + custom

    fun byId(id: String?): PadProfile? = id?.let { i -> all.firstOrNull { it.id == i } }

    /** The instance's own choice, then the default for the controller's family, then that family's preset. */
    fun resolve(instanceProfile: String?, family: PadFamily): PadProfile =
        byId(instanceProfile) ?: byId(familyDefaults[family]) ?: PadPresets.forFamily(family)

    fun withProfile(p: PadProfile) = copy(custom = custom.filter { it.id != p.id } + p)

    fun without(id: String) = copy(custom = custom.filter { it.id != id }, familyDefaults = familyDefaults.filterValues { it != id })

    companion object {
        /** A copy of [p] that can be edited. */
        fun copyOf(p: PadProfile, name: String) = p.copy(id = "custom:" + UUID.randomUUID(), name = name)
    }
}

/** Reads and writes [PadSettings]; a damaged file reads as the defaults, so it can't stop a launch. */
class PadProfileStore(private val file: File) {
    fun load(): PadSettings = runCatching {
        if (file.isFile) json.decodeFromString(PadSettings.serializer(), file.readText()) else PadSettings()
    }.getOrDefault(PadSettings())

    fun save(s: PadSettings) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.encodeToString(PadSettings.serializer(), s))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    companion object {
        /** The store inside the launcher's controls folder (LauncherPaths.controls). */
        fun inControls(controlsDir: File) = PadProfileStore(File(controlsDir, "gamepad/profiles.json"))

        val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true; coerceInputValues = true }
    }
}

/** A profile as GamepadInput uses it; game actions follow the player's key bindings in [options]. */
class ProfileMapping(val profile: PadProfile, private val options: McOptions?) : PadMapping {
    override fun map(code: Int, inGame: Boolean): PadAction? = profile.command(code, inGame)?.action(options)
    override val deadZone get() = profile.deadZone
    override val cameraSensitivity get() = profile.cameraSensitivity
    override val cursorSensitivity get() = profile.cursorSensitivity
    override val invertY get() = profile.invertY
}
