/*
 * Port of Zalith Launcher 2 game/launch/MCOptions.kt + handler/GameHandler.kt option tweaks
 * (GPL-3.0). Modified for Verdant Launcher.
 *
 * Original code Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors.
 * This file is part of Verdant Launcher and is licensed under GPL-3.0-or-later.
 */
package dev.verdant.engine.launch

import android.content.Context
import dev.verdant.engine.versions.GameVersions
import java.io.File

object Options {
    // Release times of the versions where these old option formats changed (from Mojang's
    // manifest). Only versions released before them are treated the old way; anything newer,
    // or not known yet, uses today's format.
    private const val RELEASE_1_11 = "2016-11-14T14:34:40+00:00"
    private const val RELEASE_1_13 = "2018-07-18T15:11:46+00:00"

    /**
     * [graphicsApi] (upstream GraphicsApi): "default_opengl" = OpenGL unless the player chose,
     * "default" = the game decides unless the player chose, "opengl" / "vulkan" = forced.
     */
    fun apply(context: Context, gameDir: File, width: Int, height: Int, mcVersion: String, graphicsApi: String = "default_opengl") {
        val file = File(gameDir, "options.txt")
        val existing = if (file.exists()) file.readLines() else emptyList()
        val map = startingOptions(existing) { context.assets.open("game/options.txt").bufferedReader().readLines() }
        map["fullscreen"] = "false"
        map["touchscreen"] = "false"
        if (GameVersions.releasedBefore(mcVersion, RELEASE_1_13)) {
            // Old versions map Shift+W and '@' to F11/F6 through LWJGL2 keycodes.
            map["key_key.fullscreen"] = "0"
            map["key_key.streamStartStop"] = "0"
            map["key_key.streamPauseUnpause"] = "0"
        }
        map["overrideWidth"] = width.toString()
        map["overrideHeight"] = height.toString()
        // Versions with a Vulkan backend start on OpenGL (every bundled renderer provides it)
        // unless the player already chose a backend in game. Same rules as upstream.
        val backend = "preferredGraphicsBackend"
        when (graphicsApi) {
            "opengl" -> map[backend] = "\"opengl\""
            "vulkan" -> map[backend] = "\"vulkan\""
            "default" -> map.putIfAbsent(backend, "\"default\"")
            else -> map.putIfAbsent(backend, "\"opengl\"")
        }
        if (!map.containsKey("lang")) map["lang"] = localeLang(mcVersion)
        val tmp = File(file.parentFile, "options.txt.tmp")
        tmp.writeText(map.entries.joinToString("\n") { "${it.key}:${it.value}" })
        if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
    }

    /**
     * The options a launch starts from: [existing] lines over the phone defaults when the game
     * hasn't saved the file yet. The game always saves `renderDistance`; a file without it was
     * made before the first start (a resource pack turned on, a pack test instance) and would
     * otherwise leave the game on desktop settings.
     */
    internal fun startingOptions(existing: List<String>, defaults: () -> List<String>): LinkedHashMap<String, String> {
        val map = LinkedHashMap<String, String>()
        fun read(lines: List<String>) = lines.forEach { line ->
            val i = line.indexOf(':'); if (i > 0) map[line.take(i)] = line.substring(i + 1)
        }
        if (existing.none { it.startsWith("renderDistance:") }) runCatching { read(defaults()) }
        read(existing)
        return map
    }

    /** 1.11+ uses lowercase language codes. */
    private fun localeLang(mcVersion: String): String {
        val l = java.util.Locale.getDefault()
        val country = l.country.ifEmpty { if (l.language == "en") "us" else l.language }
        val code = "${l.language}_$country"
        return if (!GameVersions.releasedBefore(mcVersion, RELEASE_1_11)) code.lowercase() else "${l.language}_${country.uppercase()}"
    }
}
