package dev.verdant.feature.modprofiles

import dev.verdant.core.repo.ModMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ModProfilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun game(): File = tmp.newFolder().also { g ->
        File(g, "mods").mkdirs(); File(g, "resourcepacks").mkdirs(); File(g, "shaderpacks").mkdirs()
    }

    private fun touch(f: File, text: String = "x") = f.also { it.parentFile.mkdirs(); it.writeText(text) }

    /** A jar with a fabric.mod.json. */
    private fun fabricJar(f: File, id: String, depends: Map<String, String> = emptyMap()) {
        f.parentFile.mkdirs()
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("fabric.mod.json"))
            val deps = depends.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" }
            z.write("""{"id":"$id","name":"$id","version":"1","depends":{$deps}}""".toByteArray())
            z.closeEntry()
        }
    }

    @Test fun captureAndSwitchOnlyRename() {
        val g = game()
        touch(File(g, "mods/sodium.jar")); touch(File(g, "mods/iris.jar")); touch(File(g, "mods/old.jar.disabled"))
        touch(File(g, "resourcepacks/Faithful.zip"))
        touch(File(g, "options.txt"), "version:3465\nrenderDistance:12\nresourcePacks:[\"vanilla\",\"file/Faithful.zip\"]\nfov:0.0\n")
        val mp = ModProfiles(g)
        val a = mp.capture(name = "A")
        assertEquals(mapOf("iris.jar" to true, "old.jar" to false, "sodium.jar" to true), a.mods)
        assertEquals("12", a.options["renderDistance"])
        assertNull(a.options["fov"])
        val b = a.copy(id = "b", name = "B", mods = mapOf("iris.jar" to false, "old.jar" to true, "sodium.jar" to true), options = a.options + ("renderDistance" to "6"))
        mp.save(ProfileFile(listOf(a, b), active = a.id))
        fun contentBytes() = listOf("mods", "resourcepacks", "shaderpacks").sumOf { d -> File(g, d).listFiles().orEmpty().sumOf { it.length() } }
        fun contentCount() = listOf("mods", "resourcepacks", "shaderpacks").sumOf { d -> File(g, d).listFiles().orEmpty().size }
        val bytesBefore = contentBytes(); val countBefore = contentCount()

        val r = mp.switchTo("b")
        assertEquals(1, r.turnedOn); assertEquals(1, r.turnedOff)
        assertTrue(File(g, "mods/iris.jar.disabled").isFile)
        assertTrue(File(g, "mods/old.jar").isFile)
        assertTrue(File(g, "options.txt").readText().contains("renderDistance:6\n"))
        assertTrue(File(g, "options.txt").readText().contains("fov:0.0"))
        assertEquals("b", mp.load().active)
        // Same files, renamed: nothing copied or duplicated.
        assertEquals(bytesBefore, contentBytes()); assertEquals(countBefore, contentCount())

        mp.switchTo(a.id)
        assertTrue(File(g, "mods/iris.jar").isFile)
        assertTrue(File(g, "mods/old.jar.disabled").isFile)
        assertTrue(File(g, "options.txt").readText().contains("renderDistance:12\n"))
    }

    @Test fun handChangesAreKeptInTheActiveProfile() {
        val g = game()
        touch(File(g, "mods/a.jar")); touch(File(g, "mods/b.jar"))
        val mp = ModProfiles(g)
        val one = mp.capture("one", "One")
        val two = one.copy(id = "two", name = "Two", mods = mapOf("a.jar" to false, "b.jar" to true))
        mp.save(ProfileFile(listOf(one, two), active = "one"))
        // The player turns b off by hand while on "One"…
        File(g, "mods/b.jar").renameTo(File(g, "mods/b.jar.disabled"))
        mp.switchTo("two")
        mp.switchTo("one")
        // …and "One" remembers it.
        assertTrue(File(g, "mods/b.jar.disabled").isFile)
        assertTrue(File(g, "mods/a.jar").isFile)
    }

    @Test fun newAndMissingFilesAreReported() {
        val g = game()
        touch(File(g, "mods/a.jar"))
        val mp = ModProfiles(g)
        val p = mp.capture("p", "P").copy(mods = mapOf("a.jar" to false, "gone.jar" to true))
        mp.save(ProfileFile(listOf(p)))
        touch(File(g, "mods/new.jar"))
        val r = mp.switchTo("p")
        assertEquals(listOf("gone.jar"), r.missing)
        assertEquals(listOf("new.jar"), r.notInProfile)
        assertTrue(File(g, "mods/new.jar").isFile)
        assertTrue(File(g, "mods/a.jar.disabled").isFile)
    }

    @Test fun nameClashIsReportedNotOverwritten() {
        val g = game()
        touch(File(g, "mods/a.jar"), "new"); touch(File(g, "mods/a.jar.disabled"), "old")
        val mp = ModProfiles(g)
        // Both files show as "a.jar"; enabling the disabled one would overwrite the other.
        val p = ModProfile("p", "P", mods = mapOf("a.jar" to true))
        mp.save(ProfileFile(listOf(p)))
        val r = mp.switchTo("p")
        assertEquals(listOf("a.jar"), r.failed)
        assertEquals("new", File(g, "mods/a.jar").readText())
        assertEquals("old", File(g, "mods/a.jar.disabled").readText())
    }

    @Test fun optionsAreNotWrittenBeforeTheFirstStart() {
        val g = game()
        val mp = ModProfiles(g)
        mp.apply(ModProfile("p", "P", options = mapOf("renderDistance" to "4")))
        assertFalse(File(g, "options.txt").exists())
    }

    @Test fun irisShaderSwitch() {
        val g = game()
        touch(File(g, "mods/iris-1.7.jar"))
        touch(File(g, "config/iris.properties"), "#comment\nenableShaders=true\nshaderPack=BSL.zip\nmaxShadowRenderDistance=8\n")
        assertEquals(ShaderState(true, "BSL.zip"), Shaders.read(g))
        Shaders.write(g, ShaderState(false, "BSL.zip"))
        val t = File(g, "config/iris.properties").readText()
        assertTrue(t.contains("enableShaders=false")); assertTrue(t.contains("maxShadowRenderDistance=8")); assertTrue(t.contains("#comment"))
    }

    @Test fun optifineShaderSwitch() {
        val g = game()
        touch(File(g, "mods/OptiFine_1.20.1_HD_U_I6.jar"))
        Shaders.write(g, ShaderState(true, "Sildurs.zip"))
        assertEquals("shaderPack=Sildurs.zip\n", File(g, "optionsshaders.txt").readText())
        assertEquals(ShaderState(true, "Sildurs.zip"), Shaders.read(g))
        Shaders.write(g, ShaderState(false, "Sildurs.zip"))
        assertEquals(ShaderState(false, null), Shaders.read(g))
    }

    private fun mod(name: String, id: String, vararg deps: String) =
        Starters.ModFile(name, ModMeta(id, id, "1", null, emptyList(), "Fabric", depends = deps.associateWith { "*" } + ("minecraft" to "1.20.1")))

    @Test fun startersFromInstalledMods() {
        val mods = listOf(
            mod("sodium.jar", "sodium"), mod("iris.jar", "iris", "sodium"), mod("lithium.jar", "lithium"),
            mod("fabric-api.jar", "fabric-api"), mod("dh.jar", "distanthorizons"),
            mod("addon.jar", "irisaddon", "iris"), mod("addon2.jar", "deep", "irisaddon"),
            mod("jei.jar", "rei", "fabric-api"), Starters.ModFile("OptiFabric.jar", null),
        )
        val current = ModProfile("c", "", mods = mods.associate { it.name to (it.name != "lithium.jar") },
            resourcePacks = mapOf("Faithful.zip" to false), shaderPacks = mapOf("BSL.zip" to false, "Comp.zip" to false),
            shaders = ShaderState(true, "Comp.zip"))
        val s = Starters.build(current, mods, listOf("BSL.zip", "Comp.zip"))
        assertEquals(listOf("performance", "shaders", "all"), s.map { it.starter })
        val perf = s[0]
        // Sodium family on (lithium was off), heavy mods and everything needing them off, libraries on.
        assertEquals(true, perf.mods["sodium.jar"]); assertEquals(true, perf.mods["lithium.jar"]); assertEquals(true, perf.mods["fabric-api.jar"])
        assertEquals(true, perf.mods["jei.jar"])
        assertEquals(false, perf.mods["iris.jar"]); assertEquals(false, perf.mods["dh.jar"])
        assertEquals(false, perf.mods["addon.jar"]); assertEquals(false, perf.mods["addon2.jar"])
        assertEquals(false, perf.mods["OptiFabric.jar"])
        assertEquals(ShaderState(false, "Comp.zip"), perf.shaders)
        val shaders = s[1]
        assertTrue(shaders.mods.values.all { it })
        assertEquals(ShaderState(true, "Comp.zip"), shaders.shaders)
        assertEquals(true, shaders.shaderPacks["Comp.zip"])
        val all = s[2]
        assertTrue(all.mods.values.all { it }); assertTrue(all.resourcePacks.values.all { it }); assertTrue(all.shaderPacks.values.all { it })
    }

    @Test fun noShadersStarterWithoutAShaderModOrPack() {
        val mods = listOf(mod("sodium.jar", "sodium"))
        val current = ModProfile("c", "", mods = mapOf("sodium.jar" to true))
        assertEquals(listOf("performance", "all"), Starters.build(current, mods, listOf("BSL.zip")).map { it.starter })
        val withIris = mods + mod("iris.jar", "iris")
        assertEquals(listOf("performance", "all"), Starters.build(current, withIris, emptyList()).map { it.starter })
        assertTrue(Starters.build(current, emptyList(), emptyList()).isEmpty())
    }

    @Test fun providedIdsSatisfyDependencies() {
        // "embeddium" provides "sodium"; turning off a heavy mod mustn't take a mod needing "sodium" with it.
        val emb = Starters.ModFile("embeddium.jar", ModMeta("embeddium", "Embeddium", "1", null, emptyList(), "NeoForge", provides = listOf("sodium")))
        val user = mod("needs.jar", "needs", "sodium")
        assertEquals(setOf("x.jar"), Starters.withDependents(listOf(emb, user, mod("x.jar", "physicsmod")), setOf("x.jar")))
    }

    @Test fun generateReadsRealJars() {
        val g = game()
        fabricJar(File(g, "mods/sodium-fabric-0.5.jar"), "sodium")
        fabricJar(File(g, "mods/iris-mc1.20.1.jar"), "iris", mapOf("sodium" to ">=0.5"))
        touch(File(g, "shaderpacks/BSL.zip"))
        val s = Starters.generate(g)
        assertEquals(listOf("performance", "shaders", "all"), s.map { it.starter })
        assertEquals(false, s[0].mods["iris-mc1.20.1.jar"])
        assertEquals(true, s[0].mods["sodium-fabric-0.5.jar"])
        assertEquals(ShaderState(true, "BSL.zip"), s[1].shaders)
    }
}
