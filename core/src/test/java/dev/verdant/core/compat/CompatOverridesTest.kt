package dev.verdant.core.compat

import dev.verdant.core.install.ParseWarnings
import dev.verdant.core.install.VersionJson
import dev.verdant.core.install.LenientJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CompatOverridesTest {
    @Test fun bundledFileParses() {
        val f = CompatJson.parse(File("../compat/overrides.json").readText())
        assertEquals(1, f.schema)
        assertTrue(f.javaSources.isNotEmpty())
        assertEquals("1.2", f.vulkan?.minApi)
    }

    @Test fun bundledJavaSourcesHaveAFallback() {
        val sources = CompatJson.parse(File("../compat/overrides.json").readText()).javaSources
        assertTrue("at least two Java download sources", sources.size >= 2)
        val files = sources.first { it.type == "github-files" }
        assertEquals("main", files.ref)
        assertTrue(files.path!!.contains("{major}"))
        sources.filter { it.type == "github-release" }.forEach { assertTrue(it.asset != null || it.assetPattern != null) }
    }

    @Test fun unknownFieldsAndBrokenRulesAreSkipped() {
        val warnings = mutableListOf<String>()
        ParseWarnings.listener = { warnings += it }
        val f = CompatJson.parse(
            """{"schema": 2, "futureField": {"a": 1}, "rules": [
                 {"comment": "ok", "match": {"pattern": "^26\\."}, "jvmArgs": ["-Dx=1"], "newThing": true},
                 {"comment": "broken", "jvmArgs": "not a list"},
                 {"comment": "second", "java": 29, "env": {"A": "b"}}
               ]}"""
        )
        assertEquals(listOf("ok", "second"), f.rules.map { it.comment })
        assertEquals(1, warnings.size)
        val r = ResolvedCompat.merge(f.rules)
        assertEquals(listOf("-Dx=1"), r.jvmArgs)
        assertEquals(29, r.java)
        assertEquals(mapOf("A" to "b"), r.env)
    }

    @Test fun removeJvmArgsByPrefix() {
        val args = listOf("-Xmx2G", "-XX:+UseG1GC", "-Dfoo=1", "-XX:MaxGCPauseMillis=50")
        assertEquals(listOf("-Xmx2G", "-Dfoo=1"), ResolvedCompat.removeArgs(args, listOf("-XX:"), withValue = false))
    }

    @Test fun removeGameArgsTakesTheirValue() {
        val args = listOf("--username", "CITest", "--quickPlayPath", "qp.json", "--demo", "--width", "854")
        assertEquals(
            listOf("--username", "CITest", "--width", "854"),
            ResolvedCompat.removeArgs(args, listOf("--quickPlayPath", "--demo"), withValue = true),
        )
    }

    @Test fun versionJsonSkipsUnreadableLibrariesAndUnknownFields() {
        val warnings = mutableListOf<String>()
        ParseWarnings.listener = { warnings += it }
        val v = LenientJson.decodeFromString(
            VersionJson.serializer(),
            """{"id": "26.9-snapshot-1", "type": "snapshot", "javaVersion": {"component": "java-runtime-zeta", "majorVersion": 29},
                "someNewField": [1, 2, 3],
                "libraries": [
                  {"name": "org.lwjgl:lwjgl:3.5.0", "downloads": {"artifact": {"path": "a.jar", "sha1": "00", "size": 1, "url": "https://x/a.jar"}},
                   "rules": [{"action": "allow", "os": {"name": "linux"}, "features": {"is_new": true}}]},
                  {"name": {"not": "a string"}},
                  {"name": "com.example:new:1", "newKind": {"x": 1}}
                ]}"""
        )
        assertEquals(29, v.javaVersion?.majorVersion)
        assertEquals(listOf("org.lwjgl:lwjgl:3.5.0", "com.example:new:1"), v.libraries.map { it.name })
        assertEquals(1, warnings.size)
        assertNull(v.inheritsFrom)
    }

    @Test fun downloadedCopyWithoutAndroidListKeepsTheBuiltInOne() {
        val dir = java.nio.file.Files.createTempDirectory("compat").toFile()
        val cache = java.io.File(dir, "overrides.json")
        val bundled = """{"schema":1,"androidMods":[{"name":"X","ids":["x"],"reason":"r"}],"loaderRules":[{"loader":"quilt","min":"1"}],"testedLoaders":[{"loader":"quilt","mc":"1","version":"1","result":"pass"}]}"""
        val store = CompatStore(cache) { bundled.byteInputStream() }
        cache.writeText("""{"schema":1,"rules":[]}""")
        assertEquals(listOf("x"), store.current().androidMods.single().ids)
        assertEquals("1", store.current().loaderRules.single().min)
        assertEquals("pass", store.current().testedLoaders.single().result)
        // A downloaded list, even an empty one, wins.
        cache.writeText("""{"schema":1,"androidMods":[]}"""); cache.setLastModified(cache.lastModified() + 2000)
        assertTrue(store.current().androidMods.isEmpty())
    }
}
