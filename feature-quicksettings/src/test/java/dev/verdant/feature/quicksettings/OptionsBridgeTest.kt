package dev.verdant.feature.quicksettings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Properties

/**
 * Runs the real agent jar (-javaagent, as the launcher adds it) in a child JVM against test
 * doubles of the game, and talks to it through the same files the in-game panel uses.
 */
class OptionsBridgeTest {
    private val jar = System.getProperty("bridgeJar")?.let(::File)

    private fun game(mainClass: String, vararg args: String, names: String? = null, block: (File, File) -> Unit) {
        assumeTrue("bridge jar not built", jar?.isFile == true)
        val dir = Files.createTempDirectory("bridge").toFile()
        val bridge = File(dir, "bridge").apply { mkdirs() }
        names?.let { File(bridge, "names.properties").writeText(it) }
        val stop = File(dir, "stop")
        val java = File(System.getProperty("java.home"), "bin/java").absolutePath
        val p = ProcessBuilder(java, "-javaagent:${jar!!.absolutePath}=${bridge.absolutePath}", "-Dfake.out=${dir.absolutePath}",
            "-cp", System.getProperty("java.class.path"), mainClass, stop.absolutePath, *args)
            .redirectErrorStream(true).redirectOutput(File(dir, "out.txt")).start()
        try {
            block(bridge, dir)
        } finally {
            stop.createNewFile()
            p.waitFor()
            dir.deleteRecursively()
        }
    }

    private var seq = 0
    private fun send(bridge: File, vararg lines: String): Properties {
        val n = ++seq
        val tmp = File(bridge, "cmd.tmp")
        tmp.writeText(lines.joinToString("\n"))
        tmp.renameTo(File(bridge, "cmd-$n.properties"))
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end) {
            val p = Properties().apply { File(bridge, "state.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) } }
            if (p.getProperty("seq") == n.toString()) return p
            Thread.sleep(100)
        }
        error("no answer to command $n; state: ${File(bridge, "state.properties").takeIf { it.isFile }?.readText()}")
    }

    @Test fun startsWaitingAndDoesNothingUntilAsked() = game("net.minecraft.client.Minecraft") { bridge, _ ->
        val end = System.currentTimeMillis() + 10_000
        while (!File(bridge, "state.properties").isFile && System.currentTimeMillis() < end) Thread.sleep(50)
        val p = Properties().apply { File(bridge, "state.properties").inputStream().use { load(it) } }
        assertEquals("waiting", p.getProperty("status"))
    }

    @Test fun namedGameReadsAndSetsLiveOnTheGameThread() = game("net.minecraft.client.Minecraft") { bridge, dir ->
        val first = send(bridge, "get=1")
        assertEquals(first.toString(), "ready", first.getProperty("status"))
        assertEquals("named", first.getProperty("namespace"))
        assertEquals("12", first.getProperty("value.renderDistance"))
        assertEquals("0.5", first.getProperty("value.sensitivity"))
        assertEquals("unavailable", first.getProperty("value.shaders"))

        val set = send(bridge, "set.renderDistance=6", "set.guiScale=3", "set.sensitivity=0.75")
        assertEquals(set.toString(), "ok", set.getProperty("result.renderDistance"))
        assertEquals("6", set.getProperty("value.renderDistance"))
        assertEquals("3", set.getProperty("value.guiScale"))
        assertEquals("0.75", set.getProperty("value.sensitivity"))
        // Saved with the game's own save(), on the game's thread.
        val saved = File(dir, "saved.txt").readText()
        assertTrue(saved, saved.contains("renderDistance:6") && saved.contains("thread:Render thread"))
    }

    @Test fun aValueTheGameRefusesIsReported() = game("net.minecraft.client.Minecraft") { bridge, _ ->
        val p = send(bridge, "set.renderDistance=99")
        assertTrue(p.toString(), p.getProperty("result.renderDistance").contains("the game kept 12"))
        assertEquals("12", p.getProperty("value.renderDistance"))
    }

    @Test fun waitsUntilTheGameHasCreatedMinecraft() = game("net.minecraft.client.Minecraft", "3000") { bridge, _ ->
        assertEquals("waiting", send(bridge, "get=1").getProperty("status"))
        Thread.sleep(3500)
        assertEquals("ready", send(bridge, "get=1").getProperty("status"))
    }

    @Test fun obfuscatedOldGameUsesNamesAndPlainFields() = game(
        "zz.a",
        names = BridgeNames.properties(mapOf("official" to mapOf(
            "net/minecraft/client/Minecraft.getInstance()Lnet/minecraft/client/Minecraft;" to BridgeNames.Ref("zz/a", "C", "()Lzz/a;"),
            "net/minecraft/client/Minecraft.options:Lnet/minecraft/client/Options;" to BridgeNames.Ref("zz/a", "k", "Lzz/b;"),
            "net/minecraft/client/Minecraft.resizeDisplay()V" to BridgeNames.Ref("zz/a", "a", "()V"),
            "net/minecraft/client/Options.save()V" to BridgeNames.Ref("zz/b", "b", "()V"),
            "net/minecraft/client/Options.renderDistance:I" to BridgeNames.Ref("zz/b", "b", "I"),
            "net/minecraft/client/Options.guiScale:I" to BridgeNames.Ref("zz/b", "aS", "I"),
            "net/minecraft/client/Options.sensitivity:D" to BridgeNames.Ref("zz/b", "a", "D"),
        ))),
    ) { bridge, _ ->
        val first = send(bridge, "get=1")
        assertEquals(first.toString(), "ready", first.getProperty("status"))
        assertEquals("official", first.getProperty("namespace"))
        assertEquals("8", first.getProperty("value.renderDistance"))
        assertEquals("2", first.getProperty("value.guiScale"))
        val set = send(bridge, "set.renderDistance=10", "set.guiScale=1")
        assertEquals(set.toString(), "ok", set.getProperty("result.guiScale"))
        assertEquals("10", set.getProperty("value.renderDistance"))
        assertEquals("1", set.getProperty("value.guiScale"))
        assertEquals(null, set.getProperty("value.framerateLimit")) // not in this version's names
    }

    @Test fun unknownGameIsUnsupportedNotACrash() = game("dev.verdant.feature.quicksettings.NotAGame") { bridge, _ ->
        val p = send(bridge, "set.renderDistance=6")
        assertEquals("unsupported", p.getProperty("status"))
        assertTrue(p.getProperty("error"), p.getProperty("error").isNotBlank())
    }
}

/** A JVM with no game classes at all. */
object NotAGame {
    @JvmStatic fun main(args: Array<String>) {
        val stop = File(args[0])
        val end = System.currentTimeMillis() + 60_000
        while (!stop.exists() && System.currentTimeMillis() < end) Thread.sleep(50)
    }
}
