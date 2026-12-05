package dev.verdant.feature.controls

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.movtery.layer_controller.ControlEditorLayer
import com.movtery.layer_controller.data.ButtonSize
import com.movtery.layer_controller.data.CenterPosition
import com.movtery.layer_controller.data.DefaultDirectionEvents
import com.movtery.layer_controller.data.DefaultLockEvents
import com.movtery.layer_controller.data.JoystickData
import com.movtery.layer_controller.data.NormalData
import com.movtery.layer_controller.data.TextData
import com.movtery.layer_controller.data.VisibilityType
import com.movtery.layer_controller.data.createAdaptiveButtonSize
import com.movtery.layer_controller.data.lang.createTranslatable
import com.movtery.layer_controller.event.ClickEvent
import com.movtery.layer_controller.layout.ControlLayout
import com.movtery.layer_controller.layout.createNewLayer
import com.movtery.layer_controller.observable.ObservableControlLayer
import com.movtery.layer_controller.observable.ObservableControlLayout
import com.movtery.layer_controller.observable.ObservableJoystickData
import com.movtery.layer_controller.observable.ObservableNormalData
import com.movtery.layer_controller.observable.ObservableTextData
import com.movtery.layer_controller.observable.ObservableWidget
import com.movtery.layer_controller.observable.cloneJoystick
import com.movtery.layer_controller.observable.cloneNormal
import com.movtery.layer_controller.observable.cloneText
import com.movtery.layer_controller.utils.snap.SnapMode
import dev.verdant.ui.components.ChoiceRow
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.SettingRow
import dev.verdant.ui.components.SliderRow
import dev.verdant.ui.components.SwitchRow
import kotlinx.coroutines.launch
import kotlin.random.Random

/** A fresh widget id in upstream's format (18 random letters and digits). */
internal fun newWidgetId(): String {
    val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
    return (1..18).map { chars[Random.nextInt(chars.length)] }.joinToString("")
}

private enum class Panel { NONE, WIDGET, LAYERS, INFO }

/**
 * Full-screen layout editor on LayerController's editor canvas: drag to move, corner handles
 * to resize, a side panel for the selected widget's label, keys, behaviour and size, and a
 * layer panel. [onSave] writes the packed layout; [onExit] leaves the editor. In game, a
 * see-through [background] shows the game behind the layout.
 */
