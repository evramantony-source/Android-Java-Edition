package dev.verdant.controls

import java.io.InputStream
import com.movtery.layer_controller.data.lang.TranslatableString
import com.movtery.layer_controller.layout.ControlLayout
import com.movtery.layer_controller.layout.EmptyControlLayout
import com.movtery.layer_controller.layout.createNewLayer
import com.movtery.layer_controller.layout.loadLayoutFromFile
import com.movtery.layer_controller.layout.loadLayoutFromString
import com.movtery.layer_controller.utils.saveToFile
import java.io.File

/** One layout file in the layouts folder. [problem] is set when the file can't be read. */
data class LayoutEntry(
    val fileName: String,
    val name: String,
    val author: String,
    val description: String,
    val version: String,
    val problem: String? = null,
) {
    val isDefault get() = fileName == LayoutStore.DEFAULT
}

/**
 * Control layouts as files in `controls/layouts/`, in Zalith Launcher 2's format, so layouts
 * made there import here unchanged. `default.json` is upstream's default layout and is put back
 * if it goes missing; [defaultLayout] opens upstream's copy (the [ASSET] in the app's assets).
 */
class LayoutStore(private val dir: File, private val defaultLayout: () -> InputStream) {

    fun ensureDefault() {
        val f = File(dir, DEFAULT)
        if (f.isFile) return
        dir.mkdirs()
        defaultLayout().use { input -> f.outputStream().use { input.copyTo(it) } }
    }

    fun list(): List<LayoutEntry> {
        ensureDefault()
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
            .map { f -> entry(f) }
            .sortedWith(compareByDescending<LayoutEntry> { it.isDefault }.thenBy { it.name.lowercase() })
    }

    private fun entry(f: File): LayoutEntry = try {
        val l = loadLayoutFromFile(f)
        LayoutEntry(f.name, l.info.name.text().ifBlank { f.nameWithoutExtension }, l.info.author.text(), l.info.description.text(), l.info.versionName)
    } catch (e: Exception) {
        LayoutEntry(f.name, f.nameWithoutExtension, "", "", "", e.message ?: e.javaClass.simpleName)
    }

    fun file(name: String): File = File(dir, name.ifBlank { DEFAULT })

    fun exists(name: String) = name.isNotBlank() && File(dir, name).isFile

    /** The layout [name], or the default layout when it is missing or broken. */
    fun load(name: String): Pair<String, ControlLayout> {
        ensureDefault()
        val f = file(name)
        if (f.isFile && f.name != DEFAULT) runCatching { return f.name to loadLayoutFromFile(f) }
        return DEFAULT to runCatching { loadLayoutFromFile(File(dir, DEFAULT)) }.getOrElse {
            // A broken default is replaced by upstream's copy.
            File(dir, DEFAULT).delete(); ensureDefault(); loadLayoutFromFile(File(dir, DEFAULT))
        }
    }

    /** Checks [text] is a layout and saves it under a free name based on [suggested]; returns the file name. */
    fun import(text: String, suggested: String): String {
        val layout = try {
            loadLayoutFromString(text)
        } catch (e: IllegalArgumentException) {
            throw LayoutException("This layout was made with a newer version of the editor. Update the launcher and try again.")
        } catch (e: Exception) {
            throw LayoutException("This file isn't a control layout this launcher can read (${e.message ?: e.javaClass.simpleName}).")
        }
        val base = safeBase(layout.info.name.text().ifBlank { suggested.substringBeforeLast('.') })
        val name = freeName(base)
        dir.mkdirs()
        File(dir, name).writeText(text)
        return name
    }

    suspend fun save(name: String, layout: ControlLayout) = layout.saveToFile(file(name))

    /** A new layout with one empty layer; returns its file name. */
    suspend fun create(title: String, layerName: String): String {
        val name = freeName(safeBase(title))
        val layout = EmptyControlLayout.copy(
            info = EmptyControlLayout.info.copy(name = TranslatableString(title, emptyList())),
            layers = listOf(createNewLayer(layerName)),
        )
        layout.saveToFile(File(dir, name))
        return name
    }

    fun duplicate(name: String): String {
        val src = file(name)
        val copy = freeName(src.nameWithoutExtension + "-copy")
        src.copyTo(File(dir, copy))
        return copy
    }

    /** Deleting the default restores upstream's copy. */
    fun delete(name: String) {
        file(name).delete()
        ensureDefault()
    }

    private fun freeName(base: String): String {
        var n = "$base.json"
        var i = 2
        while (File(dir, n).exists()) n = "$base-${i++}.json"
        return n
    }

    companion object {
        const val DEFAULT = "default.json"
        const val ASSET = "controls/default_layout.json"

        fun safeBase(s: String): String =
            s.trim().replace(Regex("[^A-Za-z0-9 ._-]"), "_").replace(' ', '_').trim('.', '_').take(48).ifBlank { "layout" }
    }
}

class LayoutException(message: String) : Exception(message)

internal fun TranslatableString.text(): String = runCatching { translate() }.getOrDefault(default)
