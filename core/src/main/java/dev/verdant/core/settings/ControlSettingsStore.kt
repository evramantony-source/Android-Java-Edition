package dev.verdant.core.settings

import dev.verdant.core.install.LenientJson
import dev.verdant.core.model.ControlSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.RandomAccessFile

/**
 * Control settings in `controls/settings.json`. The launcher and the game run in different
 * processes, so every write re-reads the file under a file lock and applies the change to the
 * newest copy. Reads of a missing or broken file give the defaults.
 */
class ControlSettingsStore(private val dir: File) {
    private val file get() = File(dir, "settings.json")
    private val _state = MutableStateFlow(read())
    val state: StateFlow<ControlSettings> = _state.asStateFlow()

    val current: ControlSettings get() = _state.value

    /** Re-reads the file, e.g. when the launcher comes back from the game. */
    fun reload(): ControlSettings = read().also { _state.value = it }

    @Synchronized
    fun update(change: (ControlSettings) -> ControlSettings): ControlSettings {
        dir.mkdirs()
        RandomAccessFile(File(dir, ".settings.lock"), "rw").use { raf ->
            raf.channel.lock().use {
                val next = change(read())
                val tmp = File(dir, "settings.json.tmp")
                tmp.writeText(LenientJson.encodeToString(ControlSettings.serializer(), next))
                if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
                _state.value = next
                return next
            }
        }
    }

    private fun read(): ControlSettings =
        runCatching { LenientJson.decodeFromString(ControlSettings.serializer(), file.readText()) }.getOrDefault(ControlSettings())
}