@Composable
fun LayoutEditor(
    layout: ObservableControlLayout,
    onSave: suspend (ControlLayout) -> Unit,
    onExit: () -> Unit,
    background: Color = Color(0xFF1B1D1F),
) {
    val scope = rememberCoroutineScope()
    var baseline by remember(layout) { mutableStateOf(layout.pack()) }
    var selected by remember { mutableStateOf<ObservableWidget?>(null) }
    var selectedIn by remember { mutableStateOf<ObservableControlLayer?>(null) }
    var currentLayer by remember { mutableStateOf<ObservableControlLayer?>(null) }
    var panel by remember { mutableStateOf(Panel.NONE) }
    var snap by remember { mutableStateOf(true) }
    var confirmExit by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val layers by layout.layers.collectAsState()
    val saved = stringResource(R.string.e_saved)
    val noLayer = stringResource(R.string.e_no_layer)
    val resources = androidx.compose.ui.platform.LocalResources.current
    val density = LocalDensity.current

    fun save(then: () -> Unit = {}) = scope.launch {
        val packed = layout.pack()
        runCatching { onSave(packed) }
            .onSuccess { baseline = packed; message = saved; then() }
            .onFailure { message = it.message ?: it.javaClass.simpleName }
    }
    fun tryExit() { if (baseline.isModified(layout.pack())) confirmExit = true else onExit() }
    fun target(): ObservableControlLayer? = (currentLayer?.takeIf { it in layers } ?: layers.firstOrNull()).also { if (it == null) message = noLayer }

    BackHandler {
        when {
            panel != Panel.NONE -> panel = Panel.NONE
            selected != null -> selected = null
            else -> tryExit()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(background)) {
        val screenHeight = constraints.maxHeight
        fun adaptiveSize(type: ButtonSize.Type = ButtonSize.Type.Percentage) =
            createAdaptiveButtonSize(referenceLength = screenHeight, type = type, density = density.density)

        ControlEditorLayer(
            observedLayout = layout,
            selectedWidget = selected,
            onButtonTap = { w, l -> selected = w; selectedIn = l; currentLayer = l },
            onBackgroundClick = { selected = null; if (panel == Panel.WIDGET) panel = Panel.NONE },
            floatingButtons = {
                FloatingAction(Icons.Edit) { panel = Panel.WIDGET }
                FloatingAction(Icons.Copy) {
                    val l = selectedIn ?: return@FloatingAction
                    when (val w = selected) {
                        is ObservableNormalData -> w.cloneNormal().also { l.addNormalButton(it); selected = it }
                        is ObservableTextData -> w.cloneText().also { l.addTextBox(it); selected = it }
                        is ObservableJoystickData -> w.cloneJoystick().also { l.addJoystickButton(it); selected = it }
                    }
                }
                FloatingAction(Icons.Delete) {
                    val l = selectedIn ?: return@FloatingAction
                    when (val w = selected) {
                        is ObservableNormalData -> l.removeNormalButton(w.uuid)
                        is ObservableTextData -> l.removeTextBox(w.uuid)
                        is ObservableJoystickData -> l.removeJoystickButton(w.uuid)
                    }
                    selected = null
                    if (panel == Panel.WIDGET) panel = Panel.NONE
                }
            },
            enableSnap = snap,
            snapInAllLayers = false,
            snapMode = SnapMode.Local,
            isDark = true,
        )

        // Toolbar, top centre.
        val addButton = stringResource(R.string.e_add_button)
        val addText = stringResource(R.string.e_add_text)
        Row(
            Modifier.align(Alignment.TopCenter).padding(top = 8.dp)
                .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f), RoundedCornerShape(50))
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolButton(Icons.Add, addButton) {
                val l = target() ?: return@ToolButton
                val w = ObservableNormalData(NormalData(
                    text = createTranslatable(default = addButton), uuid = newWidgetId(), position = CenterPosition,
                    buttonSize = adaptiveSize(), visibilityType = VisibilityType.ALWAYS,
                    isSwipple = false, isPenetrable = false, isToggleable = false,
                ))
                l.addNormalButton(w); selected = w; selectedIn = l
            }
            ToolButton(Icons.Text, addText) {
                val l = target() ?: return@ToolButton
                val w = ObservableTextData(TextData(
                    text = createTranslatable(default = addText), uuid = newWidgetId(), position = CenterPosition,
                    buttonSize = adaptiveSize(ButtonSize.Type.WrapContent), visibilityType = VisibilityType.ALWAYS,
                ))
                l.addTextBox(w); selected = w; selectedIn = l
            }
            ToolButton(Icons.Gamepad, stringResource(R.string.e_add_joystick)) {
                val l = target() ?: return@ToolButton
                val w = ObservableJoystickData(JoystickData(
                    uuid = newWidgetId(), position = CenterPosition, sizeType = ButtonSize.Type.Percentage,
                    visibilityType = VisibilityType.ALWAYS, directionEvents = DefaultDirectionEvents, lockEvents = DefaultLockEvents,
                ))
                l.addJoystickButton(w); selected = w; selectedIn = l
            }
            ToolButton(Icons.Layers, stringResource(R.string.e_layers)) { panel = if (panel == Panel.LAYERS) Panel.NONE else Panel.LAYERS }
            ToolButton(Icons.Info, stringResource(R.string.e_layout_info)) { panel = Panel.INFO }
            ToolButton(if (snap) Icons.Grid else Icons.Cut, stringResource(R.string.e_snap)) { snap = !snap }
            ToolButton(Icons.Save, stringResource(R.string.e_save)) { save() }
            ToolButton(Icons.Close, stringResource(R.string.e_exit)) { tryExit() }
        }

        if (selected == null && panel == Panel.NONE) Text(
            stringResource(R.string.e_select_hint),
            Modifier.align(Alignment.BottomCenter).padding(12.dp)
                .background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
            color = Color.White, style = MaterialTheme.typography.bodySmall,
        )

        message?.let { m ->
            Text(
                m, Modifier.align(Alignment.BottomStart).padding(12.dp)
                    .background(MaterialTheme.colorScheme.inverseSurface, RoundedCornerShape(8.dp))
                    .clickable { message = null }.padding(horizontal = 12.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.inverseOnSurface,
            )
            androidx.compose.runtime.LaunchedEffect(m) { kotlinx.coroutines.delay(2500); message = null }
        }

        if (panel == Panel.WIDGET || panel == Panel.LAYERS) SidePanel(Modifier.align(Alignment.CenterEnd)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (panel == Panel.LAYERS) R.string.e_layers else R.string.e_title),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 16.dp),
                )
                IconButton(onClick = { panel = Panel.NONE }) { Icon(Icons.Close, null) }
            }
            if (panel == Panel.LAYERS) LayersPanel(layout, layers, currentLayer, onSelect = { currentLayer = it }, layerName = { n -> resources.getString(R.string.e_layer_n, n) })
            else when (val w = selected) {
                is ObservableNormalData -> NormalButtonProps(w, layout, layers)
                is ObservableTextData -> TextBoxProps(w, layout)
                is ObservableJoystickData -> JoystickProps(w, layout)
                else -> Unit
            }
        }
    }

    if (panel == Panel.INFO) InfoDialog(layout) { panel = Panel.NONE }
    if (confirmExit) AlertDialog(
        onDismissRequest = { confirmExit = false },
        text = { Text(stringResource(R.string.e_unsaved)) },
        confirmButton = { TextButton(onClick = { confirmExit = false; save(onExit) }) { Text(stringResource(R.string.e_save)) } },
        dismissButton = {
            Row {
                TextButton(onClick = { confirmExit = false; onExit() }) { Text(stringResource(R.string.e_discard)) }
                TextButton(onClick = { confirmExit = false }) { Text(stringResource(R.string.c_cancel)) }
            }
        },
    )
}

