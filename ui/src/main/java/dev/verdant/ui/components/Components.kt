package dev.verdant.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.verdant.core.model.AccountType
import dev.verdant.core.model.LoaderType
import dev.verdant.ui.theme.VerdantColors
import java.io.File

/** Section heading used on every page (Modrinth-style: bold, muted spacing above). */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

/** Rounded raised surface used for cards and grouped settings. */
@Composable
fun VerdantCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    if (onClick != null) Surface(onClick = onClick, modifier = modifier, shape = shape, color = MaterialTheme.colorScheme.surfaceContainer, content = content)
    else Surface(modifier = modifier, shape = shape, color = MaterialTheme.colorScheme.surfaceContainer, content = content)
}

/** Small coloured pill: loader names, account types, "Recommended". */
@Composable
fun Badge(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 2.dp),
    ) { Text(text, color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
}

fun LoaderType.color(): Color = when (this) {
    LoaderType.VANILLA -> Color(0xFF9AA1AB)
    LoaderType.FABRIC, LoaderType.LEGACY_FABRIC -> Color(0xFFDBB69B)
    LoaderType.QUILT -> Color(0xFFC796F9)
    LoaderType.FORGE -> Color(0xFF959EEF)
    LoaderType.NEOFORGE -> Color(0xFFF99E6B)
    LoaderType.OPTIFINE -> Color(0xFFE05B5B)
    LoaderType.CLEANROOM -> Color(0xFF6BC8F9)
}

@Composable
fun LoaderBadge(loader: LoaderType, version: String? = null) =
    Badge(if (version.isNullOrBlank() || loader == LoaderType.VANILLA) loader.display else "${loader.display} $version", loader.color())

fun AccountType.color(): Color = when (this) {
    AccountType.OFFLINE -> Color(0xFF9AA1AB)
    AccountType.MICROSOFT -> Color(0xFF4FA3F7)
    AccountType.AUTHLIB_INJECTOR -> Color(0xFFF5B83D)
}

@Composable
fun AccountBadge(type: AccountType) = Badge(type.display, type.color())

/**
 * Big green pill "Play" button. While [progress] is non-null it shows a ring and acts as cancel;
 * [running] turns it into a red "Stop". [onLongClick], if given, runs on a long press instead of the click.
 */
@Composable
fun PlayButton(
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    preparing: Boolean = false,
    progress: Float? = null,
    running: Boolean = false,
    onStop: () -> Unit = {},
    label: String = "Play",
    stopLabel: String = "Stop",
    compact: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = if (running) ButtonDefaults.buttonColors(containerColor = VerdantColors.Error, contentColor = Color.White)
    else ButtonDefaults.buttonColors()
    Button(
        onClick = { if (running) onStop() else if (!preparing) onPlay() },
        modifier = if (onLongClick == null) modifier else modifier.longPress(onLongClick),
        shape = RoundedCornerShape(50),
        colors = colors,
        contentPadding = if (compact) PaddingValues(horizontal = 14.dp, vertical = 6.dp) else ButtonDefaults.ContentPadding,
    ) {
        when {
            preparing -> {
                if (progress != null) CircularProgressIndicator(progress = { progress }, Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                else CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            }
            running -> Icon(Icons.Stop, null, Modifier.size(18.dp))
            else -> Icon(Icons.Play, null, Modifier.size(18.dp))
        }
        Spacer(Modifier.width(6.dp))
        Text(if (running) stopLabel else label, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * A long press on a clickable (a Button can't take one): seen before the button, and the rest of
 * that touch is consumed, so the button doesn't also click.
 */
fun Modifier.longPress(onLongClick: () -> Unit): Modifier = pointerInput(onLongClick) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation(PointerEventPass.Initial) }
        if (up == null) {
            onLongClick()
            do {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                e.changes.forEach { it.consume() }
            } while (e.changes.any { it.pressed })
        }
    }
}

/** Centered message with an optional action, for empty lists. */
@Composable
fun EmptyState(icon: ImageVector, title: String, body: String? = null, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, style = MaterialTheme.typography.titleMedium)
        body?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        action?.invoke()
    }
}

/** Instance icon: the custom image when set, else a coloured tile with the first letter. */
@Composable
fun InstanceIcon(name: String, iconPath: String?, loader: LoaderType, size: Dp = 48.dp) {
    val bmp = remember(iconPath) { iconPath?.let { p -> runCatching { BitmapFactory.decodeFile(p) }.getOrNull() } }
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size / 4)).background(loader.color().copy(alpha = 0.22f)),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.size(size))
        else Text(name.take(1).uppercase(), color = loader.color(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

/**
 * Player head from a skin file (face + hat layer, pixel-sharp), or a letter avatar when the
 * account has no local skin.
 */
@Composable
fun PlayerHead(name: String, skinPath: String?, type: AccountType, size: Dp = 36.dp) {
    val face = remember(skinPath) { skinPath?.let { faceOf(it) } }
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 5)).background(type.color().copy(alpha = 0.25f)), contentAlignment = Alignment.Center) {
        if (face != null) Image(
            BitmapPainter(face.asImageBitmap(), IntOffset.Zero, IntSize(8, 8), FilterQuality.None), null, Modifier.size(size),
        ) else Text(name.take(1).uppercase(), color = type.color(), fontWeight = FontWeight.Bold)
    }
}

private fun faceOf(path: String): Bitmap? = runCatching {
    val skin = BitmapFactory.decodeFile(path) ?: return null
    if (skin.width < 64) return null
    val out = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(out)
    c.drawBitmap(Bitmap.createBitmap(skin, 8, 8, 8, 8), 0f, 0f, null)
    c.drawBitmap(Bitmap.createBitmap(skin, 40, 8, 8, 8), 0f, 0f, null)
    out
}.getOrNull()

