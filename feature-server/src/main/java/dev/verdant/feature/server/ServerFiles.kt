package dev.verdant.feature.server

import dev.verdant.core.repo.ModMetadata
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Per-instance server settings, in `<instance folder>/server/verdant-server.json`. */
@Serializable
data class ServerSettings(
    /** World folder inside the server folder. */
    val world: String = "world",
    /** Singleplayer world to copy into [world] before the next start (then cleared). */
    val copyFrom: String? = null,
    val gameMode: String = "survival",
    val difficulty: String = "normal",
    val maxPlayers: Int = 5,
    /** Off lets offline (non-Microsoft) accounts join, and anyone to use any name. */
    val onlineMode: Boolean = true,
    val ramMb: Int = 0,
    val port: Int = 25565,
    val motd: String = "",
    val eulaAccepted: Boolean = false,
    val viewDistance: Int = 8,
    val backupsToKeep: Int = 5,
)

/** Pure helpers for the server folder (D-120). */
object ServerFiles {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    const val SETTINGS = "verdant-server.json"
    const val RCON_OFFSET = 10

    fun loadSettings(dir: File): ServerSettings =
        runCatching { json.decodeFromString(ServerSettings.serializer(), File(dir, SETTINGS).readText()) }.getOrDefault(ServerSettings())

    fun saveSettings(dir: File, s: ServerSettings) {
        dir.mkdirs()
        File(dir, SETTINGS).writeText(json.encodeToString(ServerSettings.serializer(), s))
    }

    /** A password for RCON, which the launcher uses for the console; it never leaves the phone. */
    fun newPassword(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        val r = SecureRandom()
        return (1..32).map { chars[r.nextInt(chars.length)] }.joinToString("")
    }

    /**
     * Writes `server.properties`: the settings Verdant manages are set, every other line the
     * player or a mod wrote is kept as it is.
     */
    fun writeProperties(dir: File, s: ServerSettings, rconPassword: String, name: String) {
        val f = File(dir, "server.properties")
        val managed = linkedMapOf(
            "level-name" to s.world,
            "gamemode" to s.gameMode,
            "difficulty" to s.difficulty,
            "max-players" to s.maxPlayers.toString(),
            "online-mode" to s.onlineMode.toString(),
            "server-port" to s.port.toString(),
            "motd" to (s.motd.ifBlank { name }).replace("\n", " "),
            "view-distance" to s.viewDistance.toString(),
            "simulation-distance" to minOf(s.viewDistance, 8).toString(),
            // The console uses RCON on the phone itself, with a random password.
            "enable-rcon" to "true",
            "rcon.port" to (s.port + RCON_OFFSET).toString(),
            "rcon.password" to rconPassword,
            "broadcast-rcon-to-ops" to "false",
            "enable-query" to "false",
        )
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        if (f.isFile) for (line in f.readLines()) {
            val key = line.substringBefore('=').trim()
            if (!line.trimStart().startsWith("#") && line.contains('=') && key in managed) {
                out += "$key=${escape(managed.getValue(key))}"; seen += key
            } else out += line
        }
        managed.forEach { (k, v) -> if (k !in seen) out += "$k=${escape(v)}" }
        dir.mkdirs()
        f.writeText(out.joinToString("\n") + "\n")
    }

    /** server.properties is read as Java properties: backslashes and non-ASCII need escapes. */
    private fun escape(v: String) = buildString {
        for (c in v) when {
            c == '\\' -> append("\\\\")
            c.code > 126 -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
    }

    fun readProperties(dir: File): Map<String, String> = File(dir, "server.properties").takeIf { it.isFile }?.readLines().orEmpty()
        .filter { it.contains('=') && !it.trimStart().startsWith("#") }.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

    /** The player agreed to Mojang's EULA in the app; the server refuses to start without this file. */
    fun writeEula(dir: File) {
        dir.mkdirs()
        File(dir, "eula.txt").writeText("# Accepted in Verdant Launcher by the player (https://aka.ms/MinecraftEULA)\neula=true\n")
    }

    /**
     * Splits a Java argument file (`unix_args.txt`, `user_jvm_args.txt`) the way the `java`
     * launcher does: whitespace between arguments, quotes keep spaces, `#` starts a comment line.
     */
    fun argFile(text: String): List<String> {
        val out = ArrayList<String>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val sb = StringBuilder()
            var quote: Char? = null
            var has = false
            for (c in line) {
                when {
                    quote != null && c == quote -> quote = null
                    quote == null && (c == '"' || c == '\'') -> { quote = c; has = true }
                    quote == null && c.isWhitespace() -> { if (has || sb.isNotEmpty()) out += sb.toString(); sb.clear(); has = false }
                    else -> sb.append(c)
                }
            }
            if (has || sb.isNotEmpty()) out += sb.toString()
        }
        return out
    }

    /** One instance mod and whether it goes to the server. */
    data class ServerMod(val file: String, val name: String, val onServer: Boolean, val reason: String)

    /** Enabled instance mods; client-only ones (by their own metadata) stay off the server. */
    fun serverMods(instanceMods: File): List<ServerMod> =
        instanceMods.listFiles { f -> f.isFile && f.name.endsWith(".jar") }.orEmpty().sortedBy { it.name.lowercase() }.map { f ->
            val m = ModMetadata.read(f)
            val client = m?.environment == "client"
            ServerMod(f.name, m?.name ?: f.name, !client, if (client) "client-only" else "")
        }

