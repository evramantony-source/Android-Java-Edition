package dev.verdant.core.content

import dev.verdant.core.content.modpack.Packs
import dev.verdant.core.model.LoaderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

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
}
