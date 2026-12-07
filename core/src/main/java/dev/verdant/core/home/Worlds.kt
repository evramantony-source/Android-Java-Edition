package dev.verdant.core.home

import dev.verdant.core.nbt.Nbt
import dev.verdant.core.nbt.NbtWriter
import dev.verdant.core.nbt.compound
import dev.verdant.core.nbt.number
import dev.verdant.core.repo.InstanceFiles
import dev.verdant.core.repo.WorldInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/** What the Worlds page shows about a world, read from its own files. */
data class WorldDetails(
    val info: WorldInfo,
    /** null when level.dat can't be read. */
    val seed: Long?,
    /** Sum of every player's play time from `stats/`, in seconds; null when there are no stats. */
    val playSeconds: Long?,
    val sizeBytes: Long,
    val spawnX: Int,
    val spawnZ: Int,
)

object Worlds {
    fun details(folder: File): WorldDetails {
        val data = runCatching { Nbt.read(File(folder, "level.dat")).compound("Data") }.getOrNull()
        return WorldDetails(
            info = InstanceFiles.world(folder),
            seed = data?.let(::seed),
            playSeconds = playTicks(folder)?.let { it / 20 },
            sizeBytes = InstanceFiles.folderSize(folder),
            spawnX = data?.number("SpawnX")?.toInt() ?: 0,
            spawnZ = data?.number("SpawnZ")?.toInt() ?: 0,
        )
    }

    /** `RandomSeed` before 1.16, `WorldGenSettings.seed` after. */
    fun seed(data: Map<String, Any?>): Long? =
        data.number("RandomSeed")?.toLong() ?: data.compound("WorldGenSettings")?.number("seed")?.toLong()

    /**
     * Play time in ticks from `stats/<uuid>.json`, all players added up: `minecraft:play_time`
     * (1.17+), `minecraft:play_one_minute` (1.13–1.16; ticks despite the name) or the flat
     * `stat.playOneMinute` (before 1.13).
     */
    fun playTicks(folder: File): Long? {
        val files = File(folder, "stats").listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
        if (files.isEmpty()) return null
        return files.sumOf { f ->
            runCatching {
                val o = Json.parseToJsonElement(f.readText()).jsonObject
                val custom = (o["stats"] as? JsonObject)?.get("minecraft:custom") as? JsonObject
                (custom?.get("minecraft:play_time") ?: custom?.get("minecraft:play_one_minute") ?: o["stat.playOneMinute"])?.jsonPrimitive?.longOrNull ?: 0L
            }.getOrDefault(0L)
        }
    }

    // Backups, copies, export ------------------------------------------------------------------------
    /** Zips [world] into [backupDir] as `<world>-<date>.zip`; returns the zip. */
    fun backup(world: File, backupDir: File): File {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        return File(backupDir, "${InstanceFiles.safeName(world.name)}-$stamp.zip").also { zip(world, it) }
    }

    fun backups(backupDir: File): List<File> =
        backupDir.listFiles { f -> f.isFile && f.name.endsWith(".zip") }.orEmpty().sortedByDescending { it.lastModified() }

    /** Restores a backup into `saves/` as a new world folder (the current world is never overwritten). */
    fun restore(zip: File, gameDir: File): File = InstanceFiles.importWorld(gameDir, zip, zip.nameWithoutExtension)

    /** Writes [world] as a zip with the world folder at its root (how worlds are usually shared). */
    fun zip(world: File, target: File) {
        target.parentFile?.mkdirs()
        val tmp = File(target.path + ".tmp")
        ZipOutputStream(tmp.outputStream().buffered()).use { out ->
            world.walkTopDown().filter { it.isFile && it.name != "session.lock" }.forEach { f ->
                out.putNextEntry(ZipEntry(world.name + "/" + f.relativeTo(world).invariantSeparatorsPath))
                f.inputStream().use { it.copyTo(out) }
                out.closeEntry()
            }
        }
        if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
    }

    /** Copies [world] into another game folder's `saves/` under a free name; returns the copy. */
    fun copy(world: File, targetGameDir: File): File {
        val saves = File(targetGameDir, "saves").apply { mkdirs() }
        var target = File(saves, world.name); var n = 2
        while (target.exists()) target = File(saves, "${world.name} ($n)").also { n++ }
        world.copyRecursively(target)
        File(target, "session.lock").delete()
        return target
    }

    // Seeds ---------------------------------------------------------------------------------------------
    /** A seed as the game reads it: a number is used as is, other text by its Java hash, blank is random. */
    fun parseSeed(text: String): Long {
        val t = text.trim()
        if (t.isEmpty()) return Random.nextLong()
        return t.toLongOrNull() ?: t.hashCode().toLong()
    }

    /**
     * Makes an empty world that the game generates from [seed] when it is first opened. The
     * level.dat uses the oldest format (no DataVersion), which every version since 1.8 upgrades
     * itself, and `initialized` 0 so the game picks the spawn point.
     */
    fun createSeedWorld(gameDir: File, name: String, seed: Long, gameMode: Int, hardcore: Boolean = false): File {
        val saves = File(gameDir, "saves").apply { mkdirs() }
        val base = InstanceFiles.safeName(name.trim().ifEmpty { "Seed $seed" })
        var folder = File(saves, base); var n = 2
        while (folder.exists()) folder = File(saves, "$base ($n)").also { n++ }
        folder.mkdirs()
        val data = linkedMapOf<String, Any?>(
            "LevelName" to name.trim().ifEmpty { "Seed $seed" },
            "RandomSeed" to seed,
            "generatorName" to "default",
            "generatorVersion" to 1,
            "MapFeatures" to 1.toByte(),
            "GameType" to gameMode,
            "hardcore" to (if (hardcore) 1 else 0).toByte(),
            "Difficulty" to (if (hardcore) 3 else 2).toByte(),
            "allowCommands" to (if (gameMode == 1) 1 else 0).toByte(),
            "initialized" to 0.toByte(),
            "SpawnX" to 0, "SpawnY" to 64, "SpawnZ" to 0,
            "Time" to 0L, "DayTime" to 0L,
            "LastPlayed" to System.currentTimeMillis(),
            "SizeOnDisk" to 0L,
            "version" to 19133,
            "raining" to 0.toByte(), "rainTime" to 0, "thundering" to 0.toByte(), "thunderTime" to 0,
        )
        NbtWriter.writeGzip(File(folder, "level.dat"), mapOf("Data" to data))
        return folder
    }
}
