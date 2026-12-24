package dev.verdant.core.launch

import dev.verdant.core.model.LoaderType

/** What the crash mapper knows besides the log. */
data class CrashContext(
    val loader: LoaderType,
    val mcVersion: String,
    val exitCode: Int,
    /** The game was killed by a signal (for example 9 when Android closed it). */
    val signal: Boolean,
    val allocatedRamMb: Int,
    val totalRamMb: Int? = null,
    /** Java was chosen by hand rather than automatically. */
    val manualJava: Boolean = false,
    /** Renderer used, and the best other renderer for this version: id and name. */
    val renderer: Pair<String, String>? = null,
    val otherRenderer: Pair<String, String>? = null,
    /** The instance's loader build as people know it, e.g. "0.24.0". */
    val loaderVersion: String? = null,
    /** A build of the loader to update to (version and display name); null when it already has the launcher's pick. */
    val loaderUpdate: Pair<String, String>? = null,
)

/** A likely cause of a crash, in plain words, with the fix to try first. */
data class CrashCause(val id: String, val title: String, val detail: String, val fix: LaunchFix? = null)

/**
 * The crash-signature mapper: matches known patterns in the game log or crash report and maps
 * each to a cause and a one-tap fix. The most specific causes come first. Pure, for tests.
 */
object CrashSignatures {
    fun analyze(log: String, c: CrashContext): List<CrashCause> {
        val out = mutableListOf<CrashCause>()
        fun has(vararg needles: String) = needles.any { log.contains(it, ignoreCase = true) }

        // The loader's class reader (ASM) is older than the Java the game's classes are built for: the
        // game stops before its first log line. Nearly always the loader, which brings its own ASM.
        val major = Regex("""Unsupported class file major version (\d+)""").find(log)?.groupValues?.get(1)?.toIntOrNull()
        val loaderNames = has("Requested target namespace intermediary not loaded")
        if (c.loader != LoaderType.VANILLA && (major != null || loaderNames)) {
            val name = "${c.loader.display} ${c.loaderVersion.orEmpty()}".trim()
            out += CrashCause(
                "loader-old", "$name is too old for Minecraft ${c.mcVersion}",
                (if (major != null) "This Minecraft version is built for Java ${major - 44}, and this ${c.loader.display} version can't read Java ${major - 44} classes, so the game stops before it starts. "
                else "This ${c.loader.display} version expects the old, obfuscated game files, which this Minecraft version no longer has. ") +
                    (c.loaderUpdate?.let { "Update the loader to ${it.second}; mods and worlds stay in place." }
                        ?: "Pick a newer ${c.loader.display} version in the instance settings, or use Fabric."),
                c.loaderUpdate?.let { LaunchFix.UpdateLoader(c.loader.display, it.first, it.second) },
            )
        }

        // Missing dependencies: Fabric/Quilt and Forge/NeoForge spell them differently.
        val missing = linkedSetOf<String>()
        Regex("""requires (?:any version|version [^\n,]*?) of '?([A-Za-z0-9_.-]+)'?,? which is missing""").findAll(log).forEach { missing += it.groupValues[1] }
        Regex("""Mod ID: '([A-Za-z0-9_.-]+)', Requested by: '[^']+', Expected range: '[^']*', Actual version: '\[MISSING\]'""").findAll(log).forEach { missing += it.groupValues[1] }
        Regex("""Missing (?:or unsupported )?mandatory dependenc(?:y|ies):?\s*\n\s*Mod ID: '?([A-Za-z0-9_.-]+)""").findAll(log).forEach { missing += it.groupValues[1] }
        missing.removeAll(setOf("minecraft", "java", "fabricloader", "forge", "neoforge", "quilt_loader"))
        missing.forEach { id ->
            out += CrashCause(
                "missing-$id", "A mod needs \"$id\"",
                "Another mod requires \"$id\", which isn't installed. Install it from Browse, then play again.",
                LaunchFix.FindMod(id),
            )
        }

        // A mod made for another Minecraft version.
        val wrongVersion = Regex("""Mod '[^']+' \(([A-Za-z0-9_.-]+)\) [^\n]*? requires (?:version|any version)[^\n,]* of minecraft""").findAll(log).map { it.groupValues[1] }.toSet()
        if (wrongVersion.isNotEmpty()) out += CrashCause(
            "mc-version", "A mod is for another Minecraft version",
            "${wrongVersion.joinToString(", ")} doesn't support Minecraft ${c.mcVersion}. Disable it, or install the version made for ${c.mcVersion}.",
            LaunchFix.DisableModIds(wrongVersion.toList()),
        )

        if (has("Duplicate mod", "DuplicateModsFoundException", "Found duplicate mods", "Duplicate mods found")) out += CrashCause(
            "duplicate", "The same mod is installed twice",
            "Press Play: the launch check finds the copies and offers to disable the older one.",
        )

        // Mixin failures name the mod that broke.
        val mixinMods = linkedSetOf<String>()
        Regex("""Mixin apply (?:for mod|failed for mod) ([A-Za-z0-9_.-]+)""").findAll(log).forEach { mixinMods += it.groupValues[1] }
        Regex("""Mixin apply failed ([A-Za-z0-9_.-]+?)\.mixins\.json""").findAll(log).forEach { mixinMods += it.groupValues[1].substringBefore('.') }
        Regex("""from mod ([A-Za-z0-9_.-]+)\] from phase""").findAll(log).forEach { mixinMods += it.groupValues[1] }
        if (mixinMods.isNotEmpty()) out += CrashCause(
            "mixin", "${mixinMods.joinToString(", ")} failed to load",
            "The mod changes game code that another mod or this game version doesn't have. Disable it, or update it.",
            LaunchFix.DisableModIds(mixinMods.toList()),
        )

        val classVersion = Regex("""class file version (\d+)\.\d+\)""").find(log)?.groupValues?.get(1)?.toIntOrNull()
        if (has("UnsupportedClassVersionError") && classVersion != null) {
            val java = classVersion - 44
            out += CrashCause(
                "java-version", "Something needs Java $java",
                "A mod or the loader was built for Java $java, newer than the Java this launch used.",
                if (c.manualJava) LaunchFix.AutomaticJava else null,
            )
        }

        if (has("java.lang.OutOfMemoryError", "Java heap space", "GC overhead limit exceeded")) {
            val max = c.totalRamMb?.let(PreLaunchChecker::safeMaxMemory)
            val more = (c.allocatedRamMb + 1024).let { if (max != null) it.coerceAtMost(max) else it }
            out += CrashCause(
                "out-of-memory", "The game ran out of memory",
                if (more > c.allocatedRamMb) "It had ${c.allocatedRamMb} MB. Give it $more MB, or remove some mods."
                else "It already has as much as this device can give. Remove some mods or lower render distance.",
                LaunchFix.SetMemory(more).takeIf { more > c.allocatedRamMb },
            )
        }

        if (has("net.irisshaders", "net.coderbot.iris", "shaderpack", "Shaders.loadShaderPack") && has("GL_INVALID", "Failed to compile", "shader compilation", "ShaderCompileException", "glLinkProgram"))
            out += CrashCause(
                "shaders", "The shader pack doesn't work with this renderer",
                "Turn shaders off to get into the game, then try a lighter shader pack.",
                LaunchFix.DisableShaders,
            )

        if (has("GLFW error 65543", "GLFW error 65542", "Pixel format not accelerated", "No OpenGL context", "OpenGL 3.2", "Failed to create window", "GLFW error 65545", "Could not create context", "libGL error", "eglCreateContext"))
            out += rendererCause(c, "The renderer couldn't start the game's window")

        if (has("ZipException", "invalid LOC header", "zip END header not found", "Could not find or load main class", "NoClassDefFoundError: org/lwjgl", "Corrupted jar", "error in opening zip file"))
            out += CrashCause(
                "corrupt-files", "Some game files are damaged",
                "A game or library file is incomplete. Repair checks every file and downloads the bad ones again.",
                LaunchFix.Repair,
            )

        if (has("UnsatisfiedLinkError") && out.none { it.id == "corrupt-files" }) out += CrashCause(
            "native", "A native library didn't load",
            "Repair downloads the game's libraries again. If this keeps happening, a mod may not support Android.",
            LaunchFix.Repair,
        )

        // Killed from outside with nothing in the log: usually Android reclaiming memory.
        if (out.isEmpty() && c.signal && c.exitCode == 9) {
            val lower = (c.allocatedRamMb - 1024).coerceAtLeast(1024)
            out += CrashCause(
                "killed", "Android closed the game",
                "This usually happens when the phone runs out of memory. Close other apps; if it keeps happening, give the game less memory so Android has room.",
                LaunchFix.SetMemory(lower).takeIf { lower < c.allocatedRamMb },
            )
        }
        // A native crash with no Java error is most often the renderer.
        if (out.isEmpty() && (c.signal && c.exitCode in setOf(6, 11) || has("SIGSEGV", "Fatal signal 11", "A fatal error has been detected by the Java Runtime"))) {
            out += rendererCause(c, "The game crashed inside the graphics driver")
        }
        return out
    }

    private fun rendererCause(c: CrashContext, title: String): CrashCause {
        val other = c.otherRenderer?.takeIf { it.first != c.renderer?.first }
        return CrashCause(
            "renderer", title,
            if (other != null) "${c.renderer?.second ?: "This renderer"} may not support this game version or this GPU. Try ${other.second}."
            else "Try another renderer in the instance settings.",
            other?.let { LaunchFix.UseRenderer(it.first, it.second) },
        )
    }
}
