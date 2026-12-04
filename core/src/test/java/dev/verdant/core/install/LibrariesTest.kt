package dev.verdant.core.install

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrariesTest {
    @Test fun mavenPaths() {
        assertEquals("com/mojang/brigadier/1.3.10/brigadier-1.3.10.jar", Libraries.pathOf("com.mojang:brigadier:1.3.10"))
        assertEquals(
            "org/lwjgl/lwjgl/3.3.3/lwjgl-3.3.3-natives-linux.jar",
            Libraries.pathOf("org.lwjgl:lwjgl:3.3.3:natives-linux"),
        )
        assertEquals("de/oceanlabs/mcp/mcp_config/1.20.1/mcp_config-1.20.1.zip", Libraries.pathOf("de.oceanlabs.mcp:mcp_config:1.20.1@zip"))
        assertEquals("a/b/c/1/c-1-srg.zip", Libraries.pathOf("a.b:c:1:srg@zip"))
    }

    @Test fun filtersDesktopOnlyLibraries() {
        assertTrue(Libraries.isFiltered("org.lwjgl:lwjgl:3.3.3"))
        assertTrue(Libraries.isFiltered("net.java.jinput:jinput-platform:2.0.5"))
        assertFalse(Libraries.isFiltered("com.mojang:authlib:6.0.54"))
    }

    @Test fun replacesBrokenLibraries() {
        assertEquals("net.java.dev.jna:jna:5.13.0", Libraries.replacementFor("net.java.dev.jna:jna:4.4.0")?.name)
        assertNull(Libraries.replacementFor("net.java.dev.jna:jna:5.14.0"))
        assertEquals("com.github.oshi:oshi-core:6.3.0", Libraries.replacementFor("com.github.oshi:oshi-core:6.2.2")?.name)
        assertNull(Libraries.replacementFor("com.github.oshi:oshi-core:6.4.0"))
        assertNotNull(Libraries.replacementFor("org.ow2.asm:asm-all:4.1"))
        assertNull(Libraries.replacementFor("com.mojang:authlib:6.0.54"))
    }

    @Test fun linuxRules() {
        assertTrue(Libraries.rulesAllow(null))
        val osx = VersionJson.Rule(action = "allow", os = VersionJson.OsRule(name = "osx"))
        val linux = VersionJson.Rule(action = "allow", os = VersionJson.OsRule(name = "linux"))
        val all = VersionJson.Rule(action = "allow")
        val notOsx = VersionJson.Rule(action = "disallow", os = VersionJson.OsRule(name = "osx"))
        assertFalse(Libraries.rulesAllow(listOf(osx)))
        assertTrue(Libraries.rulesAllow(listOf(linux)))
        assertTrue(Libraries.rulesAllow(listOf(all, notOsx)))
    }
}
