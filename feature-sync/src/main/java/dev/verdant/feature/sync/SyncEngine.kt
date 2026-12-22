package dev.verdant.feature.sync

import dev.verdant.core.model.GlobalGameSettings
import dev.verdant.core.model.Instance
import dev.verdant.core.repo.InstanceRepository
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * A world in a snapshot: its fingerprint, and the fingerprints this copy went through ([history],
 * oldest first, including [hash]), as backed up or restored on the devices it passed. A copy whose
 * history holds another copy's fingerprint is newer than it; neither holding the other's is a conflict.
 */
@Serializable
data class WorldState(val hash: String, val history: List<String> = emptyList(), val size: Long = 0, val files: Int = 0)

/** The sidecar `<snapshot>.json` next to each snapshot zip, read to list backups without opening zips. */
@Serializable
data class SnapshotInfo(
    val format: Int = 1,
    /** The instance's identity across devices: the id it had where it was first backed up. */
    val syncId: String,
    val name: String,
    val mcVersion: String,
    val loader: String,
    val createdAt: Long,
    val device: String,
    val deviceId: String,
    val worlds: Map<String, WorldState> = emptyMap(),
    val settingsHash: String = "",
    val includesMods: Boolean = false,
    val modsHash: String = "",
    /** Zip file name in the same folder. */
    val file: String,
)

/** What this device knows about an instance's sync history (`.verdant-sync.json` in the instance folder). */
@Serializable
data class LocalSyncState(
    /** The [SnapshotInfo.syncId] when this instance was restored from another device. */
    val origin: String? = null,
    /** World → fingerprints it had on this device at each backup or restore (and those it was restored from), oldest first. */
    val worlds: Map<String, List<String>> = emptyMap(),
)

/** How a world in a backup compares with this device's copy. */
enum class WorldStatus {
    /** Not on this device yet. */
    NEW,
    /** Same as this device's copy. */
    SAME,
    /** The backup's copy grew out of this device's copy: safe to take. */
    BACKUP_NEWER,
    /** This device's copy grew out of the backup's: the backup is older. */
    DEVICE_NEWER,
    /** Changed on both since they last matched (or never matched): the player must choose. */
    CONFLICT,
}

enum class WorldChoice { SKIP, USE_BACKUP, KEEP_BOTH }

data class WorldPlan(val name: String, val status: WorldStatus, val remote: WorldState, val localHash: String?)

data class RestorePlan(val snapshot: SnapshotInfo, val local: Instance?, val worlds: List<WorldPlan>) {
    /** What happens to each world unless the player picks: only safe choices; conflicts are skipped until chosen. */
    fun defaults(): Map<String, WorldChoice> = worlds.associate {
        it.name to when (it.status) { WorldStatus.NEW, WorldStatus.BACKUP_NEWER -> WorldChoice.USE_BACKUP; else -> WorldChoice.SKIP }
    }
}

data class RemoteInstance(val syncId: String, val name: String, val snapshots: List<SnapshotInfo>) {
    val latest get() = snapshots.first()
}

data class BackupResult(val snapshot: SnapshotInfo?, val skipped: Boolean, val warnings: List<String>)

data class RestoreResult(val instance: Instance, val restoredWorlds: List<String>, val keptBoth: List<String>, val settings: Boolean, val mods: Int)

/**
 * Backup & sync (D-119). Each backup is a snapshot: one zip with the instance definition, its
 * game settings (options.txt, config/), its worlds and, optionally, its mods and packs, plus a
 * JSON sidecar. Snapshots are never overwritten; a device only prunes its own. Worlds carry a
 * fingerprint and the fingerprint the device had last synced, which is how a restore tells "only
 * the backup changed" (safe) from "both changed" (ask).
 */
