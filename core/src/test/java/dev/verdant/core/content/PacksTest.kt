package dev.verdant.core.content

import dev.verdant.core.content.modpack.PackFormat
import dev.verdant.core.content.modpack.Packs
import dev.verdant.core.model.LoaderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class PacksTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun mrpack() {
        val (info, files) = Packs.mrpackInfo("""{"formatVersion":1,"game":"minecraft","versionId":"1.0","name":"Pack","dependencies":{"minecraft":"1.20.1","fabric-loader":"0.15.11"},
            "files":[{"path":"mods/a.jar","hashes":{"sha1":"aa","sha512":"bb"},"downloads":["https://cdn.modrinth.com/data/AAAA/versions/BBBB/a.jar"],"fileSize":3},
                     {"path":"mods/server.jar","hashes":{"sha1":"cc"},"env":{"client":"unsupported","server":"required"},"downloads":[],"fileSize":1}]}""")
        assertEquals(LoaderType.FABRIC, info.loader); assertEquals("0.15.11", info.loaderVersion); assertEquals("1.20.1", info.mcVersion)
        assertEquals(1, info.downloads)
        assertTrue(files[1].clientUnsupported)
        assertEquals("AAAA" to "BBBB", Packs.modrinthIds(files[0].urls[0]))
    }

    @Test fun curseForge() {
        val (info, files, overrides) = Packs.curseForgeInfo("""{"manifestType":"minecraftModpack","name":"CF","version":"2","author":"me","overrides":"overrides",
            "minecraft":{"version":"1.20.1","modLoaders":[{"id":"forge-47.2.0","primary":true}]},"files":[{"projectID":1,"fileID":2,"required":true},{"projectID":3,"fileID":4,"required":false}]}""")
        assertEquals(LoaderType.FORGE, info.loader); assertEquals("47.2.0", info.loaderVersion); assertEquals(1, info.downloads)
        assertEquals(2, files.size); assertEquals("overrides", overrides)
        assertEquals(LoaderType.NEOFORGE to "20.4.237", Packs.cfLoader("neoforge-20.4.237"))
    }

    @Test fun multiMc() {
        val info = Packs.multiMcInfo("""{"components":[{"uid":"net.minecraft","version":"1.12.2"},{"uid":"net.minecraftforge","version":"14.23.5.2860"}]}""", "InstanceType=OneSix\nname=My Pack\n")
        assertEquals("My Pack", info.name); assertEquals(LoaderType.FORGE, info.loader); assertEquals("1.12.2", info.mcVersion)
        assertEquals("Pack/", Packs.multiMcRoot(listOf("Pack/instance.cfg", "Pack/mmc-pack.json", "Pack/.minecraft/options.txt")))
        assertNull(Packs.multiMcRoot(listOf("a/b/mmc-pack.json")))
    }

    @Test fun safePaths() {
        val root = tmp.newFolder("inst")
        assertTrue(Packs.safeChild(root, "mods/a.jar")!!.path.endsWith("mods/a.jar"))
        assertNull(Packs.safeChild(root, "../evil.jar"))
        assertNull(Packs.safeChild(root, "mods/../../evil.jar"))
        assertNull(Packs.safeChild(root, "C:/evil.jar"))
        assertTrue(Packs.safeChild(root, "/config/x.json")!!.path.endsWith("config/x.json"))
    }

    private val mcbbs = """{"manifestType":"minecraftModpack","manifestVersion":2,"name":"BBS","version":"1.2","author":"someone","description":"d",
        "addons":[{"id":"game","version":"1.16.5"},{"id":"forge","version":"36.2.39"},{"id":"optifine","version":"HD_U_G8"}],
        "files":[],"launchInfo":{"minMemory":3072,"javaArgument":["-XX:+UseG1GC","-Dfoo=bar"],"launchArgument":["--fullscreen"]}}"""

    @Test fun mcbbs() {
        val (info, launch) = Packs.mcbbsInfo(mcbbs)
        assertEquals(PackFormat.MCBBS, info.format); assertEquals("BBS", info.name); assertEquals("1.16.5", info.mcVersion)
        assertEquals(LoaderType.FORGE, info.loader); assertEquals("36.2.39", info.loaderVersion)
        assertEquals("-XX:+UseG1GC -Dfoo=bar", launch.jvmArgs); assertEquals("--fullscreen", launch.gameArgs); assertEquals(3072, launch.minMemoryMb)
        assertEquals("HD_U_G8", Packs.mcbbsOptiFine(mcbbs))
        val of = Packs.mcbbsInfo("""{"name":"O","addons":[{"id":"game","version":"1.20.1"},{"id":"optifine","version":"1.20.1_HD_U_I6"}]}""").first
        assertEquals(LoaderType.OPTIFINE, of.loader); assertEquals("HD_U_I6", of.loaderVersion)
    }

    private fun zip(vararg entries: Pair<String, String>): ZipFile {
        val f = File(tmp.root, "p${System.nanoTime()}.zip")
        ZipOutputStream(f.outputStream()).use { z -> entries.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
        return ZipFile(f)
    }

    @Test fun detectsFormats() {
        val cf = """{"manifestType":"minecraftModpack","minecraft":{"version":"1.20.1","modLoaders":[]},"files":[]}"""
        zip("mcbbs.packmeta" to mcbbs, "manifest.json" to cf).use { assertEquals(PackFormat.MCBBS, Packs.detect(it)) }
        zip("manifest.json" to cf).use { assertEquals(PackFormat.CURSEFORGE, Packs.detect(it)) }
        zip("manifest.json" to mcbbs).use { assertEquals(PackFormat.MCBBS, Packs.detect(it)) }
        zip("modrinth.index.json" to "{}").use { assertEquals(PackFormat.MRPACK, Packs.detect(it)) }
        zip("P/mmc-pack.json" to "{}", "manifest.json" to "{}").use { assertEquals(PackFormat.MULTIMC, Packs.detect(it)) }
        zip("readme.txt" to "hi").use { z -> assertTrue(runCatching { Packs.detect(z) }.exceptionOrNull() is ContentException) }
    }
}
