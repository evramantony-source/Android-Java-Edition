package dev.verdant.core.launch

import dev.verdant.core.model.LoaderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashSignaturesTest {
    private val fabric = CrashContext(LoaderType.FABRIC, "1.20.1", exitCode = 1, signal = false, allocatedRamMb = 2048, totalRamMb = 8192,
        renderer = "gl4es" to "GL4ES", otherRenderer = "mobileglues" to "MobileGlues")
    private fun ids(log: String, c: CrashContext = fabric) = CrashSignatures.analyze(log, c).map { it.id }

    @Test fun fabricMissingDependency() {
        val log = """
            net.fabricmc.loader.impl.FormattedException: Mod resolution encountered an incompatible mod set!
            A potential solution has been determined:
            	 - Install fabric-api, any version.
            Unmet dependency listing:
            	 - Mod 'Sodium Extra' (sodium-extra) 0.5.1 requires any version of sodium, which is missing!
            	 - Mod 'Mod Menu' (modmenu) 7.2.2 requires any version of fabric-api, which is missing!
        """.trimIndent()
        val causes = CrashSignatures.analyze(log, fabric)
        assertEquals(listOf("missing-sodium", "missing-fabric-api"), causes.map { it.id })
        assertEquals(LaunchFix.FindMod("sodium"), causes.first().fix)
    }

    @Test fun forgeMissingDependency() {
        val log = """
            Missing or unsupported mandatory dependencies:
            	Mod ID: 'architectury', Requested by: 'roughlyenoughitems', Expected range: '[9.1.12,)', Actual version: '[MISSING]'
        """.trimIndent()
        assertEquals(listOf("missing-architectury"), ids(log, fabric.copy(loader = LoaderType.FORGE)))
    }

    @Test fun wrongMinecraftVersion() {
        val log = " - Mod 'Iris' (iris) 1.7.0 requires version 1.20.4 of minecraft, but only the wrong version is present: 1.20.1!"
        val c = CrashSignatures.analyze(log, fabric).single()
        assertEquals(LaunchFix.DisableModIds(listOf("iris")), c.fix)
    }

    @Test fun mixinFailure() {
        val log = "org.spongepowered.asm.mixin.transformer.throwables.MixinTransformerError: An unexpected critical error was encountered\n" +
            "Caused by: org.spongepowered.asm.mixin.throwables.MixinApplyError: Mixin [sodium.mixins.json:core.MixinWindow from mod sodium] from phase [DEFAULT] in config [sodium.mixins.json] FAILED during APPLY"
        val c = CrashSignatures.analyze(log, fabric).single()
        assertEquals("mixin", c.id)
        assertEquals(LaunchFix.DisableModIds(listOf("sodium")), c.fix)
    }

    @Test fun outOfMemory() {
        val c = CrashSignatures.analyze("Exception in thread \"Render thread\" java.lang.OutOfMemoryError: Java heap space", fabric).single()
        assertEquals(LaunchFix.SetMemory(3072), c.fix)
        // Already at this device's limit: no fix to offer.
        assertEquals(null, CrashSignatures.analyze("java.lang.OutOfMemoryError", fabric.copy(totalRamMb = 4096, allocatedRamMb = 2560)).single().fix)
    }

    @Test fun javaVersion() {
        val log = "java.lang.UnsupportedClassVersionError: net/example/Mod has been compiled by a more recent version of the Java Runtime (class file version 65.0), this version of the Java Runtime only recognizes class file versions up to 61.0)"
        val c = CrashSignatures.analyze(log, fabric.copy(manualJava = true)).single()
        assertTrue(c.title.contains("Java 21"))
        assertEquals(LaunchFix.AutomaticJava, c.fix)
    }

    @Test fun rendererAndShaders() {
        assertEquals(LaunchFix.UseRenderer("mobileglues", "MobileGlues"), CrashSignatures.analyze("GLFW error 65543: GLX: Failed to create context", fabric).single().fix)
        val shader = "at net.irisshaders.iris.pipeline.IrisRenderingPipeline.<init>\nShaderCompileException: Failed to compile fragment shader"
        assertEquals(LaunchFix.DisableShaders, CrashSignatures.analyze(shader, fabric).first().fix)
    }

    @Test fun damagedFiles() {
        assertEquals(listOf("corrupt-files"), ids("java.util.zip.ZipException: invalid LOC header (bad signature)"))
        assertEquals(listOf("native"), ids("java.lang.UnsatisfiedLinkError: dlopen failed: library \"liblwjgl.so\" not found"))
    }

    @Test fun killedOrNativeCrashWithoutJavaError() {
        val killed = CrashSignatures.analyze("", fabric.copy(signal = true, exitCode = 9)).single()
        assertEquals(LaunchFix.SetMemory(1024), killed.fix)
        assertEquals(listOf("renderer"), ids("", fabric.copy(signal = true, exitCode = 11)))
        assertEquals(emptyList<String>(), ids("Stopping!", fabric.copy(exitCode = 1)))
    }
}
