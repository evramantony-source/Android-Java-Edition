package dev.verdant.core.install

import java.io.InputStream

/**
 * Every installable Minecraft version: Mojang's manifest plus the versions Mojang serves
 * but doesn't list (April Fools, combat tests, unobfuscated builds; Zalith's
 * `unlist_versions.json`), with readable names from `version-alias.csv`.
 */
class VersionCatalog(
    private val installer: VanillaInstaller,
    private val unlisted: () -> InputStream?,
    private val aliases: () -> InputStream?,
) {
    enum class Kind { RELEASE, SNAPSHOT, BETA, ALPHA, SPECIAL }

    data class GameVersion(val id: String, val kind: Kind, val releaseTime: String, val alias: String?, val entry: VersionManifest.Entry) {
        val label get() = alias?.let { "$id ($it)" } ?: id
    }

    data class Catalog(val latestRelease: String, val latestSnapshot: String, val versions: List<GameVersion>) {
        fun of(vararg kinds: Kind) = versions.filter { it.kind in kinds }
        fun find(id: String) = versions.firstOrNull { it.id == id }
    }

    suspend fun load(): Catalog {
        val manifest = installer.fetchManifest()
        val alias = readAliases()
        val listed = manifest.versions.map { it.toGame(alias) }
        val known = listed.mapTo(HashSet()) { it.id }
        val extra = readUnlisted().filter { it.id !in known }.map { it.toGame(alias, special = true) }
        return Catalog(manifest.latest.release, manifest.latest.snapshot, (listed + extra).sortedByDescending { it.releaseTime })
    }

    private fun VersionManifest.Entry.toGame(alias: Map<String, String>, special: Boolean = false) = GameVersion(
        id = id,
        kind = when {
            special && type != "old_alpha" && type != "old_beta" -> Kind.SPECIAL
            type == "release" -> Kind.RELEASE
            type == "snapshot" -> Kind.SNAPSHOT
            type == "old_beta" -> Kind.BETA
            type == "old_alpha" -> Kind.ALPHA
            else -> Kind.SPECIAL
        },
        releaseTime = releaseTime,
        alias = alias[id],
        entry = this,
    )

    private fun readUnlisted(): List<VersionManifest.Entry> = parseUnlisted(unlisted())

    companion object {
        fun parseUnlisted(stream: InputStream?): List<VersionManifest.Entry> = runCatching {
            stream?.use { LenientJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(VersionManifest.Entry.serializer()), it.reader().readText()) }
        }.getOrNull().orEmpty()
    }

    private fun readAliases(): Map<String, String> = runCatching {
        aliases()?.use { s ->
            s.reader().readLines().mapNotNull { line -> line.split(',', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
        }
    }.getOrNull().orEmpty()
}
