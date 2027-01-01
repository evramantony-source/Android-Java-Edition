package dev.verdant.core.repo

import dev.verdant.core.nbt.Nbt
import dev.verdant.core.nbt.compound
import dev.verdant.core.nbt.number
import java.io.File
import java.io.InputStream

/** Kinds of content that live in an instance's game folder. */
enum class ContentKind(val folder: String, val extensions: Set<String>, val folders: Boolean) {
    MODS("mods", setOf("jar", "zip", "litemod"), false),
    RESOURCE_PACKS("resourcepacks", setOf("zip"), true),
    SHADER_PACKS("shaderpacks", setOf("zip"), true),
    /** Inside a world folder: `saves/<world>/datapacks`. */
    DATAPACKS("datapacks", setOf("zip"), true);

    companion object {
        /** Kinds kept directly in the game folder (data packs belong to a world). */
        val gameFolder = listOf(MODS, RESOURCE_PACKS, SHADER_PACKS)
    }
}

/** A mod, resource pack or shader pack file. Disabled files end in ".disabled" (Zalith/Prism convention). */
data class ContentFile(val kind: ContentKind, val file: File, val enabled: Boolean, val size: Long) {
    val displayName: String get() = file.name.removeSuffix(DISABLED)
}

data class WorldInfo(
    val folder: File,
    val name: String,
    val lastPlayed: Long,
    /** 0 survival, 1 creative, 2 adventure, 3 spectator; null if unreadable. */
    val gameMode: Int?,
    val hardcore: Boolean,
    val version: String?,
    val iconFile: File?,
)

data class ServerEntry(val name: String, val ip: String)

data class LogFile(val file: File, val crash: Boolean)

const val DISABLED = ".disabled"

/**
 * File-level operations on an instance's game folder: content, worlds, servers, logs.
 * Pure java.io so it can be unit-tested; callers run it on Dispatchers.IO.
 */
object InstanceFiles {
    fun content(gameDir: File, kind: ContentKind): List<ContentFile> {
        val dir = File(gameDir, kind.folder)
        return dir.listFiles().orEmpty().mapNotNull { f ->
            val enabled = !f.name.endsWith(DISABLED)
            val base = f.name.removeSuffix(DISABLED)
            val ok = if (f.isDirectory) kind.folders else base.substringAfterLast('.', "").lowercase() in kind.extensions
            if (!ok) null else ContentFile(kind, f, enabled, if (f.isDirectory) 0 else f.length())
        }.sortedBy { it.displayName.lowercase() }
    }

    /** Enables or disables by renaming; returns the file's new location. */
    fun setEnabled(item: ContentFile, enabled: Boolean): File {
        if (item.enabled == enabled) return item.file
        val target = File(item.file.parentFile, if (enabled) item.file.name.removeSuffix(DISABLED) else item.file.name + DISABLED)
        if (target.exists()) throw IllegalStateException("${target.name} already exists")
        if (!item.file.renameTo(target)) throw IllegalStateException("Couldn't rename ${item.file.name}")
        return target
    }

    fun delete(item: ContentFile) = item.file.deleteRecursively()

    /** Copies a picked file into the right folder. [name] is sanitised; an existing file is not overwritten. */
    fun import(gameDir: File, kind: ContentKind, name: String, input: InputStream): File {
        val clean = safeName(name)
        val ext = clean.substringAfterLast('.', "").lowercase()
        require(ext in kind.extensions) { "${kind.folder} only accepts ${kind.extensions.joinToString { ".$it" }} files" }
        val dir = File(gameDir, kind.folder).apply { mkdirs() }
        var target = File(dir, clean); var n = 2
        while (target.exists() || File(dir, target.name + DISABLED).exists()) target = File(dir, clean.substringBeforeLast('.') + " ($n)." + ext).also { n++ }
        input.use { i -> target.outputStream().use { i.copyTo(it) } }
        return target
    }

