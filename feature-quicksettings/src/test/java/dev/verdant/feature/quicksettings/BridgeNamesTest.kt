package dev.verdant.feature.quicksettings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class BridgeNamesTest {
    // A cut-down excerpt in the format of Mojang's client mappings (1.20.1 names), including the
    // comment lines newer files have.
    private val mojang = """
        # (c) 2020 Microsoft Corporation.
        com.mojang.blaze3d.platform.WindowEventHandler -> ehk:
            void resizeDisplay() -> a
        com.mojang.blaze3d.platform.Window -> ehn:
        # {"fileName":"Window.java","id":"sourceFile"}
            int framerateLimit -> x
            280:281:void setFramerateLimit(int) -> a
        net.minecraft.client.Minecraft -> enn:
            net.minecraft.client.renderer.LevelRenderer levelRenderer -> f
            net.minecraft.client.Options options -> m
            1347:1358:void resizeDisplay() -> a
            2465:2465:net.minecraft.client.Minecraft getInstance() -> N
            2875:2875:com.mojang.blaze3d.platform.Window getWindow() -> aM
        net.minecraft.client.OptionInstance -> enq:
            126:126:java.lang.Object get() -> c
            139:152:void set(java.lang.Object) -> a
        net.minecraft.client.Options -> enr:
            net.minecraft.client.OptionInstance renderDistance -> at
            139:139:net.minecraft.client.OptionInstance renderDistance() -> d
            1501:1564:void save() -> aq
        net.minecraft.client.renderer.LevelRenderer -> fjv:
            779:827:void allChanged() -> f
    """.trimIndent()

    private fun official() = BridgeNames.official(mojang.reader().buffered())

    @Test fun officialNamesComeFromMojangMappings() {
        val o = official()
        assertEquals(BridgeNames.Ref("enn", "N", "()Lenn;"), o["net/minecraft/client/Minecraft.getInstance()Lnet/minecraft/client/Minecraft;"])
        assertEquals(BridgeNames.Ref("enn", "m", "Lenr;"), o["net/minecraft/client/Minecraft.options:Lnet/minecraft/client/Options;"])
        assertEquals(BridgeNames.Ref("enr", "d", "()Lenq;"), o["net/minecraft/client/Options.renderDistance()Lnet/minecraft/client/OptionInstance;"])
        assertEquals(BridgeNames.Ref("enq", "a", "(Ljava/lang/Object;)V"), o["net/minecraft/client/OptionInstance.set(Ljava/lang/Object;)V"])
        assertEquals(BridgeNames.Ref("ehn", "a", "(I)V"), o["net/minecraft/client/Window.setFramerateLimit(I)V".replace("net/minecraft/client/Window", "com/mojang/blaze3d/platform/Window")])
        // The field renderDistance is an OptionInstance here, so the old int field key isn't matched.
        assertFalse(o.containsKey("net/minecraft/client/Options.renderDistance:I"))
        assertFalse(o.containsKey("net/minecraft/client/Minecraft.resizeGui()V"))
    }

    @Test fun intermediaryV2() {
        val tiny = "tiny\t2\t0\tofficial\tintermediary\n" +
            "c\tenn\tnet/minecraft/class_310\n" +
            "\tm\t()Lenn;\tN\tmethod_1551\n" +
            "\tf\tLenr;\tm\tfield_1690\n" +
            "c\tenr\tnet/minecraft/class_315\n" +
            "\tm\t()Lenq;\td\tmethod_42503\n" +
            "c\tenq\tnet/minecraft/class_7172\n" +
            "c\tehk\tnet/minecraft/class_3678\n" +
            "\tm\t()V\ta\tmethod_15993\n"
        val i = BridgeNames.intermediary(official(), tiny.reader().buffered())
        // resizeDisplay is named after the interface that declares it (WindowEventHandler).
        assertEquals(BridgeNames.Ref("net/minecraft/class_310", "method_15993", "()V"), i["net/minecraft/client/Minecraft.resizeDisplay()V"])
        assertEquals(BridgeNames.Ref("net/minecraft/class_310", "method_1551", "()Lnet/minecraft/class_310;"), i["net/minecraft/client/Minecraft.getInstance()Lnet/minecraft/client/Minecraft;"])
        assertEquals(BridgeNames.Ref("net/minecraft/class_310", "field_1690", "Lnet/minecraft/class_315;"), i["net/minecraft/client/Minecraft.options:Lnet/minecraft/client/Options;"])
        assertEquals(BridgeNames.Ref("net/minecraft/class_315", "method_42503", "()Lnet/minecraft/class_7172;"), i["net/minecraft/client/Options.renderDistance()Lnet/minecraft/client/OptionInstance;"])
        // Window (ehn) isn't in this excerpt: left out rather than guessed.
        assertFalse(i.containsKey("com/mojang/blaze3d/platform/Window.setFramerateLimit(I)V"))
    }

    @Test fun intermediaryV1() {
        val tiny = "v1\tofficial\tintermediary\tnamed\n" +
            "CLASS\tenn\tnet/minecraft/class_310\tnet/minecraft/client/MinecraftClient\n" +
            "METHOD\tenn\t()Lenn;\tN\tmethod_1551\tgetInstance\n"
        val i = BridgeNames.intermediary(official(), tiny.reader().buffered())
        assertEquals(BridgeNames.Ref("net/minecraft/class_310", "method_1551", "()Lnet/minecraft/class_310;"), i["net/minecraft/client/Minecraft.getInstance()Lnet/minecraft/client/Minecraft;"])
    }

    @Test fun srgTsrg2() {
        val tsrg = "tsrg2 obf srg id\n" +
            "enn net/minecraft/client/Minecraft 0\n" +
            "\tN ()Lenn; m_91087_ 1\n" +
            "\tm f_91066_ 2\n" +
            "\t\t0 o p_1_ 3\n" +
            "enr net/minecraft/client/Options 4\n" +
            "\td ()Lenq; m_193772_ 5\n" +
            "enq net/minecraft/client/OptionInstance 6\n"
        val s = BridgeNames.srg(official(), tsrg.reader().buffered())
        assertEquals(BridgeNames.Ref("net/minecraft/client/Minecraft", "m_91087_", "()Lnet/minecraft/client/Minecraft;"), s["net/minecraft/client/Minecraft.getInstance()Lnet/minecraft/client/Minecraft;"])
        assertEquals(BridgeNames.Ref("net/minecraft/client/Minecraft", "f_91066_", "Lnet/minecraft/client/Options;"), s["net/minecraft/client/Minecraft.options:Lnet/minecraft/client/Options;"])
        assertEquals(BridgeNames.Ref("net/minecraft/client/Options", "m_193772_", "()Lnet/minecraft/client/OptionInstance;"), s["net/minecraft/client/Options.renderDistance()Lnet/minecraft/client/OptionInstance;"])
    }

    @Test fun srgTsrg2PlaceholderClassesBecomeMojangNames() {
        // Real MCPConfig 1.17+ files name classes net/minecraft/src/C_n_; Forge runs with Mojang
        // class names and SRG member names (crash reports: net.minecraft.client.Minecraft.m_91374_).
        val tsrg = "tsrg2 obf srg id\n" +
            "enn net/minecraft/src/C_3391_ 3391\n" +
            "\tN ()Lenn; m_91087_ 1\n" +
            "\tm f_91066_ 2\n" +
            "enr net/minecraft/src/C_3401_ 3401\n" +
            "\td ()Lenq; m_193772_ 5\n" +
            "enq net/minecraft/src/C_213334_ 213334\n"
        val s = BridgeNames.srg(official(), tsrg.reader().buffered())
        assertEquals(BridgeNames.Ref("net/minecraft/client/Minecraft", "m_91087_", "()Lnet/minecraft/client/Minecraft;"), s["net/minecraft/client/Minecraft.getInstance()Lnet/minecraft/client/Minecraft;"])
        assertEquals(BridgeNames.Ref("net/minecraft/client/Minecraft", "f_91066_", "Lnet/minecraft/client/Options;"), s["net/minecraft/client/Minecraft.options:Lnet/minecraft/client/Options;"])
        assertEquals(BridgeNames.Ref("net/minecraft/client/Options", "m_193772_", "()Lnet/minecraft/client/OptionInstance;"), s["net/minecraft/client/Options.renderDistance()Lnet/minecraft/client/OptionInstance;"])
    }

    @Test fun srgTsrg1() {
        val tsrg = "enn net/minecraft/client/Minecraft\n\tN ()Lenn; func_71410_x\n\tm field_71474_y\n"
        val s = BridgeNames.srg(official(), tsrg.reader().buffered())
        assertEquals("func_71410_x", s["net/minecraft/client/Minecraft.getInstance()Lnet/minecraft/client/Minecraft;"]?.name)
        assertEquals("field_71474_y", s["net/minecraft/client/Minecraft.options:Lnet/minecraft/client/Options;"]?.name)
    }

    @Test fun keysMatchTheAgent() {
        // The agent keeps its own copy (it can't use Kotlin); both lists must stay the same.
        val src = File("agent/src/dev/verdant/bridge/OptionsBridge.java").takeIf { it.isFile } ?: File("feature-quicksettings/agent/src/dev/verdant/bridge/OptionsBridge.java")
        assumeTrue(src.isFile)
        val members = Regex("""static final String\[] MEMBERS = \{(.*?)\};""", RegexOption.DOT_MATCHES_ALL).find(src.readText())!!.groupValues[1]
        val consts = mapOf("MC" to "net/minecraft/client/Minecraft", "OPTIONS" to "net/minecraft/client/Options",
            "OPTION_INSTANCE" to "net/minecraft/client/OptionInstance", "WINDOW" to "com/mojang/blaze3d/platform/Window",
            "LEVEL_RENDERER" to "net/minecraft/client/renderer/LevelRenderer")
        val agentKeys = members.lines().map { it.trim().trimEnd(',') }.filter { it.isNotEmpty() }.map { expr ->
            expr.split('+').joinToString("") { part -> part.trim().let { p -> consts[p] ?: p.removeSurrounding("\"") } }
        }
        assertEquals(BridgeNames.MEMBERS, agentKeys)
    }

    @Test fun propertiesEscapeTheColons() {
        val text = BridgeNames.properties(mapOf("official" to mapOf("a.b:I" to BridgeNames.Ref("x", "y", "I"))))
        val p = java.util.Properties().apply { load(text.reader()) }
        assertEquals("x|y|I", p.getProperty("ns.official.a.b:I"))
    }

    /**
     * Real files (not in the repository; Mojang's mappings may not be redistributed): run with
     * VERDANT_MAPPINGS_DIR holding <version>.txt and int-<version>.jar to check every member resolves.
     */
    @Test fun realMappingFiles() {
        val dir = System.getProperty("mappingsDir")?.let(::File)
        assumeTrue(dir?.isDirectory == true)
        for (f in dir!!.listFiles { f -> f.name.endsWith(".txt") }!!.sortedBy { it.name }) {
            val v = f.name.removeSuffix(".txt")
            val o = f.bufferedReader().use { BridgeNames.official(it) }
            println("$v official: ${o.size} members: ${o.keys.joinToString { it.substringAfterLast('/') }}")
            val core = listOf("net/minecraft/client/Minecraft.getInstance()Lnet/minecraft/client/Minecraft;", "net/minecraft/client/Minecraft.options:Lnet/minecraft/client/Options;", "net/minecraft/client/Options.save()V")
            core.forEach { k -> assertEquals("$v $k", true, o.containsKey(k)) }
            File(dir, "int-$v.jar").takeIf { it.isFile }?.let { jar ->
                ZipFile(jar).use { z ->
                    val i = z.getInputStream(z.getEntry("mappings/mappings.tiny")).bufferedReader().use { BridgeNames.intermediary(o, it) }
                    println("$v intermediary: ${i.size} members, getInstance=${i[core[0]]}")
                    assertEquals(o.size, i.size)
                    println("  " + i.values.joinToString())
                    // Every member must have an intermediary name (an official one would fail at run time under Fabric).
                    assertFalse(i.values.joinToString(), i.values.any { !it.owner.startsWith("net/minecraft/class_") || !(it.name.startsWith("method_") || it.name.startsWith("field_")) })
                }
            }
        }
    }
}