@Composable
private fun RowScope.FloatingAction(icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) =
    FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(36.dp)) { Icon(icon, null, Modifier.size(18.dp)) }

@Composable
private fun ToolButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) =
    IconButton(onClick = onClick) { Icon(icon, label) }

@Composable
private fun SidePanel(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier.fillMaxHeight().width(340.dp).padding(8.dp),
        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 4.dp,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) { content() }
    }
}

@Composable
private fun visibilityOptions() = listOf(
    VisibilityType.ALWAYS to stringResource(R.string.e_vis_always),
    VisibilityType.IN_GAME to stringResource(R.string.e_vis_game),
    VisibilityType.IN_MENU to stringResource(R.string.e_vis_menu),
)

@Composable
private fun LabelField(text: String, onChange: (String) -> Unit) = OutlinedTextField(
    text, onChange, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    label = { Text(stringResource(R.string.e_label)) }, singleLine = true, shape = MaterialTheme.shapes.small,
)

@Composable
private fun StyleChoice(current: String?, styles: List<Pair<String, String>>, onPick: (String?) -> Unit) {
    if (styles.isEmpty()) return
    ChoiceRow(stringResource(R.string.e_style), current ?: "", listOf("" to stringResource(R.string.e_style_default)) + styles, { onPick(it.ifEmpty { null }) })
}

