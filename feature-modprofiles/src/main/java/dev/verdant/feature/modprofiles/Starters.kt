package dev.verdant.feature.modprofiles

import dev.verdant.core.repo.ContentKind
import dev.verdant.core.repo.InstanceFiles
import dev.verdant.core.repo.ModMeta
import dev.verdant.core.repo.ModMetadata
import java.io.File

/**
 * The three starter profiles made from what an instance has installed:
 * - **Performance**: every mod on (the Sodium family included) except visual and simulation
 *   heavyweights and shader mods, shaders off;
 * - **Shaders**: everything on with a shader pack selected (only when a shader mod and a pack are installed);
 * - **All mods**: every mod, resource pack and shader pack file on.
 * A mod that needs a mod turned off is turned off too, so a profile never leaves a mod without its dependency.
 */
object Starters {
    const val PERFORMANCE = "performance"
    const val SHADERS = "shaders"
    const val ALL = "all"

    /** Mods that make the game faster or lighter; kept on in Performance (listed for the docs and tests). */
    val PERFORMANCE_IDS = setOf(
        "sodium", "embeddium", "rubidium", "magnesium", "indium", "sodium-extra", "reeses-sodium-options",
        "lithium", "canary", "radium", "phosphor", "starlight", "ferritecore", "modernfix", "entityculling",
        "immediatelyfast", "moreculling", "krypton", "c2me", "lazydfu", "dynamic_fps", "dynamicfps", "smoothboot",
        "memoryleakfix", "badoptimizations", "noisium", "fastload", "enhancedblockentities", "cullleaves", "clumps",
        "ksyxis", "fpsreducer", "saturn", "vmp", "threadtweak",
    )

    /** Shader mods: off in Performance, the point of Shaders. */
    val SHADER_IDS = setOf("iris", "oculus", "optifine", "optifabric")

    /** Mods that cost a lot of frame time or memory on a phone; off in Performance. */
    val HEAVY_IDS = SHADER_IDS + setOf(
        "distanthorizons", "physicsmod", "sound_physics_remastered", "soundphysics", "presencefootsteps", "particlerain",
        "visuality", "fallingleaves", "wakes", "skinlayers3d", "notenoughanimations", "firstperson", "firstpersonmod",
        "effective", "lambdynlights", "dynamiclights", "ambientsounds", "illuminations", "enhancedvisuals", "cosmetica",
        "mobends", "betteranimationscollection", "voxy", "nvidium", "bobby",
    )

    /** Platform ids that are never mod files. */
    private val PLATFORM = setOf("minecraft", "java", "fabricloader", "fabric-loader", "quilt_loader", "forge", "neoforge", "fml", "javafml", "mixinextras")

    /** A mod file and what it says about itself (null: not a recognised mod jar). */
    data class ModFile(val name: String, val meta: ModMeta?) {
        val id: String = meta?.id?.lowercase() ?: fileId(name)
        val ids get() = setOf(id) + meta?.provides.orEmpty().map { it.lowercase() }
    }

    /** OptiFine and jars without metadata: an id guessed from the file name ("OptiFine_1.20.1_HD_U_I6.jar" → "optifine"). */
    fun fileId(name: String) = name.lowercase().substringBefore('_').substringBefore('-').substringBefore('+').substringBefore(".jar")

    /** Reads the instance's mods and builds the starters. */
    fun generate(gameDir: File): List<ModProfile> {
        val mods = InstanceFiles.content(gameDir, ContentKind.MODS).map { ModFile(it.displayName, if (it.file.isFile) ModMetadata.read(it.file) else null) }
        val shaderPacks = InstanceFiles.content(gameDir, ContentKind.SHADER_PACKS).map { it.displayName }
        return build(ModProfiles(gameDir).capture(name = ""), mods, shaderPacks)
    }

    /** Pure, for tests: [current] is the folder as it is now. */
    fun build(current: ModProfile, mods: List<ModFile>, shaderPacks: List<String>): List<ModProfile> {
        if (mods.isEmpty()) return emptyList()
        val all = current.copy(
            id = ModProfiles.newId(), name = "All mods", starter = ALL,
            mods = mods.associate { it.name to true },
            resourcePacks = current.resourcePacks.mapValues { true },
            shaderPacks = current.shaderPacks.mapValues { true },
        )
        val off = withDependents(mods, mods.filter { it.id in HEAVY_IDS }.map { it.name }.toSet())
        val performance = current.copy(
            id = ModProfiles.newId(), name = "Performance", starter = PERFORMANCE,
            mods = mods.associate { it.name to (it.name !in off) },
            shaders = current.shaders?.copy(enabled = false),
        )
        val out = mutableListOf(performance)
        val hasShaderMod = mods.any { it.id in SHADER_IDS }
        if (hasShaderMod && shaderPacks.isNotEmpty()) {
            val pack = current.shaders?.pack?.takeIf { it in shaderPacks } ?: shaderPacks.first()
            out += all.copy(
                id = ModProfiles.newId(), name = "Shaders", starter = SHADERS,
                shaderPacks = current.shaderPacks.mapValues { (k, v) -> v || k == pack },
                shaders = ShaderState(true, pack),
            )
        }
        out += all
        return out
    }

    /** [names] plus every mod that needs one of them, directly or through another mod. */
    fun withDependents(mods: List<ModFile>, names: Set<String>): Set<String> {
        val off = names.toMutableSet()
        var changed = true
        while (changed) {
            changed = false
            val gone = mods.filter { it.name in off }.flatMap { it.ids }.toSet()
            val still = mods.filter { it.name !in off }.flatMap { it.ids }.toSet()
            for (m in mods) {
                if (m.name in off) continue
                val needs = m.meta?.depends?.keys.orEmpty().map { it.lowercase() }.filter { it !in PLATFORM }
                if (needs.any { it in gone && it !in still }) { off += m.name; changed = true }
            }
        }
        return off
    }
}
