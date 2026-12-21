package dev.verdant.feature.modadvice

import dev.verdant.core.content.ContentInstaller
import dev.verdant.core.content.ContentSources
import dev.verdant.core.content.InstallTarget
import dev.verdant.core.content.NotFoundException
import dev.verdant.core.content.Platform
import dev.verdant.core.content.ProjectType
import dev.verdant.core.content.contentLoaders
import dev.verdant.core.launch.LaunchFix
import dev.verdant.core.model.LoaderType
import dev.verdant.core.repo.DISABLED
import dev.verdant.core.repo.ModMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Reading an instance's mods for the advice, and remembering which advice the player waved off. */
object ModScan {
    /** Every jar in `<gameDir>/mods`, on (`.jar`) or off (`.jar.disabled`). */
    fun scan(gameDir: File): List<InstalledMod> =
        File(gameDir, "mods").listFiles { f -> f.isFile && (f.name.endsWith(".jar") || f.name.endsWith(".jar$DISABLED")) }.orEmpty().map { f ->
            val on = f.name.endsWith(".jar")
            InstalledMod(if (on) f.name else f.name.removeSuffix(DISABLED), on, ModMetadata.read(f), f.lastModified())
        }.sortedBy { it.file.lowercase() }

    @Serializable
    private data class Ignored(val ids: List<String> = emptyList())

    private val json = Json { ignoreUnknownKeys = true }
    private fun file(gameDir: File) = File(gameDir, ".verdant/mod-advice.json")

    /** Advice ids the player asked not to be warned about before launch. */
    fun ignored(gameDir: File): Set<String> = runCatching { json.decodeFromString(Ignored.serializer(), file(gameDir).readText()).ids.toSet() }.getOrDefault(emptySet())

    fun setIgnored(gameDir: File, id: String, ignore: Boolean) {
        val now = ignored(gameDir).let { if (ignore) it + id else it - id }
        val f = file(gameDir)
        f.parentFile?.mkdirs()
        f.writeText(json.encodeToString(Ignored.serializer(), Ignored(now.sorted())))
    }
}

/**
 * Applies the advice's one-tap fixes that touch files: turning jars on or off and installing a
 * Modrinth project (with its dependencies, SHA-1 checked by [ContentInstaller]). Shared by the
 * launch check, the instance page's mod check and Browse.
 */
@Singleton
class ModFixer @Inject constructor(private val installer: ContentInstaller, private val sources: ContentSources) {
    sealed interface Result {
        data class Done(val message: String) : Result
        /** Nothing on Modrinth for this instance: let the player search Browse for [query]. */
        data class Search(val query: String, val why: String) : Result
        /** Not a file fix (renderer, memory...): the caller applies it. */
        data object NotMine : Result
    }

    suspend fun apply(gameDir: File, mcVersion: String, loader: LoaderType, fix: LaunchFix): Result = withContext(Dispatchers.IO) {
        when (fix) {
            is LaunchFix.EnableMods -> {
                val mods = File(gameDir, "mods")
                val n = fix.files.count { name -> safe(name) && File(mods, name + DISABLED).let { it.isFile && it.renameTo(File(mods, name)) } }
                Result.Done(if (n == 1) "Turned 1 mod on" else "Turned $n mods on")
            }
            is LaunchFix.DisableMods -> {
                Result.Done(disable(gameDir, fix.files).let { if (it == 1) "Disabled 1 mod" else "Disabled $it mods" })
            }
            is LaunchFix.InstallMod -> install(gameDir, mcVersion, loader, fix.slug, fix.name)
            is LaunchFix.ReplaceMod -> when (val r = install(gameDir, mcVersion, loader, fix.slug, fix.name)) {
                // Only take the old mod away once its replacement is in place.
                is Result.Done -> { disable(gameDir, fix.files); Result.Done("Replaced with ${fix.name}") }
                else -> r
            }
            else -> Result.NotMine
        }
    }

    private fun safe(name: String) = !name.contains('/') && !name.contains('\\') && name.isNotBlank()

    private fun disable(gameDir: File, files: List<String>): Int {
        val mods = File(gameDir, "mods")
        return files.count { name -> safe(name) && File(mods, name).let { it.isFile && it.renameTo(File(mods, name + DISABLED)) } }
    }

    private suspend fun install(gameDir: File, mcVersion: String, loader: LoaderType, slug: String, name: String): Result {
        val src = sources[Platform.MODRINTH]
        val project = try {
            src.project(slug).summary
        } catch (e: NotFoundException) {
            return Result.Search(name, "$name isn't on Modrinth under \"$slug\".")
        } catch (e: Exception) {
            return Result.Search(name, "Couldn't reach Modrinth: ${e.message ?: e.javaClass.simpleName}")
        }
        val target = InstallTarget(gameDir, mcVersion, loader.contentLoaders(mcVersion), ProjectType.MOD)
        val plan = try {
            installer.plan(target, project)
        } catch (e: Exception) {
            return Result.Search(project.title, e.message ?: "No version of ${project.title} for this instance.")
        }
        if (plan.missing.isNotEmpty()) return Result.Search(project.title, "${project.title} needs ${plan.missing.joinToString { it.title }}, which has no version for Minecraft $mcVersion.")
        installer.install(plan)
        return Result.Done(if (plan.items.size == 1) "Installed ${project.title}" else "Installed ${project.title} with ${plan.items.size - 1} dependencies")
    }
}
