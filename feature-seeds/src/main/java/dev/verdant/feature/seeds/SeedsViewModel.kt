package dev.verdant.feature.seeds

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.home.SavedSeed
import dev.verdant.core.home.SeedBook
import dev.verdant.core.home.Worlds
import dev.verdant.core.model.Instance
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.core.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class Msg(@StringRes val id: Int, val args: List<Any> = emptyList())

data class SeedsUi(val busy: Boolean = false, val message: Msg? = null, val seeds: List<SavedSeed> = emptyList())

@HiltViewModel
class SeedsViewModel @Inject constructor(
    paths: LauncherPaths,
    private val instances: InstanceRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val book = SeedBook(File(paths.root, "home"))
    private val _ui = MutableStateFlow(SeedsUi())
    val ui: StateFlow<SeedsUi> = _ui.asStateFlow()
    val instanceList: StateFlow<List<Instance>> = instances.instances.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init { viewModelScope.launch(Dispatchers.IO) { instances.reload(); load() } }

    private fun load() = _ui.update { it.copy(seeds = book.all().sortedByDescending { s -> s.createdAt }) }
    fun dismissMessage() = _ui.update { it.copy(message = null) }

    /** Saves [text] as the game would read it (blank text picks a random seed). */
    fun save(existing: SavedSeed?, text: String, note: String, version: String) = run {
        val value = Worlds.parseSeed(text)
        val shown = text.trim().ifEmpty { value.toString() }
        book.save((existing ?: SavedSeed(text = shown, value = value)).copy(text = shown, value = value, note = note.trim(), version = version.trim().ifEmpty { null }))
        load()
    }

    fun delete(s: SavedSeed) = run { book.delete(s.id); load() }

    /**
     * Makes a new world from [seed] in [instance]; with [play], starts the instance straight into it
     * ([onPlay] on the main thread with the world's folder name).
     */
    fun createWorld(seed: SavedSeed, instance: Instance, name: String, gameMode: Int, hardcore: Boolean, play: Boolean, onPlay: (String, String) -> Unit) = run {
        val folder = Worlds.createSeedWorld(instances.gameDirFor(instance, settings.current().game), name.ifBlank { seed.note.ifBlank { "Seed ${seed.text}" } }, seed.value, gameMode, hardcore)
        _ui.update { it.copy(message = Msg(R.string.seeds_created, listOf(folder.name, instance.name))) }
        if (play) withContext(Dispatchers.Main) { onPlay(instance.id, folder.name) }
    }

    private fun run(block: suspend () -> Unit) = viewModelScope.launch(Dispatchers.IO) {
        _ui.update { it.copy(busy = true) }
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            _ui.update { it.copy(message = Msg(R.string.seeds_failed, listOf(e.message ?: e.toString()))) }
        } finally { _ui.update { it.copy(busy = false) } }
    }
}
