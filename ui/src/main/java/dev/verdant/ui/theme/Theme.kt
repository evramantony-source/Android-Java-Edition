package dev.verdant.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

/** Original palette: dark greys with a green accent (see docs/UI_SPEC.md). */
object VerdantColors {
    val Green = Color(0xFF2BD67B)
    val GreenDark = Color(0xFF14A35A)
    val Teal = Color(0xFF3FC1B0)
    val Bg = Color(0xFF111315)
    val Surface = Color(0xFF1A1D21)
    val Raised = Color(0xFF22262B)
    val Outline = Color(0xFF2E333A)
    val Text = Color(0xFFE6E8EB)
    val Muted = Color(0xFF9AA1AB)
    val Error = Color(0xFFFF5C5C)
    val Warning = Color(0xFFF5B83D)
}

private val Dark = darkColorScheme(
    primary = VerdantColors.Green, onPrimary = Color(0xFF06210F),
    primaryContainer = Color(0xFF0F3D24), onPrimaryContainer = Color(0xFFB7F5D0),
    secondary = VerdantColors.Teal, onSecondary = Color(0xFF00201C),
    background = VerdantColors.Bg, onBackground = VerdantColors.Text,
    surface = VerdantColors.Bg, onSurface = VerdantColors.Text,
    surfaceVariant = VerdantColors.Raised, onSurfaceVariant = VerdantColors.Muted,
    surfaceContainerLowest = Color(0xFF0C0E10), surfaceContainerLow = Color(0xFF15181B),
    surfaceContainer = VerdantColors.Surface, surfaceContainerHigh = VerdantColors.Raised,
    surfaceContainerHighest = Color(0xFF2A2F35),
    outline = VerdantColors.Outline, outlineVariant = Color(0xFF252A30),
    error = VerdantColors.Error,
)

private val Light = lightColorScheme(
    primary = VerdantColors.GreenDark, onPrimary = Color.White,
    primaryContainer = Color(0xFFC9F2DA), onPrimaryContainer = Color(0xFF00210F),
    secondary = Color(0xFF117F73),
    background = Color(0xFFF6F7F8), surface = Color(0xFFF6F7F8),
    surfaceContainer = Color(0xFFFFFFFF), surfaceContainerHigh = Color(0xFFEDEFF1),
    outline = Color(0xFFD3D7DC),
)

val VerdantShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
)

enum class ThemeMode { SYSTEM, DARK, LIGHT }

/** Accent colours (Zalith's theme colour setting). [key] is what the settings store. */
enum class Accent(val key: String, val dark: Color, val light: Color) {
    GREEN("green", VerdantColors.Green, VerdantColors.GreenDark),
    TEAL("teal", VerdantColors.Teal, Color(0xFF117F73)),
    BLUE("blue", Color(0xFF5AA2FF), Color(0xFF1F63C6)),
    PURPLE("purple", Color(0xFFB08CFF), Color(0xFF6E45C9)),
    ORANGE("orange", Color(0xFFFFA24C), Color(0xFFB65A00)),
    PINK("pink", Color(0xFFFF7AB8), Color(0xFFB8336F)),
    ;
    companion object { fun of(key: String?) = entries.firstOrNull { it.key == key } ?: GREEN }
}

private fun accented(base: androidx.compose.material3.ColorScheme, accent: Accent, dark: Boolean) =
    if (accent == Accent.GREEN) base else {
        val c = if (dark) accent.dark else accent.light
        base.copy(
            primary = c,
            onPrimary = if (dark) lerp(c, Color.Black, 0.85f) else Color.White,
            primaryContainer = if (dark) lerp(c, VerdantColors.Bg, 0.72f) else lerp(c, Color.White, 0.78f),
            onPrimaryContainer = if (dark) lerp(c, Color.White, 0.7f) else lerp(c, Color.Black, 0.75f),
        )
    }

@Composable
fun VerdantTheme(mode: ThemeMode = ThemeMode.DARK, dynamicColor: Boolean = false, accent: Accent = Accent.GREEN, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }
    val context = androidx.compose.ui.platform.LocalContext.current
    val scheme = when {
        dynamicColor && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S ->
            if (dark) androidx.compose.material3.dynamicDarkColorScheme(context) else androidx.compose.material3.dynamicLightColorScheme(context)
        dark -> accented(Dark, accent, true)
        else -> accented(Light, accent, false)
    }
    MaterialTheme(colorScheme = scheme, shapes = VerdantShapes, content = content)
}