class SyncEngine(
    private val folder: SyncFolder,
    private val instances: InstanceRepository,
    private val deviceId: String,
    private val deviceName: String,
    private val cacheDir: File,
) {
    // ------------------------------------------------------------------ local state

    private fun stateFile(instanceId: String) = File(instances.folder(instanceId), STATE)

    fun localState(instanceId: String): LocalSyncState =
        runCatching { json.decodeFromString(LocalSyncState.serializer(), stateFile(instanceId).readText()) }.getOrDefault(LocalSyncState())

    private fun saveState(instanceId: String, s: LocalSyncState) {
        val f = stateFile(instanceId)
        f.parentFile?.mkdirs()
        f.writeText(json.encodeToString(LocalSyncState.serializer(), s))
    }

    fun syncId(instance: Instance) = localState(instance.id).origin ?: instance.id

    // ------------------------------------------------------------------ listing

    fun remote(): List<RemoteInstance> = folder.list(INSTANCES).filter { it.isDir }.mapNotNull { dir ->
        val snaps = snapshots(dir.name)
        if (snaps.isEmpty()) null else RemoteInstance(dir.name, snaps.first().name, snaps)
    }.sortedByDescending { it.latest.createdAt }

    fun snapshots(syncId: String): List<SnapshotInfo> =
        folder.list("$INSTANCES/$syncId").filter { !it.isDir && it.name.endsWith(".json") }.mapNotNull { e ->
            runCatching { folder.read("$INSTANCES/$syncId/${e.name}")?.use { json.decodeFromString(SnapshotInfo.serializer(), it.readBytes().decodeToString()) } }.getOrNull()
        }.sortedByDescending { it.createdAt }

    // ------------------------------------------------------------------ backing up

    /** The files of a backup: zip path → file. */
    private data class Sources(val instance: List<Pair<String, File>>, val settings: List<Pair<String, File>>, val worlds: Map<String, List<Pair<String, File>>>, val mods: List<Pair<String, File>>)

    private fun sources(instance: Instance, global: GlobalGameSettings, includeMods: Boolean): Sources {
        val folderDir = instances.folder(instance.id)
        val game = instances.gameDirFor(instance, global)
        val inst = listOfNotNull(File(folderDir, InstanceRepository.FILE).takeIf { it.isFile }?.let { "instance/${InstanceRepository.FILE}" to it }) +
            (instance.iconPath?.let { File(folderDir, it) }?.takeIf { it.isFile && it.parentFile == folderDir }?.let { listOf("instance/${it.name}" to it) } ?: emptyList())
        val settings = listOfNotNull(File(game, "options.txt").takeIf { it.isFile }?.let { "game/options.txt" to it }) + files(game, "config")
        val saves = File(game, "saves")
        val worlds = saves.listFiles { f -> f.isDirectory && File(f, "level.dat").isFile }.orEmpty().sortedBy { it.name }
            .associate { w -> w.name to files(game, "saves/${w.name}").filter { !it.first.endsWith("/session.lock") } }
        val mods = if (includeMods) listOf("mods", "resourcepacks", "shaderpacks").flatMap { files(game, it) } else emptyList()
        return Sources(inst, settings, worlds, mods)
    }

    private fun files(game: File, rel: String): List<Pair<String, File>> {
        val dir = File(game, rel)
        if (!dir.isDirectory) return emptyList()
        return dir.walkTopDown().filter { it.isFile && !it.name.endsWith(".part") }
            .map { "game/" + it.relativeTo(game).invariantSeparatorsPath to it }.sortedBy { it.first }.toList()
    }

    /** Fingerprint of a world: every file's path and bytes, in path order. */
    private fun worldHash(files: List<Pair<String, File>>): Triple<String, Long, Int> {
        val md = MessageDigest.getInstance("SHA-1")
        var size = 0L
        val buf = ByteArray(64 * 1024)
        for ((name, f) in files) {
            md.update(name.substringAfter('/').substringAfter('/').substringAfter('/').toByteArray()); md.update(0)
            f.inputStream().use { i -> while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n); size += n } }
            md.update(0)
        }
        return Triple(hex(md.digest()), size, files.size)
    }

    /** Instance definition without what changes every session (play time), plus options.txt and config/. */
    private fun settingsHash(instance: Instance, s: Sources): String {
        val md = MessageDigest.getInstance("SHA-1")
        md.update(json.encodeToString(Instance.serializer(), instance.copy(lastPlayed = 0, playTimeMs = 0, pinned = false)).toByteArray())
        for ((name, f) in s.settings) { md.update(name.toByteArray()); md.update(f.readBytes()) }
        return hex(md.digest())
    }

    private fun modsHash(s: Sources): String {
        if (s.mods.isEmpty()) return ""
        val md = MessageDigest.getInstance("SHA-1")
        for ((name, f) in s.mods) md.update("$name:${f.length()}\n".toByteArray())
        return hex(md.digest())
    }

    /**
     * Backs up [instance]. Skips when nothing changed since this device's last snapshot (unless
     * [force]), keeps at most [keep] of this device's snapshots, and warns when a world was also
     * changed on another device since this one last synced (both copies stay in the folder).
     */
    fun backup(instance: Instance, global: GlobalGameSettings, includeMods: Boolean, keep: Int, force: Boolean = false, progress: (String) -> Unit = {}): BackupResult {
        val syncId = syncId(instance)
        val state = localState(instance.id)
        progress("Checking ${instance.name}")
        val src = sources(instance, global, includeMods)
        val worlds = src.worlds.mapValues { (name, files) ->
            val (hash, size, count) = worldHash(files)
            WorldState(hash, trim(state.worlds[name].orEmpty() + hash), size, count)
        }
        val sHash = settingsHash(instance, src)
        val mHash = modsHash(src)
        val existing = snapshots(syncId)
        val mine = existing.firstOrNull { it.deviceId == deviceId }
        if (!force && mine != null && mine.settingsHash == sHash && mine.includesMods == includeMods && mine.modsHash == mHash &&
            mine.worlds.mapValues { it.value.hash } == worlds.mapValues { it.value.hash }) {
            return BackupResult(mine, skipped = true, warnings = emptyList())
        }
        // Another device's newest copy and this one grew apart: both changed since they last matched.
        val warnings = worlds.mapNotNull { (name, w) ->
            val other = existing.firstOrNull { it.deviceId != deviceId && name in it.worlds } ?: return@mapNotNull null
            if (compare(w.hash, state.worlds[name].orEmpty(), other.worlds.getValue(name)) == WorldStatus.CONFLICT)
                "\"$name\" was also changed on ${other.device}. Both copies are kept in the backup folder; restore lets you pick which one to keep."
            else null
        }
        val created = System.currentTimeMillis()
        val taken = folder.list("$INSTANCES/$syncId").map { it.name.substringBeforeLast('.') }.toSet()
        val base = freeStamp(created) { "$it-${safe(deviceName)}-${deviceId.take(4)}".takeIf { n -> n !in taken } }
        val info = SnapshotInfo(
            syncId = syncId, name = instance.name, mcVersion = instance.mcVersion, loader = instance.loader.name, createdAt = created,
            device = deviceName, deviceId = deviceId, worlds = worlds, settingsHash = sHash, includesMods = includeMods, modsHash = mHash, file = "$base.zip",
        )
        val dir = "$INSTANCES/$syncId"
        progress("Uploading ${instance.name}")
        folder.write("$dir/$base.zip") { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry(META)); zip.write(json.encodeToString(SnapshotInfo.serializer(), info).toByteArray()); zip.closeEntry()
                val all = src.instance + src.settings + src.worlds.values.flatten() + src.mods
                for ((name, f) in all) {
                    if (!f.isFile) continue
                    zip.putNextEntry(ZipEntry(name).apply { time = f.lastModified() })
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
        // The sidecar goes last: a snapshot is only listed once its zip is complete.
        folder.write("$dir/$base.json") { it.write(json.encodeToString(SnapshotInfo.serializer(), info).toByteArray()) }
        saveState(instance.id, state.copy(worlds = state.worlds + worlds.mapValues { it.value.history }))
        prune(syncId, keep)
        return BackupResult(info, skipped = false, warnings = warnings)
    }

    /** Keeps this device's [keep] newest snapshots of [syncId]; other devices' snapshots are theirs to prune. */
    fun prune(syncId: String, keep: Int) {
        snapshots(syncId).filter { it.deviceId == deviceId }.drop(keep.coerceAtLeast(1)).forEach { s ->
            folder.delete("$INSTANCES/$syncId/${s.file}")
            folder.delete("$INSTANCES/$syncId/${s.file.removeSuffix(".zip")}.json")
        }
    }

    // ------------------------------------------------------------------ restoring

    /** The local instance a backup belongs to: same id, or restored from it earlier. */
    fun localFor(syncId: String): Instance? =
        instances.instances.value.firstOrNull { it.id == syncId && localState(it.id).origin == null }
            ?: instances.instances.value.firstOrNull { localState(it.id).origin == syncId }

    fun plan(snapshot: SnapshotInfo, global: GlobalGameSettings): RestorePlan {
        val local = localFor(snapshot.syncId)
        val state = local?.let { localState(it.id) }
        val localWorlds = local?.let { sources(it, global, false).worlds }.orEmpty()
        val worlds = snapshot.worlds.map { (name, remote) ->
            val lh = localWorlds[name]?.let { worldHash(it).first }
            val status = if (lh == null) WorldStatus.NEW else compare(lh, state?.worlds?.get(name).orEmpty(), remote)
            WorldPlan(name, status, remote, lh)
        }.sortedBy { it.name.lowercase() }
        return RestorePlan(snapshot, local, worlds)
    }

    /**
     * Restores what [choices] says from [plan]. A world this device changed is only replaced when
     * the player chose so; its old copy is moved to `.verdant/sync-replaced/` first. Settings and
     * game options are restored with [settings]; mods and packs are only added, never removed.
     */
    suspend fun restore(plan: RestorePlan, choices: Map<String, WorldChoice>, settings: Boolean, mods: Boolean, global: GlobalGameSettings, progress: (String) -> Unit = {}): RestoreResult {
        val snap = plan.snapshot
        progress("Downloading ${snap.name}")
        cacheDir.mkdirs()
        val tmp = File(cacheDir, "sync-${System.currentTimeMillis()}.zip")
        try {
            (folder.read("$INSTANCES/${snap.syncId}/${snap.file}") ?: error("The backup file ${snap.file} is missing from the folder.")).use { input ->
                tmp.outputStream().use { input.copyTo(it) }
            }
            return ZipFile(tmp).use { zip -> restoreFrom(zip, plan, choices, settings, mods, global, progress) }
        } finally {
            tmp.delete()
        }
    }

    private suspend fun restoreFrom(zip: ZipFile, plan: RestorePlan, choices: Map<String, WorldChoice>, settings: Boolean, mods: Boolean, global: GlobalGameSettings, progress: (String) -> Unit): RestoreResult {
        val snap = plan.snapshot
        var inst = plan.local
        if (inst == null) {
            progress("Creating ${snap.name}")
            // A new instance: its own folder (worlds land there), and this device's memory and Java.
            inst = instances.restoreFolder(null, snap.name, adjust = { it.copy(settings = it.settings.copy(versionIsolation = true, ramMb = null, javaRuntime = null)) }) { staging ->
                extract(zip, "instance/", staging)
                File(staging, STATE).writeText(json.encodeToString(LocalSyncState.serializer(), LocalSyncState(origin = snap.syncId)))
            }
        } else if (settings) {
            val remote = zip.getEntry("instance/${InstanceRepository.FILE}")?.let { e -> zip.getInputStream(e).use { runCatching { json.decodeFromString(Instance.serializer(), it.readBytes().decodeToString()) }.getOrNull() } }
            if (remote != null) inst = instances.update(inst.id) { cur ->
                // Keep what belongs to this device: memory, Java, renderer, and the name it has here.
                cur.copy(settings = remote.settings.copy(ramMb = cur.settings.ramMb, javaRuntime = cur.settings.javaRuntime, renderer = cur.settings.renderer),
                    mcVersion = remote.mcVersion, versionId = remote.versionId, loader = remote.loader, loaderVersion = remote.loaderVersion)
            } ?: inst
        }
        val instance = inst!!
        val game = instances.gameDirFor(instance, global)
        val replaced = File(game, ".verdant/sync-replaced")
        val stamp = stamp(System.currentTimeMillis())

        if (settings || plan.local == null) {
            progress("Restoring game settings")
            if (plan.local != null) {
                val aside = File(replaced, freeName(replaced, "settings-$stamp")).apply { mkdirs() }
                File(game, "options.txt").takeIf { it.isFile }?.copyTo(File(aside, "options.txt"), overwrite = true)
                File(game, "config").takeIf { it.isDirectory }?.copyRecursively(File(aside, "config"), overwrite = true)
            }
            extract(zip, "game/options.txt", File(game, "options.txt"), single = true)
            extract(zip, "game/config/", File(game, "config"))
        }

        val state = localState(instance.id)
        val newHistory = state.worlds.toMutableMap()
        val restored = ArrayList<String>()
        val both = ArrayList<String>()
        for (w in plan.worlds) {
            val choice = choices[w.name] ?: plan.defaults().getValue(w.name)
            when (choice) {
                WorldChoice.SKIP -> continue
                WorldChoice.USE_BACKUP -> {
                    progress("Restoring world ${w.name}")
                    val dest = File(game, "saves/${w.name}")
                    if (dest.exists()) {
                        // Never lose this device's copy: the last replaced copy of each world is kept.
                        val aside = File(replaced, w.name)
                        aside.deleteRecursively(); aside.parentFile?.mkdirs()
                        if (!dest.renameTo(aside)) { dest.copyRecursively(aside, overwrite = true); dest.deleteRecursively() }
                    }
                    extract(zip, "game/saves/${w.name}/", dest)
                    newHistory[w.name] = trim(newHistory[w.name].orEmpty() + w.remote.history + w.remote.hash)
                    restored += w.name
                }
                WorldChoice.KEEP_BOTH -> {
                    progress("Copying world ${w.name}")
                    val name = freeName(File(game, "saves"), "${w.name} (${snap.device})")
                    extract(zip, "game/saves/${w.name}/", File(game, "saves/$name"))
                    newHistory[name] = trim(w.remote.history + w.remote.hash)
                    both += name
                }
            }
        }
        var modCount = 0
        if (mods && snap.includesMods) {
            progress("Adding mods and packs")
            for (e in zip.entries().asSequence()) {
                val n = e.name
                if (e.isDirectory || !(n.startsWith("game/mods/") || n.startsWith("game/resourcepacks/") || n.startsWith("game/shaderpacks/"))) continue
                val out = safeTarget(game, n.removePrefix("game/")) ?: continue
                // Also skip a jar this device has turned off.
                if (out.exists() || File(out.path + ".disabled").exists()) continue
                out.parentFile?.mkdirs()
                zip.getInputStream(e).use { i -> out.outputStream().use { i.copyTo(it) } }
                modCount++
            }
        }
        saveState(instance.id, state.copy(origin = state.origin ?: snap.syncId.takeIf { it != instance.id }, worlds = newHistory))
        return RestoreResult(instance, restored, both, settings || plan.local == null, modCount)
    }

    /** How a backup's copy of a world relates to this device's ([local] now, [history] here). */
    private fun compare(local: String, history: List<String>, remote: WorldState): WorldStatus = when {
        local == remote.hash -> WorldStatus.SAME
        local in remote.history -> WorldStatus.BACKUP_NEWER
        remote.hash in history -> WorldStatus.DEVICE_NEWER
        else -> WorldStatus.CONFLICT
    }

    private fun trim(h: List<String>) = h.reversed().distinct().take(HISTORY).reversed()

    private fun safeTarget(root: File, rel: String): File? {
        val f = File(root, rel)
        return f.takeIf { it.canonicalPath.startsWith(root.canonicalPath + File.separator) }
    }

    private fun extract(zip: ZipFile, prefix: String, dest: File, single: Boolean = false) {
        if (single) {
            val e = zip.getEntry(prefix) ?: return
            dest.parentFile?.mkdirs()
            zip.getInputStream(e).use { i -> dest.outputStream().use { i.copyTo(it) } }
            return
        }
        for (e in zip.entries().asSequence()) {
            if (e.isDirectory || !e.name.startsWith(prefix)) continue
            val out = File(dest, e.name.removePrefix(prefix))
            if (!out.canonicalPath.startsWith(dest.canonicalPath + File.separator)) continue // no "../" escapes
            out.parentFile?.mkdirs()
            zip.getInputStream(e).use { i -> out.outputStream().use { i.copyTo(it) } }
            if (e.time > 0) out.setLastModified(e.time)
        }
    }

    private fun freeName(dir: File, base: String): String {
        var name = base.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        var n = 2
        while (File(dir, name).exists()) name = "$base $n".replace(Regex("[\\\\/:*?\"<>|]"), "_").also { n++ }
        return name
    }

    // ------------------------------------------------------------------ launcher settings

    /** Saves the launcher's settings (JSON from the app, no accounts) if they changed since this device's last copy. */
    fun backupLauncherSettings(settingsJson: String, keep: Int): Boolean {
        val mine = launcherCopies().filter { it.second == deviceId }
        val latest = mine.firstOrNull()?.let { folder.read("$LAUNCHER/${it.first}")?.use { s -> s.readBytes().decodeToString() } }
        if (latest == settingsJson) return false
        val taken = folder.list(LAUNCHER).map { it.name }.toSet()
        val name = freeStamp(System.currentTimeMillis()) { "settings-$it-${safe(deviceName)}-$deviceId.json".takeIf { n -> n !in taken } }
        folder.write("$LAUNCHER/$name") { it.write(settingsJson.toByteArray()) }
        mine.drop(keep.coerceAtLeast(1) - 1).forEach { folder.delete("$LAUNCHER/${it.first}") }
        return true
    }

    /** Newest saved launcher settings from any device: (file name, device name, JSON). */
    fun latestLauncherSettings(): Triple<String, String, String>? {
        val f = launcherCopies().firstOrNull() ?: return null
        val text = folder.read("$LAUNCHER/${f.first}")?.use { it.readBytes().decodeToString() } ?: return null
        return Triple(f.first, f.first.removePrefix("settings-").drop(16).substringBeforeLast('-').replace('_', ' '), text)
    }

    /** (file name, device id), newest first. */
    private fun launcherCopies(): List<Pair<String, String>> = folder.list(LAUNCHER)
        .filter { !it.isDir && it.name.startsWith("settings-") && it.name.endsWith(".json") }
        .map { it.name to it.name.removeSuffix(".json").substringAfterLast('-') }
        .sortedByDescending { it.first.removePrefix("settings-").take(15) }

    companion object {
        const val INSTANCES = "instances"
        const val LAUNCHER = "launcher"
        const val META = "verdant-sync.json"
        const val STATE = ".verdant-sync.json"
        /** Fingerprints remembered per world. */
        const val HISTORY = 40
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        fun stamp(t: Long): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(t))
        /** Names have one-second resolution: takes the next free second, so a backup never overwrites one made in the same second. */
        private inline fun freeStamp(t: Long, name: (String) -> String?): String {
            var at = t
            while (true) { name(stamp(at))?.let { return it }; at += 1000 }
        }
        fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').take(24).ifEmpty { "device" }

        @Suppress("unused")
        private fun InputStream.text() = readBytes().decodeToString()
    }
}
