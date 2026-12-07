package dev.verdant.core.packs

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Pack formats come from what each era's client jar really contains (checked against Mojang's jars). */
class ResourcePacksTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun jar(vararg entries: Pair<String, String>): File = tmp.newFile().also { f ->
        ZipOutputStream(f.outputStream()).use { z -> entries.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
    }

    private fun format(vararg entries: Pair<String, String>) = ZipFile(jar(*entries)).use { PackFormat.fromJar(it) }

    @Test fun formatFromEachEra() {
        // 26.3 / 1.21.9+: two-part resource format
        assertEquals(PackFormat(97, 1, PackFormat.Source.VERSION_JSON), format("version.json" to """{"pack_version":{"resource_major":97,"resource_minor":1,"data_major":121,"data_minor":0}}""", "assets/x" to ""))
        // 1.18–1.21.8
        assertEquals(15, format("version.json" to """{"pack_version":{"resource":15,"data":15}}""")!!.major)
        // 1.14–1.17
        assertEquals(6, format("version.json" to """{"pack_version":6}""", "pack.mcmeta" to """{"pack":{"pack_format":6}}""")!!.major)
        // 1.13 and 1.6: the jar's pack.mcmeta
        assertEquals(PackFormat(4, 0, PackFormat.Source.PACK_MCMETA), format("pack.mcmeta" to """{"pack":{"description":"x","pack_format":4}}""", "assets/minecraft/lang/en_us.json" to "{}"))
        // 1.11–1.12: lower-case lang file
        assertEquals(PackFormat(3, 0, PackFormat.Source.JAR_CONTENTS), format("assets/minecraft/lang/en_us.lang" to "", "assets/minecraft/textures/entity/elytra.png" to ""))
        // 1.9–1.10: elytra, mixed-case lang
        assertEquals(2, format("assets/minecraft/lang/en_US.lang" to "", "assets/minecraft/textures/entity/elytra.png" to "")!!.major)
        // 1.7–1.8
        assertEquals(1, format("assets/minecraft/lang/en_US.lang" to "")!!.major)
        // 1.5 and older: no assets, no resource packs
        assertNull(format("net/minecraft/client/Minecraft.class" to ""))
    }

