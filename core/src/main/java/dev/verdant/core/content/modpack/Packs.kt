package dev.verdant.core.content.modpack

import dev.verdant.core.content.ContentException
import dev.verdant.core.content.arr
import dev.verdant.core.content.bool
import dev.verdant.core.content.long
import dev.verdant.core.content.o
import dev.verdant.core.content.obj
import dev.verdant.core.content.str
import dev.verdant.core.install.LenientJson
import dev.verdant.core.model.LoaderType
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.util.zip.ZipFile

enum class PackFormat { MRPACK, CURSEFORGE, MCBBS, MULTIMC, VERDANT }

/** What a modpack file says about itself; read without installing anything. */
data class PackInfo(
    val format: PackFormat,
    val name: String,
    val version: String?,
    val summary: String?,
    val mcVersion: String,
    val loader: LoaderType,
    /** As written in the pack, e.g. "47.2.0" for Forge; resolved against the loader's list on install. */
    val loaderVersion: String?,
    /** Number of files to download. */
    val downloads: Int,
)

/** Launch settings an MCBBS pack asks for; applied to the new instance. */
data class McbbsLaunch(val jvmArgs: String?, val gameArgs: String?, val minMemoryMb: Int?)

/** One file a Modrinth pack downloads. */
data class MrpackFile(val path: String, val urls: List<String>, val sha1: String, val size: Long, val clientUnsupported: Boolean)

/** One file a CurseForge pack lists. */
data class CfPackFile(val projectId: Long, val fileId: Long, val required: Boolean)

/** Reading the descriptor files of each pack format. Pure, for unit tests. */
object Packs {
    const val MR_INDEX = "modrinth.index.json"
    const val CF_MANIFEST = "manifest.json"
    const val VERDANT_INSTANCE = "verdant-instance.json"
    const val MCBBS_META = "mcbbs.packmeta"

    /** Hosts a Modrinth pack may download from (Modrinth's own pack rules). */
    val MRPACK_HOSTS = setOf("cdn.modrinth.com", "github.com", "raw.githubusercontent.com", "gitlab.com")

    fun detect(zip: ZipFile): PackFormat {
        val names = zip.entries().asSequence().map { it.name }.toList()
        return when {
            MR_INDEX in names -> PackFormat.MRPACK
            VERDANT_INSTANCE in names -> PackFormat.VERDANT
            // Zalith's order: an MCBBS pack may also carry a CurseForge-style manifest.json.
            MCBBS_META in names -> PackFormat.MCBBS
            CF_MANIFEST in names -> when (manifestKind(zip.text(CF_MANIFEST))) {
                PackFormat.CURSEFORGE -> PackFormat.CURSEFORGE
                PackFormat.MCBBS -> PackFormat.MCBBS
                else -> multiMcRoot(names)?.let { PackFormat.MULTIMC } ?: throw notAPack()
            }
            multiMcRoot(names) != null -> PackFormat.MULTIMC
            else -> throw notAPack()
        }
    }

    private fun notAPack() = ContentException(
        "This file isn't a modpack the launcher can read.",
        "Supported: Modrinth .mrpack, CurseForge modpack .zip, MCBBS modpack .zip, MultiMC/Prism instance .zip and launcher exports.",
    )