/** Size controls for buttons and text boxes. Percent sizes are hundredths of a percent of the reference side. */
@Composable
private fun SizeProps(size: ButtonSize, onChange: (ButtonSize) -> Unit) {
    ChoiceRow(stringResource(R.string.e_size), size.type, listOf(
        ButtonSize.Type.Percentage to "%", ButtonSize.Type.Dp to "dp", ButtonSize.Type.WrapContent to "Auto",
    ), { onChange(size.copy(type = it)) })
    when (size.type) {
        ButtonSize.Type.Percentage -> {
            SliderRow(stringResource(R.string.e_width), size.widthPercentage / 10, 10..1000, { onChange(size.copy(widthPercentage = (it * 10).coerceIn(100, 10000))) }, format = { "${it / 10f}%" })
            SliderRow(stringResource(R.string.e_height), size.heightPercentage / 10, 10..1000, { onChange(size.copy(heightPercentage = (it * 10).coerceIn(100, 10000))) }, format = { "${it / 10f}%" })
        }
        ButtonSize.Type.Dp -> {
            SliderRow(stringResource(R.string.e_width), size.widthDp.toInt(), 5..400, { onChange(size.copy(widthDp = it.toFloat())) }, format = { "$it dp" })
            SliderRow(stringResource(R.string.e_height), size.heightDp.toInt(), 5..400, { onChange(size.copy(heightDp = it.toFloat())) }, format = { "$it dp" })
        }
        ButtonSize.Type.WrapContent -> Unit
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NormalButtonProps(w: ObservableNormalData, layout: ObservableControlLayout, layers: List<ObservableControlLayer>) {
    var picking by remember { mutableStateOf(false) }
    var layerEvent by remember { mutableStateOf<ClickEvent.Type?>(null) }
    var sendText by remember { mutableStateOf(false) }
    val styles by layout.styles.collectAsState()
    LabelField(w.text.default) { w.text.default = it }

    Text(stringResource(R.string.e_events), Modifier.padding(start = 16.dp, top = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        w.clickEvents.forEach { e ->
            val label = when {
                e.isAboutLayers() -> {
                    val name = layers.firstOrNull { it.uuid == e.key }?.name ?: e.key
                    when (e.type) {
                        ClickEvent.Type.ShowLayer -> "+ $name"
                        ClickEvent.Type.HideLayer -> "− $name"
                        else -> "⇄ $name"
                    }
                }
                e.type == ClickEvent.Type.SendText -> "“${e.key}”"
                else -> eventLabel(e)
            }
            InputChip(selected = false, onClick = { w.removeEvent(e) }, label = { Text(label) }, trailingIcon = { Icon(Icons.Close, null, Modifier.size(16.dp)) })
        }
    }
    FlowRow(Modifier.padding(horizontal = 8.dp)) {
        TextButton(onClick = { picking = true }) { Text(stringResource(R.string.e_add_key)) }
        TextButton(onClick = { layerEvent = ClickEvent.Type.SwitchLayer }) { Text(stringResource(R.string.e_add_layer_event)) }
        TextButton(onClick = { layerEvent = ClickEvent.Type.ShowLayer }) { Text(stringResource(R.string.e_show_layer_event)) }
        TextButton(onClick = { layerEvent = ClickEvent.Type.HideLayer }) { Text(stringResource(R.string.e_hide_layer_event)) }
        TextButton(onClick = { sendText = true }) { Text(stringResource(R.string.e_send_text)) }
    }
    HorizontalDivider(Modifier.padding(vertical = 4.dp))
    SwitchRow(stringResource(R.string.e_toggle), w.isToggleable, { w.isToggleable = it })
    SwitchRow(stringResource(R.string.e_swipple), w.isSwipple, { w.isSwipple = it })
    SwitchRow(stringResource(R.string.e_penetrable), w.isPenetrable, { w.isPenetrable = it })
    ChoiceRow(stringResource(R.string.e_visibility), w.visibilityType, visibilityOptions(), { w.visibilityType = it })
    SwitchRow(stringResource(R.string.e_bold), w.textBold, { w.textBold = it })
    SizeProps(w.buttonSize) { w.buttonSize = it }
    StyleChoice(w.buttonStyle, styles.map { it.uuid to it.name }) { w.buttonStyle = it }

    if (picking) KeyPickerDialog(onDismiss = { picking = false }) { w.addEvent(it) }
    layerEvent?.let { type ->
        AlertDialog(
            onDismissRequest = { layerEvent = null },
            title = { Text(stringResource(R.string.e_layers)) },
            text = {
                Column {
                    layers.forEach { l ->
                        SettingRow(l.name.ifBlank { l.uuid }, onClick = { w.addEvent(ClickEvent(type, l.uuid)); layerEvent = null })
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { layerEvent = null }) { Text(stringResource(R.string.c_cancel)) } },
        )
    }
    if (sendText) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { sendText = false },
            title = { Text(stringResource(R.string.e_send_text)) },
            text = { OutlinedTextField(text, { text = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    if (text.isNotEmpty()) {
                        // A button sends at most one text (upstream keeps the first).
                        w.removeAllEvent(ClickEvent.Type.SendText)
                        w.addEvent(ClickEvent(ClickEvent.Type.SendText, text))
                    }
                    sendText = false
                }) { Text(stringResource(R.string.c_ok)) }
            },
            dismissButton = { TextButton(onClick = { sendText = false }) { Text(stringResource(R.string.c_cancel)) } },
        )
    }
}

@Composable
private fun TextBoxProps(w: ObservableTextData, layout: ObservableControlLayout) {
    val styles by layout.styles.collectAsState()
    LabelField(w.text.default) { w.text.default = it }
    ChoiceRow(stringResource(R.string.e_visibility), w.visibilityType, visibilityOptions(), { w.visibilityType = it })
    SwitchRow(stringResource(R.string.e_bold), w.textBold, { w.textBold = it })
    SizeProps(w.buttonSize) { w.buttonSize = it }
    StyleChoice(w.buttonStyle, styles.map { it.uuid to it.name }) { w.buttonStyle = it }
}

@Composable
private fun JoystickProps(w: ObservableJoystickData, layout: ObservableControlLayout) {
    val styles by layout.joystickStyles.collectAsState()
    ChoiceRow(stringResource(R.string.e_visibility), w.visibilityType, visibilityOptions(), { w.visibilityType = it })
    if (w.sizeType == ButtonSize.Type.Dp) SliderRow(stringResource(R.string.e_size), w.sizeDp.toInt(), 20..400, { w.sizeDp = it.toFloat() }, format = { "$it dp" })
    else SliderRow(stringResource(R.string.e_size), w.sizePercentage / 10, 200..1000, { w.sizePercentage = it * 10 }, format = { "${it / 10f}%" })
    SwitchRow(stringResource(R.string.e_lock), w.canLock, { w.canLock = it })
    SliderRow(stringResource(R.string.e_dead_zone), (w.deadZoneRatio * 100).toInt(), 0..90, { w.deadZoneRatio = it / 100f }, step = 5, format = { "$it%" })
    StyleChoice(w.joystickStyleId, styles.map { it.uuid to it.name }) { w.joystickStyleId = it }
}

@Composable
private fun LayersPanel(
    layout: ObservableControlLayout,
    layers: List<ObservableControlLayer>,
    current: ObservableControlLayer?,
    onSelect: (ObservableControlLayer) -> Unit,
    layerName: (Int) -> String,
) {
    TextButton(onClick = { onSelect(layout.addLayer(createNewLayer(layerName(layers.size + 1)))) }, Modifier.padding(horizontal = 8.dp)) {
        Icon(Icons.Add, null); Text(stringResource(R.string.e_add_layer))
    }
    layers.forEachIndexed { i, l ->
        val isCurrent = l == current || (current == null && i == 0)
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                .background(if (isCurrent) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, RoundedCornerShape(12.dp))
                .clickable { onSelect(l) }.padding(vertical = 4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    l.name, { l.name = it }, Modifier.weight(1f).padding(start = 8.dp),
                    singleLine = true, label = { Text(stringResource(R.string.e_layer_name)) }, shape = MaterialTheme.shapes.small,
                )
                IconButton(onClick = { l.editorHide = !l.editorHide }) { Icon(if (l.editorHide) Icons.Hidden else Icons.Visible, stringResource(R.string.e_layer_visible)) }
            }
            Row {
                TextButton(onClick = { if (i > 0) layout.reorder(i, i - 1) }, enabled = i > 0) { Text(stringResource(R.string.e_move_up)) }
                TextButton(onClick = { if (i < layers.size - 1) layout.reorder(i, i + 1) }, enabled = i < layers.size - 1) { Text(stringResource(R.string.e_move_down)) }
                IconButton(onClick = { layout.removeLayer(l.uuid) }) { Icon(Icons.Delete, stringResource(R.string.c_delete)) }
            }
            if (isCurrent) {
                ChoiceRow(stringResource(R.string.e_visibility), l.visibilityType, visibilityOptions(), { l.visibilityType = it })
                SwitchRow(stringResource(R.string.e_hide_mouse), l.hideWhenMouse, { l.hideWhenMouse = it })
                SwitchRow(stringResource(R.string.e_hide_gamepad), l.hideWhenGamepad, { l.hideWhenGamepad = it })
                if (i < layers.size - 1) TextButton(onClick = { layout.mergeDownward(l) }, Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.e_merge_down)) }
            }
        }
    }
}

@Composable
private fun InfoDialog(layout: ObservableControlLayout, onDismiss: () -> Unit) {
    val info = layout.info
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.e_layout_info)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(info.name.default, { info.name.default = it }, label = { Text(stringResource(R.string.c_name)) }, singleLine = true)
                OutlinedTextField(info.author.default, { info.author.default = it }, label = { Text(stringResource(R.string.e_author)) }, singleLine = true)
                OutlinedTextField(info.versionName, { info.versionName = it }, label = { Text(stringResource(R.string.e_version)) }, singleLine = true)
                OutlinedTextField(info.description.default, { info.description.default = it }, label = { Text(stringResource(R.string.e_description)) }, minLines = 2)
                Text(stringResource(R.string.c_layout_compat), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.c_ok)) } },
    )
}
