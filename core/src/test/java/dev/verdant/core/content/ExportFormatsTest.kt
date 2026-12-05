package dev.verdant.core.content

import dev.verdant.core.content.modpack.ModpackExporter
import dev.verdant.core.content.modpack.PackFormat
import dev.verdant.core.content.modpack.Packs
import dev.verdant.core.model.Instance
import dev.verdant.core.model.LoaderType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

class ExportFormatsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val forge = Instance(id = "f", name = "My Pack", mcVersion = "1.20.1", versionId = "1.20.1-forge-47.2.0", loader = LoaderType.FORGE, loaderVersion = "1.20.1-47.2.0")
    private val fabric = Instance(id = "b", name = "Fab", mcVersion = "1.21.1", versionId = "fabric", loader = LoaderType.FABRIC, loaderVersion = "0.16.5")

    private fun sha1(f: File) = MessageDigest.getInstance("SHA-1").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    private fun gameDir(): File {
        val dir = tmp.newFolder()
        File(dir, "mods").mkdirs()
        val jei = File(dir, "mods/jei.jar").apply { writeText("jei") }
        File(dir, "mods/own.jar").writeText("own")
        File(dir, "config").mkdirs(); File(dir, "config/a.toml").writeText("a=1")
        ContentIndex.put(dir, IndexEntry(Platform.CURSEFORGE, "238222", "4712866", folder = "mods", fileName = "jei.jar", sha1 = sha1(jei)))
        return dir
    }

    @Test fun curseForgePackRoundTrips() = runTest {
        val dir = gameDir()
        val out = tmp.newFile("cf.zip")
        out.outputStream().use { ModpackExporter.exportCurseForge(forge, dir, it, "2.0", "", ModpackExporter.Options()) }
        ZipFile(out).use { zip ->
            assertEquals(PackFormat.CURSEFORGE, Packs.detect(zip))
            val (info, files, overrides) = Packs.curseForgeInfo(zip.getInputStream(zip.getEntry(Packs.CF_MANIFEST)).readBytes().decodeToString())
            assertEquals("1.20.1", info.mcVersion)
            assertEquals(LoaderType.FORGE, info.loader)
            assertEquals("47.2.0", info.loaderVersion)
            assertEquals(listOf(238222L to 4712866L), files.map { it.projectId to it.fileId })
            // Listed mods aren't copied; everything else is.
            assertEquals(null, zip.getEntry("$overrides/mods/jei.jar"))
            assertTrue(zip.getEntry("$overrides/mods/own.jar") != null)
            assertTrue(zip.getEntry("$overrides/config/a.toml") != null)
        }
    }

    @Test fun changedFilesAreCopiedNotListed() = runTest {
        val dir = gameDir()
        File(dir, "mods/jei.jar").writeText("edited")
        val out = tmp.newFile("cf.zip")
        out.outputStream().use { ModpackExporter.exportCurseForge(forge, dir, it, "1", "", ModpackExporter.Options()) }
        ZipFile(out).use { zip ->
            assertTrue(Packs.curseForgeInfo(zip.getInputStream(zip.getEntry(Packs.CF_MANIFEST)).readBytes().decodeToString()).second.isEmpty())
            assertTrue(zip.getEntry("overrides/mods/jei.jar") != null)
        }
    }

    @Test fun multiMcInstanceRoundTrips() = runTest {
        val dir = gameDir()
        val out = tmp.newFile("mmc.zip")
        out.outputStream().use { ModpackExporter.exportMultiMc(fabric, dir, it, ModpackExporter.Options()) }
        ZipFile(out).use { zip ->
            assertEquals(PackFormat.MULTIMC, Packs.detect(zip))
            val names = zip.entries().asSequence().map { it.name }.toList()
            assertEquals("Fab/", Packs.multiMcRoot(names))
            assertTrue("Fab/.minecraft/mods/jei.jar" in names)
            val info = Packs.multiMcInfo(
                zip.getInputStream(zip.getEntry("Fab/mmc-pack.json")).readBytes().decodeToString(),
                zip.getInputStream(zip.getEntry("Fab/instance.cfg")).readBytes().decodeToString(),
            )
            assertEquals("Fab", info.name)
            assertEquals("1.21.1", info.mcVersion)
            assertEquals(LoaderType.FABRIC, info.loader)
            assertEquals("0.16.5", info.loaderVersion)
        }
    }

    @Test fun loaderIds() {
        assertEquals("forge-47.2.0", ModpackExporter.curseForgeLoaderId(forge))
        assertEquals("fabric-0.16.5", ModpackExporter.curseForgeLoaderId(fabric))
        assertEquals(null, ModpackExporter.curseForgeLoaderId(fabric.copy(loader = LoaderType.VANILLA, loaderVersion = null)))
        try { ModpackExporter.curseForgeLoaderId(fabric.copy(loaderVersion = null)); fail() } catch (_: ContentException) {}
        try { ModpackExporter.multiMcPack(fabric.copy(loader = LoaderType.OPTIFINE)); fail() } catch (_: ContentException) {}
    }
}