// ---- Settings rows -------------------------------------------------------------------------

@Composable
fun SettingRow(title: String, summary: String? = null, onClick: (() -> Unit)? = null, leading: ImageVector? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.let { Icon(it, null, Modifier.padding(end = 16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            summary?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        trailing?.let { Box(Modifier.padding(start = 12.dp)) { it() } }
    }
}

@Composable
fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, summary: String? = null, enabled: Boolean = true) =
    SettingRow(title, summary, onClick = { if (enabled) onChange(!checked) }) { Switch(checked, onChange, enabled = enabled) }

/** Slider that commits on release, so dragging doesn't write settings on every frame. */
@Composable
fun SliderRow(title: String, value: Int, range: IntRange, onChange: (Int) -> Unit, step: Int = 1, format: (Int) -> String = { it.toString() }, summary: String? = null) {
    var local by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(format(local.toInt()), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        summary?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        val steps = ((range.last - range.first) / step - 1).coerceAtLeast(0)
        Slider(
            value = local, onValueChange = { local = ((it / step).toInt() * step).toFloat().coerceIn(range.first.toFloat(), range.last.toFloat()) },
            valueRange = range.first.toFloat()..range.last.toFloat(), steps = if (steps <= 200) steps else 0,
            onValueChangeFinished = { onChange(local.toInt()) },
        )
    }
}

/** A row that opens a menu of choices; shows the current choice as its summary. */
@Composable
fun <T> ChoiceRow(title: String, current: T, options: List<Pair<T, String>>, onPick: (T) -> Unit, summary: String? = null) {
    var open by remember { mutableStateOf(false) }
    Box {
        SettingRow(title, summary ?: options.firstOrNull { it.first == current }?.second ?: current.toString(), onClick = { open = true }) {
            Icon(Icons.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(open, { open = false }) {
            options.forEach { (v, label) ->
                DropdownMenuItem(
                    text = { Text(label, fontWeight = if (v == current) FontWeight.SemiBold else null) },
                    onClick = { open = false; onPick(v) },
                    leadingIcon = if (v == current) ({ Icon(Icons.Check, null) }) else null,
                )
            }
        }
    }
}

/** Single-line text setting edited in a dialog-free inline field; commits on every change. */
@Composable
fun TextRow(title: String, value: String, onChange: (String) -> Unit, placeholder: String? = null, summary: String? = null, singleLine: Boolean = true) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        OutlinedTextField(
            value, onChange, Modifier.fillMaxWidth(), label = { Text(title) }, singleLine = singleLine,
            placeholder = placeholder?.let { { Text(it) } }, shape = MaterialTheme.shapes.small,
            supportingText = summary?.let { { Text(it) } },
        )
    }
}

/** "Use global" toggle above a per-instance override. */
@Composable
fun OverrideRow(title: String, overridden: Boolean, onOverride: (Boolean) -> Unit, globalSummary: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        SwitchRow(title, overridden, onOverride, summary = if (overridden) null else globalSummary)
        if (overridden) content()
    }
}

@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit, enabled: Boolean = true) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(bg.copy(alpha = if (enabled) 1f else 0.4f))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    ) { Text(text, color = fg.copy(alpha = if (enabled) 1f else 0.5f), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

@Composable
fun ErrorCard(message: String, fix: String?, onDismiss: (() -> Unit)? = null, action: (@Composable () -> Unit)? = null) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Warning, null, tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(8.dp))
                Text(message, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
            fix?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (onDismiss != null || action != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                action?.invoke()
                onDismiss?.let { TextButton(onClick = it) { Text(androidx.compose.ui.res.stringResource(android.R.string.ok)) } }
            }
        }
    }
}

@Composable
fun Dot(color: Color, size: Dp = 8.dp) = Box(Modifier.size(size).clip(CircleShape).background(color))

@Composable
fun MaxWidth(content: @Composable () -> Unit) = Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
    Box(Modifier.widthIn(max = 960.dp)) { content() }
}

@Composable
fun VSpace(h: Dp) = Spacer(Modifier.height(h))

/** Compact toolbar menu button ("Sort: Last played ▾"). */
@Composable
fun <T> ChoiceRowCompact(icon: ImageVector, label: String, current: T, options: List<Pair<T, String>>, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
            Text("$label: ${options.firstOrNull { it.first == current }?.second ?: ""}", maxLines = 1)
        }
        DropdownMenu(open, { open = false }) {
            options.forEach { (v, l) ->
                DropdownMenuItem(text = { Text(l) }, onClick = { open = false; onPick(v) }, leadingIcon = if (v == current) ({ Icon(Icons.Check, null) }) else null)
            }
        }
    }
}

/** Image from a content URI (picked icon previews). */
@Composable
fun UriImage(uri: android.net.Uri, size: Dp) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val bmp = remember(uri) { runCatching { context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } }.getOrNull() }
    if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.size(size).clip(RoundedCornerShape(size / 4)))
}

/** Upstream's arch-mismatch warning, as a dismissible banner instead of a blocking screen (D-027). */
@Composable
fun ArchMismatchBanner(modifier: Modifier = Modifier) {
    var hidden by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    if (hidden || !dev.verdant.ui.util.DeviceInfo.archMismatch) return
    Box(modifier) {
        ErrorCard(
            androidx.compose.ui.res.stringResource(dev.verdant.ui.R.string.arch_title),
            androidx.compose.ui.res.stringResource(dev.verdant.ui.R.string.arch_body, dev.verdant.ui.util.DeviceInfo.primaryAbi),
            onDismiss = { hidden = true },
        )
    }
}
