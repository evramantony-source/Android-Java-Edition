package dev.verdant.core.paths

import android.content.Context
import java.io.File

/**
 * Directory layout. The shared game home holds versions/libraries/assets like a normal
 * .minecraft; each instance gets an isolated game directory under instances/.
 */
class LauncherPaths(val root: File) {
    val gameHome = File(root, ".minecraft")
    val versions = File(gameHome, "versions")
    val libraries = File(gameHome, "libraries")
    val assets = File(gameHome, "assets")
    val instances = File(root, "instances")
    val launcherLogs = File(root, "logs")
    val backups = File(root, "backups")
    val skins = File(root, "skins")
    /** Control settings (`settings.json`) and layout files (`layouts/`). */
    val controls = File(root, "controls")
    val controlLayouts = File(controls, "layouts")

    fun versionDir(id: String) = File(versions, id)
    fun versionJson(id: String) = File(versionDir(id), "$id.json")
    fun clientJar(id: String) = File(versionDir(id), "$id.jar")
    fun instanceDir(instanceId: String) = File(instances, instanceId)

    fun ensure() = listOf(gameHome, versions, libraries, assets, instances, launcherLogs, backups, skins, controlLayouts)
        .forEach { it.mkdirs() }

    companion object {
        fun default(context: Context): LauncherPaths = forRoot(context, null)

        /** [root] must be one of [storageOptions]; anything unusable falls back to the default. */
        fun forRoot(context: Context, root: String?): LauncherPaths {
            val chosen = root?.let(::File)?.takeIf { f -> f.mkdirs() || f.isDirectory }?.takeIf { it.canWrite() }
            val base = chosen ?: context.getExternalFilesDir(null) ?: File(context.filesDir, "data_files")
            return LauncherPaths(base).also { it.ensure() }
        }

        /**
         * Places the launcher can keep game data without storage permissions: app storage on
         * the internal volume and on each removable card (Zalith's multiple game directories,
         * limited to app-specific folders so no all-files permission is needed).
         */
        fun storageOptions(context: Context): List<StorageOption> =
            context.getExternalFilesDirs(null).filterNotNull().mapIndexed { i, dir ->
                StorageOption(dir.absolutePath, removable = i > 0, freeBytes = dir.usableSpace)
            } + StorageOption(File(context.filesDir, "data_files").absolutePath, removable = false, freeBytes = context.filesDir.usableSpace, internalOnly = true)
    }

    data class StorageOption(val path: String, val removable: Boolean, val freeBytes: Long, val internalOnly: Boolean = false)
}