    /**
     * Makes `<server>/mods` hold exactly the instance's server-side mods. Jars the player put
     * straight into the server folder (not copied by Verdant) are left alone.
     */
    fun syncMods(instanceMods: File, serverDir: File): List<ServerMod> {
        val mods = serverMods(instanceMods)
        val dest = File(serverDir, "mods").apply { mkdirs() }
        val marker = File(dest, ".verdant-copied")
        val copiedBefore = marker.takeIf { it.isFile }?.readLines()?.filter { it.isNotBlank() }?.toSet().orEmpty()
        val want = mods.filter { it.onServer }.map { it.file }.toSet()
        for (name in copiedBefore - want) File(dest, name).delete()
        for (name in want) {
            val src = File(instanceMods, name)
            val out = File(dest, name)
            if (!out.isFile || out.length() != src.length() || out.lastModified() < src.lastModified()) src.copyTo(out, overwrite = true)
        }
        marker.writeText(want.sorted().joinToString("\n"))
        return mods
    }

    /** Copies a singleplayer world into the server folder (replacing the server world of that name). */
    fun copyWorld(from: File, serverDir: File, name: String) {
        val dest = File(serverDir, name)
        dest.deleteRecursively()
        from.copyRecursively(dest, overwrite = true)
        File(dest, "session.lock").delete()
    }

    /** Zips the world before a start; keeps the newest [keep]. Returns the zip, or null when there is no world yet. */
    fun backupWorld(serverDir: File, world: String, keep: Int, now: Long = System.currentTimeMillis()): File? {
        val w = File(serverDir, world)
        if (!File(w, "level.dat").isFile) return null
        val dir = File(serverDir, "backups").apply { mkdirs() }
        val format = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT)
        fun at(t: Long) = File(dir, "${world.replace(Regex("[^A-Za-z0-9._-]"), "_")}-${format.format(Date(t))}.zip")
        // One-second names: take the next free second rather than overwrite an earlier backup.
        val zip = at(generateSequence(now) { it + 1000 }.first { !at(it).exists() })
        val part = File(dir, zip.name + ".part")
        ZipOutputStream(part.outputStream().buffered()).use { z ->
            w.walkTopDown().filter { it.isFile && it.name != "session.lock" }.forEach { f ->
                z.putNextEntry(ZipEntry("$world/" + f.relativeTo(w).invariantSeparatorsPath).apply { time = f.lastModified() })
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
        if (!part.renameTo(zip)) { part.delete(); throw ServerException("The world couldn't be backed up, so the server wasn't started.") }
        dir.listFiles { f -> f.name.endsWith(".zip") }.orEmpty().sortedByDescending { it.name }.drop(keep.coerceAtLeast(1)).forEach { it.delete() }
        return zip
    }

    /** The packet Minecraft clients listen for on 224.0.2.60:4445 to list LAN games. */
    fun lanAnnouncement(motd: String, port: Int) = "[MOTD]${motd.replace("[", "(").replace("]", ")")}[/MOTD][AD]$port[/AD]"

    /** IPv4 addresses friends on the same network can use, Wi-Fi first. */
    fun localAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .sortedBy { if (it.name.startsWith("wlan")) 0 else if (it.name.startsWith("ap") || it.name.startsWith("swlan")) 1 else 2 }
            .flatMap { ni -> ni.inetAddresses.toList().filterIsInstance<Inet4Address>().map { it.hostAddress ?: "" } }
            .filter { it.isNotEmpty() }.distinct()
    }.getOrDefault(emptyList())

    /** "Player joined the game" / "left the game" lines in the console (vanilla and loaders write the same text). */
    private val JOINED = Regex("""\]: (\S+) joined the game""")
    private val LEFT = Regex("""\]: (\S+) left the game""")

    fun playersAfter(line: String, players: List<String>): List<String> {
        JOINED.find(line)?.let { m -> return (players + m.groupValues[1]).distinct() }
        LEFT.find(line)?.let { m -> return players - m.groupValues[1] }
        return players
    }

    /** RCON "list": "There are 1 of a max of 5 players online: Steve" (also "1/5 players online: Steve"). */
    fun parseList(reply: String): List<String>? {
        if (!reply.contains("online", ignoreCase = true)) return null
        val names = reply.substringAfter(':', "").trim()
        return if (names.isEmpty()) emptyList() else names.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Lines the launcher's own RCON connections cause; they would fill the console every few seconds. */
    private val RCON_NOISE = Regex("""Thread RCON Client /127\.0\.0\.1 (started|shutting down)""")
    fun isNoise(line: String) = RCON_NOISE.containsMatchIn(line)

    /** True when the console line says the server finished starting. */
    fun isReady(line: String) = line.contains("]: Done (") && line.contains("For help, type")

}

/** Reads the lines added to a growing log since the last call; a half-written last line waits for the rest. */
class LineTail(private val file: File) {
    private var offset = 0L

    fun next(): List<String> {
        if (!file.isFile) return emptyList()
        java.io.RandomAccessFile(file, "r").use { raf ->
            val n = (raf.length() - offset).coerceAtMost(1L shl 20).toInt()
            if (n <= 0) return emptyList()
            raf.seek(offset)
            val bytes = ByteArray(n); raf.readFully(bytes)
            val end = bytes.lastIndexOf('\n'.code.toByte())
            // A line longer than the buffer is taken in pieces instead of waiting forever.
            val used = if (end >= 0) end + 1 else if (n == 1 shl 20) n else return emptyList()
            offset += used
            return String(bytes, 0, used, Charsets.UTF_8).lines().filter { it.isNotBlank() }
        }
    }
}
