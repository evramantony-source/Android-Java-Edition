package dev.verdant.core.files

import dev.verdant.core.install.LenientJson
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.util.UUID

data class FileEntry(val file: File, val name: String, val isDir: Boolean, val size: Long, val modified: Long)

@Serializable
data class TrashEntry(val id: String, val originalPath: String, val deletedAt: Long, val isDir: Boolean, val size: Long) {
    val name get() = originalPath.substringAfterLast('/')
}

/**
 * Files of one instance folder for the built-in file manager (Zalith's file manager): browse,
 * edit text files, rename, and delete into a trash that can be restored. Every path is checked
 * to stay inside [root].
 */
class FileStore(root: File) {
    val root: File = root.canonicalFile
    val trashDir = File(this.root, TRASH)

    fun inRoot(f: File): Boolean {
        val c = runCatching { f.canonicalFile }.getOrNull() ?: return false
        return c == root || c.path.startsWith(root.path + File.separator)
    }

    private fun check(f: File): File {
        if (!inRoot(f)) throw IOException("That file is outside the instance folder.")
        if (f.canonicalFile.let { it == trashDir || it.path.startsWith(trashDir.path + File.separator) }) throw IOException("Use the trash view for deleted files.")
        return f
    }

    /** Folders first, then files, by name. The trash folder is hidden. */
    fun list(dir: File): List<FileEntry> {
        check(dir)
        return dir.listFiles().orEmpty()
            .filter { it.canonicalFile != trashDir }
            .map { FileEntry(it, it.name, it.isDirectory, if (it.isDirectory) 0 else it.length(), it.lastModified()) }
            .sortedWith(compareByDescending<FileEntry> { it.isDir }.thenBy { it.name.lowercase() })
    }

    fun relative(f: File): String = f.canonicalFile.relativeTo(root).invariantSeparatorsPath

    fun readText(f: File): String {
        check(f)
        if (f.length() > MAX_EDIT) throw IOException("This file is too big to edit here (over ${MAX_EDIT / 1_048_576} MB).")
        return f.readText()
    }

    /** Writes through a temporary file so a failed save can't leave half a file. */
    fun writeText(f: File, text: String) {
        check(f)
        val tmp = File(f.parentFile, ".${f.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { tmp.copyTo(f, overwrite = true); tmp.delete() }
    }

    fun rename(f: File, newName: String): File {
        check(f)
        val n = validName(newName)
        val target = File(f.parentFile, n)
        if (target.exists()) throw IOException("\"$n\" already exists here.")
        if (!f.renameTo(target)) throw IOException("Couldn't rename \"${f.name}\".")
        return target
    }

    fun createFolder(dir: File, name: String): File {
        check(dir)
        val target = File(dir, validName(name))
        if (target.exists()) throw IOException("\"${target.name}\" already exists here.")
        if (!target.mkdirs()) throw IOException("Couldn't create \"${target.name}\".")
        return target
    }

    /** Moves [f] into the trash; it can be restored to the same place later. */
    fun trash(f: File): TrashEntry {
        check(f)
        if (f.canonicalFile == root) throw IOException("The instance folder itself can't be deleted here.")
        val id = UUID.randomUUID().toString()
        val holder = File(trashDir, id).apply { mkdirs() }
        val entry = TrashEntry(id, relative(f), System.currentTimeMillis(), f.isDirectory, sizeOf(f))
        val target = File(holder, f.name)
        if (!f.renameTo(target)) {
            if (f.isDirectory) f.copyRecursively(target, overwrite = true) else f.copyTo(target, overwrite = true)
            if (!f.deleteRecursively()) throw IOException("Couldn't move \"${f.name}\" to the trash.")
        }
        File(trashDir, "$id.json").writeText(LenientJson.encodeToString(TrashEntry.serializer(), entry))
        return entry
    }

    fun trashList(): List<TrashEntry> = trashDir.listFiles { x -> x.isFile && x.name.endsWith(".json") }.orEmpty()
        .mapNotNull { runCatching { LenientJson.decodeFromString(TrashEntry.serializer(), it.readText()) }.getOrNull() }
        .filter { File(trashDir, it.id).isDirectory }
        .sortedByDescending { it.deletedAt }

    /** Puts a trashed file back; if its place is taken, the restored copy gets a new name. */
    fun restore(id: String): File {
        val entry = trashList().firstOrNull { it.id == id } ?: throw IOException("That item is no longer in the trash.")
        val stored = File(File(trashDir, id), entry.name)
        var target = File(root, entry.originalPath)
        if (!inRoot(target)) throw IOException("The original place is outside the instance folder.")
        target.parentFile?.mkdirs()
        var n = 2
        val base = if (entry.isDir) target.name else target.nameWithoutExtension
        val ext = if (entry.isDir || target.extension.isEmpty()) "" else ".${target.extension}"
        while (target.exists()) target = File(target.parentFile, "$base ($n)$ext").also { n++ }
        if (!stored.renameTo(target)) {
            if (stored.isDirectory) stored.copyRecursively(target) else stored.copyTo(target)
        }
        purge(id)
        return target
    }

    fun purge(id: String) {
        require(id.matches(Regex("^[0-9a-f-]{36}$"))) { "Bad trash id" }
        File(trashDir, id).deleteRecursively()
        File(trashDir, "$id.json").delete()
    }

    fun emptyTrash() { trashDir.deleteRecursively() }

    companion object {
        const val TRASH = ".verdant-trash"
        const val MAX_EDIT = 2L * 1024 * 1024

        private val TEXT = setOf(
            "txt", "json", "json5", "jsonc", "toml", "cfg", "conf", "config", "properties", "yml", "yaml", "ini", "log",
            "mcmeta", "snbt", "js", "zs", "lang", "md", "csv", "xml", "options", "list", "fsh", "vsh", "glsl",
        )

        fun isText(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in TEXT || name == "options.txt"

        fun validName(name: String): String {
            val n = name.trim()
            if (n.isEmpty() || n == "." || n == ".." || n.contains('/') || n.contains('\\') || n.contains('\u0000')) throw IOException("\"$name\" isn't a valid name.")
            return n
        }

        fun sizeOf(f: File): Long = if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length()
    }
}
