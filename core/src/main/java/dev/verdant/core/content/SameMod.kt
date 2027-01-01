package dev.verdant.core.content

import dev.verdant.core.repo.ContentKind
import dev.verdant.core.repo.DISABLED
import dev.verdant.core.repo.InstanceFiles
import dev.verdant.core.repo.ModMetadata
import java.io.File

/** An enabled mod file in an instance, with everything that helps to recognise it. */
data class PresentMod(val fileName: String, val modId: String?, val names: Set<String>, val entry: IndexEntry?)

/**
 * Recognises a mod that is already in the instance from another source (the same mod from
 * Modrinth and CurseForge has different project ids, and two copies stop the game from starting).
 * Before a download only names are known; afterwards the mod id inside the jar settles it.
 */
object SameMod {
    private val BRACKETS = Regex("[(\\[{][^)\\]}]*[)\\]}]")
    private val OTHER = Regex("[^a-z0-9]")

    /** "Sodium (Fabric/NeoForge)" and "sodium" are the same name. Empty when nothing usable is left. */
    fun key(name: String): String = OTHER.replace(BRACKETS.replace(name.lowercase(), ""), "").takeIf { it.length >= 3 }.orEmpty()

    fun present(gameDir: File, index: List<IndexEntry> = ContentIndex.read(gameDir)): List<PresentMod> =
        InstanceFiles.content(gameDir, ContentKind.MODS).filter { it.enabled && it.file.isFile }.map { f ->
            val meta = ModMetadata.read(f.file)
            val entry = index.firstOrNull { it.folder == ContentKind.MODS.folder && it.fileName == f.displayName }
            PresentMod(f.displayName, meta?.id, setOfNotNull(meta?.name?.let(::key), meta?.id?.let(::key), entry?.title?.let(::key)) - "", entry)
        }

    fun matches(mod: PresentMod, title: String, slug: String): Boolean = key(title) in mod.names || (slug.isNotBlank() && key(slug) in mod.names)

    /** Other enabled mod files with the same mod id as `mods/`[fileName]. */
    fun copiesOf(gameDir: File, fileName: String): List<File> {
        val dir = File(gameDir, ContentKind.MODS.folder)
        val id = ModMetadata.read(File(dir, fileName))?.id ?: return emptyList()
        return InstanceFiles.content(gameDir, ContentKind.MODS).filter { it.enabled && it.file.isFile && it.file.name != fileName && ModMetadata.read(it.file)?.id == id }.map { it.file }
    }

    /** Turns [file] off instead of deleting it, so nothing the player added is lost. */
    fun turnOff(file: File): Boolean {
        val off = File(file.path + DISABLED)
        if (off.exists()) off.delete()
        return file.renameTo(off)
    }
}