    @Test fun mcmetaUsesRangeFrom65() {
        val new = Json.parseToJsonElement(PackFormat.mcmeta("Hi", PackFormat(69, 0, PackFormat.Source.VERSION_JSON))).jsonObject["pack"]!!.jsonObject
        assertEquals(listOf("69", "0"), new["min_format"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("69", "0"), new["max_format"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertFalse("pack_format" in new)
        val old = Json.parseToJsonElement(PackFormat.mcmeta("Hi \"there\"", PackFormat(15, 0, PackFormat.Source.VERSION_JSON))).jsonObject["pack"]!!.jsonObject
        assertEquals("15", old["pack_format"]!!.jsonPrimitive.content)
        assertEquals("Hi \"there\"", old["description"]!!.jsonPrimitive.content)
    }

    @Test fun vanillaJarListsTexturesStringsAndModelParents() {
        val f = jar(
            "version.json" to """{"pack_version":{"resource":15,"data":15}}""",
            "assets/minecraft/textures/block/stone.png" to "png",
            "assets/minecraft/textures/block/lantern.png" to "png",
            "assets/minecraft/textures/block/lantern.png.mcmeta" to """{"animation":{}}""",
            "assets/minecraft/textures/item/stick.png" to "png",
            "assets/minecraft/lang/en_us.json" to """{"block.minecraft.stone":"Stone"}""",
            "assets/minecraft/models/item/generated.json" to "{}",
            "assets/minecraft/models/item/handheld.json" to "{}",
        )
        VanillaJar(f).use { j ->
            assertEquals(listOf("block/lantern.png", "block/stone.png", "item/stick.png"), j.textures)
            assertEquals(listOf("block", "item"), j.categories)
            assertTrue(j.textureMeta("block/lantern.png")!!.contains("animation"))
            assertNull(j.textureMeta("block/stone.png"))
            assertEquals("Stone", j.english()!!.entries["block.minecraft.stone"])
            assertEquals("item/handheld", j.itemModelParent(true))
            assertEquals("item/generated", j.itemModelParent(false))
        }
        VanillaJar(jar("assets/minecraft/lang/en_US.lang" to "a.b=Hello\n# c\nx.y=A=B\n", "assets/minecraft/models/item/stick.json" to "{}")).use { j ->
            val l = j.english()!!
            assertTrue(l.legacy); assertEquals("en_US.lang", l.fileName)
            assertEquals(mapOf("a.b" to "Hello", "x.y" to "A=B"), l.entries)
            assertEquals("builtin/generated", j.itemModelParent(true))
        }
        VanillaJar(jar("assets/minecraft/lang/en_US.lang" to "")).use { assertNull(it.itemModelParent(false)) }
    }

    @Test fun projectEditsExportAndInstall() {
        val store = PackStore(tmp.newFolder("packs"))
        val p = store.create("My Pack!", "Made on a phone", "1.20.1", PackFormat(15, 0, PackFormat.Source.VERSION_JSON))
        assertEquals(1, store.all().size)
        p.saveTexture("block/stone.png", byteArrayOf(1, 2, 3), null)
        p.saveTexture("block/lantern.png", byteArrayOf(4), """{"animation":{"frametime":4}}""")
        assertEquals(listOf("block/lantern.png", "block/stone.png"), p.changedTextures())
        p.revertTexture("block/lantern.png")
        assertEquals(listOf("block/stone.png"), p.changedTextures())
        try { p.saveTexture("../../../../evil.png", byteArrayOf(1), null); fail() } catch (_: IllegalArgumentException) {}
        try { p.replaceSound("random/click.ogg", byteArrayOf(1, 2, 3, 4, 5)); fail() } catch (_: IllegalArgumentException) {}
        p.replaceSound("random/click.ogg", "OggS....".toByteArray())
        p.saveLang(Lang("en_us", false, mapOf("block.minecraft.stone" to "Rock")))
        assertEquals("Rock", p.lang("en_us", false).entries["block.minecraft.stone"])
        p.saveItemModel("stick", "item/handheld", "item/stick")
        assertEquals(listOf("stick"), p.itemModels())

        val zip = File(tmp.root, "out/${p.zipName()}")
        assertEquals("My Pack_.zip", p.zipName())
        p.export(zip)
        val names = ZipFile(zip).use { z -> z.entries().asSequence().map { it.name }.toSet() }
        assertTrue(names.containsAll(listOf("pack.mcmeta", "assets/minecraft/textures/block/stone.png", "assets/minecraft/sounds/random/click.ogg",
            "assets/minecraft/lang/en_us.json", "assets/minecraft/models/item/stick.json")))
        assertEquals(15, ZipFile(zip).use { z -> Json.parseToJsonElement(String(z.getInputStream(z.getEntry("pack.mcmeta")).readBytes())).jsonObject["pack"]!!.jsonObject["pack_format"]!!.jsonPrimitive.content.toInt() })

        val game = tmp.newFolder("game")
        File(game, "options.txt").writeText("fov:0.0\nresourcePacks:[\"vanilla\",\"file/Other.zip\"]\nincompatibleResourcePacks:[]\n")
        PackInstaller.install(game, zip, p.format, enable = true)
        assertTrue(File(game, "resourcepacks/My Pack_.zip").isFile)
        val opts = File(game, "options.txt").readLines()
        assertEquals("resourcePacks:[\"vanilla\",\"file/Other.zip\",\"file/My Pack_.zip\"]", opts.single { it.startsWith("resourcePacks:") })
        assertTrue("fov:0.0" in opts)

        // Before 1.13 packs are listed by file name, without "vanilla".
        val old = tmp.newFolder("old")
        PackInstaller.install(old, zip, PackFormat(3, 0, PackFormat.Source.JAR_CONTENTS), enable = true)
        assertEquals("resourcePacks:[\"My Pack_.zip\"]", File(old, "options.txt").readLines().single())

        store.delete(p.meta.id)
        assertTrue(store.all().isEmpty())
    }
}