    fun safeName(name: String): String =
        name.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[\\u0000-\\u001f:*?\"<>|]"), "_").trim().take(120).takeUnless { it.isEmpty() || it == "." || it == ".." } ?: "file"

    fun worlds(gameDir: File): List<WorldInfo> =
        File(gameDir, "saves").listFiles().orEmpty().filter { it.isDirectory && File(it, "level.dat").isFile }.map(::world).sortedByDescending { it.lastPlayed }

    fun world(folder: File): WorldInfo {
        val data = runCatching { Nbt.read(File(folder, "level.dat")).compound("Data") }.getOrNull()
        return WorldInfo(
            folder = folder,
            name = (data?.get("LevelName") as? String)?.takeIf { it.isNotBlank() } ?: folder.name,
            lastPlayed = data?.number("LastPlayed")?.toLong() ?: folder.lastModified(),
            gameMode = data?.number("GameType")?.toInt(),
            hardcore = (data?.number("hardcore")?.toInt() ?: 0) != 0,
            version = data?.compound("Version")?.get("Name") as? String,
            iconFile = File(folder, "icon.png").takeIf { it.isFile },
        )
    }

    fun servers(gameDir: File): List<ServerEntry> {
        val f = File(gameDir, "servers.dat")
        if (!f.isFile) return emptyList()
        val list = runCatching { Nbt.read(f)["servers"] as? List<*> }.getOrNull().orEmpty()
        return list.mapNotNull { e ->
            @Suppress("UNCHECKED_CAST") val m = e as? Map<String, Any?> ?: return@mapNotNull null
            val ip = m["ip"] as? String ?: return@mapNotNull null
            ServerEntry((m["name"] as? String)?.ifBlank { ip } ?: ip, ip)
        }
    }

    fun logs(gameDir: File): List<LogFile> {
        val logs = File(gameDir, "logs").listFiles().orEmpty().filter { it.isFile && (it.name.endsWith(".log") || it.name.endsWith(".log.gz")) }.map { LogFile(it, false) }
        val crashes = File(gameDir, "crash-reports").listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".txt") }.map { LogFile(it, true) }
        return (crashes + logs).sortedByDescending { it.file.lastModified() }
    }

    /** Last [maxBytes] of a log as text (gz logs are unpacked). */
    fun readLog(file: File, maxBytes: Int = 512 * 1024): String {
        if (file.name.endsWith(".gz")) return java.util.zip.GZIPInputStream(file.inputStream()).use { it.readBytes() }.let { b ->
            String(if (b.size > maxBytes) b.copyOfRange(b.size - maxBytes, b.size) else b)
        }
        java.io.RandomAccessFile(file, "r").use { raf ->
            val start = (raf.length() - maxBytes).coerceAtLeast(0)
            raf.seek(start)
            val buf = ByteArray((raf.length() - start).toInt())
            raf.readFully(buf)
            return String(buf)
        }
    }

    /**
     * Unpacks a world zip into `saves/`. The world is the folder holding level.dat (zip root or
     * a few folders down); returns the new world folder. Paths leaving `saves/` are refused.
     */
    fun importWorld(gameDir: File, zip: File, suggestedName: String): File = java.util.zip.ZipFile(zip).use { z ->
        val names = z.entries().asSequence().map { it.name }.toList()
        val levelDat = names.filter { it == "level.dat" || it.endsWith("/level.dat") }.minByOrNull { it.count { c -> c == '/' } }
            ?: throw IllegalArgumentException("That zip doesn't contain a world (no level.dat).")
        val prefix = levelDat.removeSuffix("level.dat")
        require(prefix.count { it == '/' } <= 3) { "The world is nested too deeply in the zip." }
        val saves = File(gameDir, "saves").apply { mkdirs() }
        val base = safeName(prefix.trimEnd('/').substringAfterLast('/').ifEmpty { suggestedName.removeSuffix(".zip") })
        var target = File(saves, base); var n = 2
        while (target.exists()) target = File(saves, "$base ($n)").also { n++ }
        val root = target.canonicalPath + File.separator
        z.entries().asSequence().filter { it.name.startsWith(prefix) && it.name.length > prefix.length }.forEach { e ->
            val out = File(target, e.name.removePrefix(prefix))
            require(out.canonicalPath.startsWith(root)) { "The zip tries to write outside the world folder." }
            if (e.isDirectory) out.mkdirs() else {
                out.parentFile?.mkdirs()
                z.getInputStream(e).use { input -> out.outputStream().use { input.copyTo(it) } }
            }
        }
        target
    }

    /** Screenshots, newest first. */
    fun screenshots(gameDir: File): List<File> =
        File(gameDir, "screenshots").listFiles().orEmpty().filter { it.isFile && it.extension.lowercase() in setOf("png", "jpg", "jpeg") }.sortedByDescending { it.lastModified() }

    fun folderSize(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}
