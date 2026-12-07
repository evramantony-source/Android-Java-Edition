package dev.verdant.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Colorize
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.FormatColorFill
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Tool row, layer switch, undo/redo and palette for a [TextureEditor]. Calls [onChange] after any
 * change so the screen can redraw (the editor itself isn't Compose state).
 */
@Composable
fun EditorControls(editor: TextureEditor, revision: Int, onChange: () -> Unit, showLayers: Boolean, modifier: Modifier = Modifier) {
    @Suppress("UNUSED_EXPRESSION") revision
    var picking by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ToolButton(Icons.Rounded.Edit, stringResource(R.string.studio_pencil), editor.tool == Tool.PENCIL) { editor.tool = Tool.PENCIL; onChange() }
            ToolButton(Icons.Rounded.CleaningServices, stringResource(R.string.studio_eraser), editor.tool == Tool.ERASER) { editor.tool = Tool.ERASER; onChange() }
            ToolButton(Icons.Rounded.FormatColorFill, stringResource(R.string.studio_fill), editor.tool == Tool.FILL) { editor.tool = Tool.FILL; onChange() }
            ToolButton(Icons.Rounded.Colorize, stringResource(R.string.studio_picker), editor.tool == Tool.PICKER) { editor.tool = Tool.PICKER; onChange() }
            ToolButton(Icons.Rounded.Flip, stringResource(R.string.studio_mirror), editor.mirror) { editor.mirror = !editor.mirror; onChange() }
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = { editor.undo(); onChange() }, enabled = editor.canUndo) { Icon(Icons.AutoMirrored.Rounded.Undo, stringResource(R.string.studio_undo)) }
            IconButton(onClick = { editor.redo(); onChange() }, enabled = editor.canRedo) { Icon(Icons.AutoMirrored.Rounded.Redo, stringResource(R.string.studio_redo)) }
        }
        if (showLayers) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(Layer.BASE to R.string.studio_layer_base, Layer.OVERLAY to R.string.studio_layer_overlay).forEachIndexed { i, (l, label) ->
                    SegmentedButton(editor.layer == l, { editor.layer = l; onChange() }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(stringResource(label)) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            val colourLabel = stringResource(R.string.studio_colour)
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(Color(editor.color)).border(2.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(8.dp))
                .semantics { contentDescription = "$colourLabel ${PixelImage.hex(editor.color)}" }.clickable { picking = true })
            (editor.recent.toList() + TextureEditor.PALETTE).distinct().forEach { c ->
                Box(Modifier.size(28.dp).clip(CircleShape).background(Color(c))
                    .border(if (c == editor.color) 2.dp else 1.dp, if (c == editor.color) MaterialTheme.colorScheme.primary else Color(0x33FFFFFF), CircleShape)
                    .semantics { contentDescription = PixelImage.hex(c) }
                    .clickable { editor.color = c; if (editor.tool == Tool.ERASER || editor.tool == Tool.PICKER) editor.tool = Tool.PENCIL; onChange() })
            }
        }
    }
    if (picking) ColourDialog(editor.color, onDismiss = { picking = false }) { editor.color = it; picking = false; onChange() }
}


@Composable
private fun ToolButton(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) =
    FilledIconToggleButton(checked = selected, onCheckedChange = { onClick() }) { Icon(icon, label) }

/** Hue, saturation and brightness sliders with a hex field. */
@Composable
fun ColourDialog(initial: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial, it) } }
    var h by remember { mutableFloatStateOf(hsv[0]) }
    var s by remember { mutableFloatStateOf(hsv[1]) }
    var v by remember { mutableFloatStateOf(hsv[2]) }
    val colour = android.graphics.Color.HSVToColor(floatArrayOf(h, s, v))
    var hex by remember(colour) { mutableStateOf(PixelImage.hex(colour)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.studio_colour_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(8.dp)).background(Color(colour)))
                Text(stringResource(R.string.studio_hue), style = MaterialTheme.typography.labelMedium)
                Slider(h, { h = it }, valueRange = 0f..360f)
                Text(stringResource(R.string.studio_saturation), style = MaterialTheme.typography.labelMedium)
                Slider(s, { s = it })
                Text(stringResource(R.string.studio_brightness), style = MaterialTheme.typography.labelMedium)
                Slider(v, { v = it })
                OutlinedTextField(hex, { t ->
                    hex = t
                    PixelImage.parseHex(t)?.let { c -> val a = FloatArray(3); android.graphics.Color.colorToHSV(c, a); h = a[0]; s = a[1]; v = a[2] }
                }, label = { Text(stringResource(R.string.studio_hex)) }, singleLine = true, modifier = Modifier.padding(top = 4.dp))
            }
        },
        confirmButton = { TextButton({ onPick(colour) }) { Text(stringResource(R.string.studio_done)) } },
    )
}