    /** Both formats call themselves "minecraftModpack"; CurseForge has a `minecraft` section, MCBBS has `addons`. */
    fun manifestKind(json: String): PackFormat? {
        val o = runCatching { LenientJson.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
        if (o.str("manifestType") != "minecraftModpack") return null
        return when {
            o.obj("minecraft") != null -> PackFormat.CURSEFORGE
            o.arr("addons").any { it.o?.str("id") == "game" } -> PackFormat.MCBBS
            else -> null
        }
    }

    /** mcbbs.packmeta (or an MCBBS manifest.json): game version and loader from `addons`. */
    fun mcbbsInfo(json: String): Pair<PackInfo, McbbsLaunch> {
        val o = LenientJson.parseToJsonElement(json).jsonObject
        val addons = o.arr("addons").mapNotNull { it.o }
        fun v(id: String) = addons.firstOrNull { it.str("id") == id }?.str("version")?.trim()?.ifEmpty { null }
        val mc = v("game") ?: throw ContentException("The pack doesn't say which Minecraft version it needs.")
        val (loader, lv) = when {
            v("neoforge") != null -> LoaderType.NEOFORGE to v("neoforge")
            v("forge") != null -> LoaderType.FORGE to v("forge")
            v("quilt") != null -> LoaderType.QUILT to v("quilt")
            v("fabric") != null -> LoaderType.FABRIC to v("fabric")
            v("optifine") != null -> LoaderType.OPTIFINE to optiFineEdition(mc, v("optifine")!!)
            else -> LoaderType.VANILLA to null
        }
        val li = o.obj("launchInfo")
        fun args(key: String) = li?.arr(key)?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }?.joinToString(" ")?.trim()?.ifEmpty { null }
        val launch = McbbsLaunch(args("javaArgument"), args("launchArgument"), li?.long("minMemory")?.toInt()?.takeIf { it > 0 })
        val summary = o.str("author")?.trim()?.ifEmpty { null }?.let { "by $it" } ?: o.str("description")
        return PackInfo(PackFormat.MCBBS, o.str("name") ?: "Modpack", o.str("version"), summary, mc, loader, lv, 0) to launch
    }

    /** The OptiFine edition an MCBBS pack names next to Forge ("HD_U_I6", sometimes with the game version in front). */
    fun mcbbsOptiFine(json: String): String? {
        val o = LenientJson.parseToJsonElement(json).jsonObject
        val addons = o.arr("addons").mapNotNull { it.o }
        val mc = addons.firstOrNull { it.str("id") == "game" }?.str("version") ?: return null
        return addons.firstOrNull { it.str("id") == "optifine" }?.str("version")?.let { optiFineEdition(mc, it) }
    }

    private fun optiFineEdition(mc: String, v: String) = v.trim().removePrefix("${mc}_").removePrefix("$mc-")

    /** Folder prefix ("" or "Name/") that holds mmc-pack.json. */
    fun multiMcRoot(names: List<String>): String? =
        names.firstOrNull { it == "mmc-pack.json" || (it.endsWith("/mmc-pack.json") && it.count { c -> c == '/' } == 1) }?.removeSuffix("mmc-pack.json")

