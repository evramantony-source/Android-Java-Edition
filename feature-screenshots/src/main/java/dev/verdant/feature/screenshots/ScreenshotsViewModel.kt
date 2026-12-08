package dev.verdant.feature.screenshots

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.verdant.core.model.Instance
import dev.verdant.core.repo.InstanceFiles
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.core.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class Msg(@StringRes val id: Int, val args: List<Any> = emptyList())

/** One screenshot and the instance it was taken in. */
data class Shot(val file: File, val instance: Instance)

data class ShotsUi(val shots: List<Shot>? = null, val filter: String? = null, val message: Msg? = null)

@HiltViewModel
class ScreenshotsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val instances: InstanceRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val _ui = MutableStateFlow(ShotsUi())
    val ui: StateFlow<ShotsUi> = _ui.asStateFlow()

    init { refresh() }

    fun dismissMessage() = _ui.update { it.copy(message = null) }
    fun setFilter(id: String?) = _ui.update { it.copy(filter = id) }

    fun refresh() = viewModelScope.launch(Dispatchers.IO) {
        val global = settings.current().game
        val all = instances.reload().flatMap { inst -> InstanceFiles.screenshots(instances.gameDirFor(inst, global)).map { Shot(it, inst) } }
            .distinctBy { it.file.canonicalPath }.sortedByDescending { it.file.lastModified() }
        _ui.update { it.copy(shots = all) }
    }

    fun delete(s: Shot) = viewModelScope.launch(Dispatchers.IO) {
        if (s.file.delete()) _ui.update { u -> u.copy(shots = u.shots?.filterNot { it.file == s.file }) }
    }

    /** Copies the screenshot into the app's own folder (as Settings does) and makes it the background. */
    fun setAsBackground(s: Shot) = viewModelScope.launch(Dispatchers.IO) {
        try {
            val dir = File(context.filesDir, "appearance").also { it.mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val target = File(dir, "background-${System.currentTimeMillis()}")
            s.file.copyTo(target)
            settings.update { it.copy(backgroundImage = target.absolutePath) }
            _ui.update { it.copy(message = Msg(R.string.shots_background_set)) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            _ui.update { it.copy(message = Msg(R.string.shots_failed, listOf(e.message ?: e.toString()))) }
        }
    }
}
