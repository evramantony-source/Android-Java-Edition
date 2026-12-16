package dev.verdant.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.verdant.engine.api.GraphicsReport

/** The device's OpenGL ES and Vulkan support against what Minecraft's Vulkan renderer needs. */
@Composable
internal fun GraphicsCompatDialog(r: GraphicsReport, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.graphics_compat)) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.graphics_gles, r.glesVersion))
                Text(stringResource(R.string.graphics_vulkan, r.vulkanVersion ?: stringResource(R.string.graphics_none), r.minVulkan))
                Text(stringResource(R.string.graphics_driver, r.vulkanDriver), style = MaterialTheme.typography.bodySmall)
                Text(
                    stringResource(if (r.vulkanSupported) R.string.graphics_verdict_yes else R.string.graphics_verdict_no),
                    fontWeight = FontWeight.SemiBold,
                    color = if (r.vulkanSupported) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                Text(stringResource(R.string.graphics_auto, if (r.autoChoice == "vulkan") "Vulkan" else "OpenGL"))
                val last = r.lastVulkanLaunch
                Text(
                    if (last != null) stringResource(R.string.graphics_last_vulkan, last) else stringResource(R.string.graphics_last_vulkan_none),
                    fontWeight = if (last != null) FontWeight.SemiBold else null,
                    color = when {
                        last == null -> MaterialTheme.colorScheme.onSurfaceVariant
                        last.startsWith("Vulkan active") -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.error
                    },
                )
                Text(stringResource(R.string.graphics_driver_rule), style = MaterialTheme.typography.bodySmall)
                r.requirements.forEach { (name, kind, ok) ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (ok) "✓" else "✗", color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        Text("$name ($kind)", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text(stringResource(R.string.graphics_note), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close_dialog)) } },
    )
}
