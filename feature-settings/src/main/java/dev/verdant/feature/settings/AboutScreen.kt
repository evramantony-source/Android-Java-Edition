package dev.verdant.feature.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.SectionTitle
import dev.verdant.ui.components.SettingRow
import dev.verdant.ui.components.VerdantCard

/** A project this app is built on, shown on the About page (GPL §7 notice requirements). */
data class Credit(val name: String, val authors: String, val license: String, val url: String)

val CREDITS = listOf(
    Credit("Zalith Launcher 2", "Copyright (C) 2025-2026 MovTery and contributors", "GPL-3.0", "https://github.com/ZalithLauncher/ZalithLauncher2"),
    Credit("PojavLauncher", "PojavLauncherTeam and contributors", "LGPL-3.0 / GPL-3.0", "https://github.com/PojavLauncherTeam/PojavLauncher"),
    Credit("Boardwalk", "zhuowei", "Apache-2.0", "https://github.com/zhuowei/Boardwalk"),
    Credit("OpenJDK (bundled Java 8, 17, 21, 25)", "Oracle and contributors", "GPL-2.0 with Classpath Exception", "https://openjdk.org"),
    Credit("LWJGL 3", "Lightweight Java Game Library", "BSD-3-Clause", "https://www.lwjgl.org"),
    Credit("GL4ES", "ptitSeb and contributors", "MIT", "https://github.com/ptitSeb/gl4es"),
    Credit("Krypton Wrapper (NG-GL4ES)", "BZLZHH and contributors", "MIT", "https://github.com/BZLZHH/NG-GL4ES"),
    Credit("MobileGlues", "MobileGL-Dev", "LGPL-2.1", "https://github.com/MobileGL-Dev/MobileGlues"),
    Credit("Mesa (Zink, VirGL, Freedreno, Panfrost)", "The Mesa 3D project", "MIT", "https://mesa3d.org"),
    Credit("SDL", "Sam Lantinga and contributors", "Zlib", "https://libsdl.org"),
    Credit("OpenAL Soft", "kcat and contributors", "LGPL-2.0", "https://openal-soft.org"),
    Credit("Caciocavallo", "CaciocavalloSilano", "GPL-2.0 with Classpath Exception", "https://github.com/CaciocavalloSilano/caciocavallo"),
    Credit("authlib-injector", "yushijinhun and contributors", "AGPL-3.0", "https://github.com/yushijinhun/authlib-injector"),
    Credit("ByteHook", "ByteDance", "MIT", "https://github.com/bytedance/bhook"),
    Credit("TouchController proxy client", "fifth_light and contributors", "LGPL-3.0", "https://github.com/TouchController/TouchController"),
    Credit("AndroidX, Jetpack Compose, Material 3, Hilt, Room, DataStore", "Google and the Android Open Source Project", "Apache-2.0", "https://developer.android.com/jetpack"),
    Credit("Kotlin, kotlinx.coroutines, kotlinx.serialization", "JetBrains", "Apache-2.0", "https://kotlinlang.org"),
    Credit("OkHttp, Okio", "Square", "Apache-2.0", "https://square.github.io/okhttp/"),
    Credit("Apache Commons Compress / IO", "The Apache Software Foundation", "Apache-2.0", "https://commons.apache.org"),
    Credit("XZ for Java", "Lasse Collin", "0BSD", "https://tukaani.org/xz/java.html"),
    Credit("Material Symbols", "Google", "Apache-2.0", "https://fonts.google.com/icons"),
)

@Composable
fun AboutScreen(appName: String, version: String, gitSha: String, onBack: () -> Unit) {
    val context = LocalContext.current
    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, stringResource(R.string.back)) }
            Text(stringResource(R.string.s_about), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        VerdantCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(appName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.version_line, version, gitSha), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.about_license), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        VerdantCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Warning, null, tint = MaterialTheme.colorScheme.secondary); Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.unofficial_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                }
                Text(stringResource(R.string.unofficial_body), style = MaterialTheme.typography.bodySmall)
            }
        }
        SectionTitle(stringResource(R.string.credits))
        Text(stringResource(R.string.credits_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        VerdantCard(Modifier.fillMaxWidth()) {
            Column { CREDITS.forEach { c -> SettingRow(c.name, "${c.authors}\n${c.license}", onClick = { open(c.url) }) } }
        }
        Text(stringResource(R.string.trademark), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
    }
}