    fun mrpackInfo(json: String): Pair<PackInfo, List<MrpackFile>> {
        val o = LenientJson.parseToJsonElement(json).jsonObject
        if (o.str("game") != null && o.str("game") != "minecraft") throw ContentException("This pack is for ${o.str("game")}, not Minecraft.")
        val deps = o.obj("dependencies") ?: JsonObject(emptyMap())
        val mc = deps.str("minecraft") ?: throw ContentException("The pack doesn't say which Minecraft version it needs.")
        val (loader, lv) = when {
            deps.str("neoforge") != null -> LoaderType.NEOFORGE to deps.str("neoforge")
            deps.str("forge") != null -> LoaderType.FORGE to deps.str("forge")
            deps.str("quilt-loader") != null -> LoaderType.QUILT to deps.str("quilt-loader")
            deps.str("fabric-loader") != null -> LoaderType.FABRIC to deps.str("fabric-loader")
            else -> LoaderType.VANILLA to null
        }
        val files = o.arr("files").mapNotNull { it.o }.map { f ->
            MrpackFile(
                path = f.str("path").orEmpty(),
                urls = f.arr("downloads").mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content },
                sha1 = f.obj("hashes")?.str("sha1").orEmpty(),
                size = f.long("fileSize"),
                clientUnsupported = f.obj("env")?.str("client") == "unsupported",
            )
        }
        val info = PackInfo(PackFormat.MRPACK, o.str("name") ?: "Modpack", o.str("versionId"), o.str("summary"), mc, loader, lv, files.count { !it.clientUnsupported })
        return info to files
    }

    fun curseForgeInfo(json: String): Triple<PackInfo, List<CfPackFile>, String> {
        val o = LenientJson.parseToJsonElement(json).jsonObject
        val mcObj = o.obj("minecraft") ?: throw ContentException("The pack's manifest has no Minecraft section.")
        val mc = mcObj.str("version") ?: throw ContentException("The pack doesn't say which Minecraft version it needs.")
        val loaders = mcObj.arr("modLoaders").mapNotNull { it.o }
        val id = (loaders.firstOrNull { it.bool("primary") == true } ?: loaders.firstOrNull())?.str("id")
        val (loader, lv) = cfLoader(id)
        val files = o.arr("files").mapNotNull { it.o }.map { CfPackFile(it.long("projectID"), it.long("fileID"), it.bool("required") != false) }
        val info = PackInfo(PackFormat.CURSEFORGE, o.str("name") ?: "Modpack", o.str("version"), o.str("author")?.let { "by $it" }, mc, loader, lv, files.count { it.required })
        return Triple(info, files, o.str("overrides") ?: "overrides")
    }

    /** "forge-47.2.0" → FORGE to "47.2.0". */
    fun cfLoader(id: String?): Pair<LoaderType, String?> {
        if (id.isNullOrBlank()) return LoaderType.VANILLA to null
        val name = id.substringBefore('-').lowercase()
        val v = id.substringAfter('-', "").ifBlank { null }
        return when (name) {
            "forge" -> LoaderType.FORGE
            "neoforge" -> LoaderType.NEOFORGE
            "fabric" -> LoaderType.FABRIC
            "quilt" -> LoaderType.QUILT
            else -> throw ContentException("This pack needs the \"$name\" loader, which the launcher doesn't support.")
        } to v
    }

    /** mmc-pack.json components → game version and loader. */
    fun multiMcInfo(packJson: String, instanceCfg: String?): PackInfo {
        val comps = LenientJson.parseToJsonElement(packJson).jsonObject.arr("components").mapNotNull { it.o }
        fun ver(uid: String) = comps.firstOrNull { it.str("uid") == uid }?.let { it.str("version") ?: it.str("cachedVersion") }
        val mc = ver("net.minecraft") ?: throw ContentException("The instance doesn't say which Minecraft version it uses.")
        val legacyFabric = comps.any { it.str("uid") == "net.legacyfabric.intermediary" }
        val (loader, lv) = when {
            ver("net.neoforged") != null -> LoaderType.NEOFORGE to ver("net.neoforged")
            ver("net.minecraftforge") != null -> LoaderType.FORGE to ver("net.minecraftforge")
            ver("org.quiltmc.quilt-loader") != null -> LoaderType.QUILT to ver("org.quiltmc.quilt-loader")
            ver("net.fabricmc.fabric-loader") != null -> (if (legacyFabric) LoaderType.LEGACY_FABRIC else LoaderType.FABRIC) to ver("net.fabricmc.fabric-loader")
            else -> LoaderType.VANILLA to null
        }
        val name = instanceCfg?.lines()?.firstOrNull { it.startsWith("name=") }?.substringAfter("name=")?.trim()?.ifBlank { null }
        return PackInfo(PackFormat.MULTIMC, name ?: "Imported $mc", null, null, mc, loader, lv, 0)
    }

    /** Resolves [rel] inside [root], refusing absolute paths and "..". */
    fun safeChild(root: File, rel: String): File? {
        val clean = rel.replace('\\', '/').trimStart('/')
        if (clean.isEmpty() || clean.split('/').any { it == ".." } || clean.contains(':')) return null
        val f = File(root, clean)
        val base = root.canonicalPath + File.separator
        return f.takeIf { it.canonicalPath.startsWith(base) }
    }

    /** "https://cdn.modrinth.com/data/<project>/versions/<version>/<file>" → (project, version). */
    fun modrinthIds(url: String): Pair<String, String>? =
        Regex("^https://cdn\\.modrinth\\.com/data/([A-Za-z0-9]+)/versions/([A-Za-z0-9]+)/").find(url)?.let { it.groupValues[1] to it.groupValues[2] }

    internal fun ZipFile.text(name: String): String = getInputStream(getEntry(name) ?: throw ContentException("$name is missing from the pack.")).use { it.readBytes().decodeToString() }
}
