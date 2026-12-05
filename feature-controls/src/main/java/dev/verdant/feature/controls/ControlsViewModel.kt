package dev.verdant.feature.controls

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.movtery.layer_controller.layout.ControlLayout
import com.movtery.layer_controller.observable.ObservableControlLayout
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.verdant.controls.LayoutEntry
import dev.verdant.controls.LayoutStore
import dev.verdant.core.model.ControlSettings
import dev.verdant.core.settings.ControlSettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/** The layout being edited: its file and the editable model. */
class EditingLayout(val fileName: String, val layout: ObservableControlLayout)

@HiltViewModel
class ControlsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: ControlSettingsStore,
    private val layouts: LayoutStore,
) : ViewModel() {
    val settings: StateFlow<ControlSettings> = store.state

    private val _entries = MutableStateFlow<List<LayoutEntry>>(emptyList())
    val entries: StateFlow<List<LayoutEntry>> = _entries.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _editing = MutableStateFlow<EditingLayout?>(null)
    val editing: StateFlow<EditingLayout?> = _editing.asStateFlow()

    val gyroAvailable: Boolean =
        (context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null

    init { refresh() }

    /** Re-reads layouts and settings; the game process may have changed either. */
    fun refresh() {
        viewModelScope.launch {
            _entries.value = withContext(Dispatchers.IO) { store.reload(); layouts.list() }
        }
    }

    fun update(change: (ControlSettings) -> ControlSettings) {
        viewModelScope.launch(Dispatchers.IO) { store.update(change) }
    }

    fun clearMessage() { _message.value = null }

    private fun work(block: suspend () -> Unit) = viewModelScope.launch {
        try { withContext(Dispatchers.IO) { block() } } catch (e: Exception) { _message.value = e.message ?: e.javaClass.simpleName }
        refresh()
    }

    fun setDefault(name: String) = update { it.copy(layout = if (name == LayoutStore.DEFAULT) "" else name) }

    fun create(title: String, layerName: String, edit: Boolean) = work {
        val name = layouts.create(title.ifBlank { "Layout" }, layerName)
        if (edit) open(name)
    }

    fun duplicate(name: String) = work { layouts.duplicate(name) }

    fun delete(name: String) = work {
        layouts.delete(name)
        if (store.current.layout == name) store.update { it.copy(layout = "") }
    }

    fun import(uri: Uri, displayName: String?, importedText: (String) -> String) = work {
        val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: error("Can't open the file.")
        val name = layouts.import(text, displayName ?: "layout.json")
        _message.value = importedText(name)
    }

    fun export(name: String, uri: Uri) = work {
        context.contentResolver.openOutputStream(uri)?.use { out -> layouts.file(name).inputStream().use { it.copyTo(out) } }
            ?: error("Can't write the file.")
    }

    fun file(name: String): File = layouts.file(name)

    fun edit(name: String) = work { open(name) }

    private suspend fun open(name: String) {
        val (file, layout) = layouts.load(name)
        _editing.value = EditingLayout(file, ObservableControlLayout(layout))
    }

    suspend fun saveEditing(layout: ControlLayout) {
        val e = _editing.value ?: return
        withContext(Dispatchers.IO) { layouts.save(e.fileName, layout) }
    }

    fun closeEditor() { _editing.value = null; refresh() }
}
