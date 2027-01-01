package dev.verdant.feature.diagnostics

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.verdant.core.launch.LaunchFix

/** The button label for a one-tap fix, shared by the launch check and the crash screen. */
@Composable
fun fixLabel(fix: LaunchFix): String = when (fix) {
    is LaunchFix.SetMemory -> stringResource(R.string.fix_memory, fix.mb)
    LaunchFix.AutomaticJava -> stringResource(R.string.fix_java)
    is LaunchFix.UseRenderer -> stringResource(R.string.fix_renderer, fix.name)
    is LaunchFix.DisableMods -> pluralStringResource(R.plurals.fix_disable_mods, fix.files.size, fix.files.size)
    is LaunchFix.DisableModIds -> stringResource(R.string.fix_disable_mod_ids, fix.ids.joinToString(", "))
    LaunchFix.OpenStorageSettings -> stringResource(R.string.fix_storage)
    LaunchFix.OpenBatterySaver -> stringResource(R.string.fix_battery)
    LaunchFix.Repair -> stringResource(R.string.fix_repair)
    LaunchFix.DisableShaders -> stringResource(R.string.fix_shaders)
    is LaunchFix.FindMod -> stringResource(R.string.fix_find_mod, fix.query)
    is LaunchFix.EnableMods -> pluralStringResource(R.plurals.fix_enable_mods, fix.files.size, fix.files.size)
    is LaunchFix.InstallMod -> stringResource(R.string.fix_install_mod, fix.name)
    is LaunchFix.ReplaceMod -> stringResource(R.string.fix_replace_mod, fix.name)
    is LaunchFix.GetPackFiles -> pluralStringResource(R.plurals.fix_pack_files, fix.count, fix.count)
    is LaunchFix.UpdateLoader -> fix.display?.let { stringResource(R.string.fix_update_loader_to, it) } ?: stringResource(R.string.fix_update_loader)
}

/** Opens the Android settings page a fix points to; false when the fix isn't one of those. */
fun openSettingsFix(context: android.content.Context, fix: LaunchFix): Boolean {
    val action = when (fix) {
        LaunchFix.OpenStorageSettings -> android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS
        LaunchFix.OpenBatterySaver -> android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS
        else -> return false
    }
    runCatching { context.startActivity(android.content.Intent(action)) }
    return true
}
