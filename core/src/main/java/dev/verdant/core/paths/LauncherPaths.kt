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

    fun versionDir(id: String) = File(versions, id)
    fun versionJson(id: String) = File(versionDir(id), "$id.json")
    fun clientJar(id: String) = File(versionDir(id), "$id.jar")
    fun instanceDir(instanceId: String) = File(instances, instanceId)

    fun ensure() = listOf(gameHome, versions, libraries, assets, instances, launcherLogs, backups, skins)
        .forEach { it.mkdirs() }

    companion object {
        fun default(context: Context): LauncherPaths {
            val base = context.getExternalFilesDir(null) ?: File(context.filesDir, "data_files")
            return LauncherPaths(base).also { it.ensure() }
        }
    }
}
