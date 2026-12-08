package dev.verdant.launcher.shell

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.verdant.core.settings.Feature
import dev.verdant.core.settings.LauncherSettings
import dev.verdant.launcher.R
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.SectionTitle
import dev.verdant.ui.components.VerdantCard

/** One tool on the hub page; [play] tools are listed under "Play & explore", the rest under "Create". */
data class StudioTool(val feature: Feature, @StringRes val title: Int, @StringRes val summary: Int, val icon: ImageVector, val play: Boolean = false, val open: () -> Unit)

/** The Studio tab: the creative tools that are turned on. */
@Composable
fun StudioHub(settings: LauncherSettings?, tools: List<StudioTool>) {
    val shown = tools.filter { settings == null || Feature.enabled(settings, it.feature) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(stringResource(R.string.studio_hub_title))
        Text(stringResource(R.string.studio_hub_body), style = MaterialTheme.typography.bodyMedium)
        if (shown.isEmpty()) EmptyState(dev.verdant.ui.components.Icons.Palette, stringResource(R.string.studio_none))
        listOf(false to R.string.hub_create, true to R.string.hub_play).forEach { (play, title) ->
            val group = shown.filter { it.play == play }
            if (group.isNotEmpty()) Text(stringResource(title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            group.forEach { t -> ToolCard(t) }
        }
    }
}

@Composable
private fun ToolCard(t: StudioTool) {
    VerdantCard(Modifier.fillMaxWidth(), onClick = t.open) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(t.icon, null, Modifier.size(32.dp))
            Column(Modifier.padding(start = 16.dp).weight(1f)) {
                Text(stringResource(t.title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(t.summary), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Shows [content] only while [feature] is on; a short note otherwise. */
@Composable
fun FeatureGate(settings: LauncherSettings?, feature: Feature, content: @Composable () -> Unit) {
    if (settings == null || Feature.enabled(settings, feature)) content()
    else Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { Text(stringResource(R.string.feature_off)) }
}
