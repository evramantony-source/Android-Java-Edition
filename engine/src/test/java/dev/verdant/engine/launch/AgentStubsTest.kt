package dev.verdant.engine.launch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class AgentStubsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun jar(vararg names: String): File = tmp.newFile("agent.jar").also { f ->
        ZipOutputStream(f.outputStream()).use { z -> names.forEach { z.putNextEntry(ZipEntry(it)); z.write(byteArrayOf(1, 2, 3)); z.closeEntry() } }
    }

    @Test fun copiesOnlyTheStub() {
        val agent = jar("com/mio/libpatcher/MainAgent.class", "javassist/CtClass.class",
            "com/mio/libpatcher/transformer/oshi/OshiLibcFunctionsStub.class", "com/mio/libpatcher/transformer/oshi/LinuxLibcFunctionsTransformer.class")
        val out = AgentStubs.extract(agent, File(tmp.root, "stubs/oshi.jar"))
        assertNotNull(out)
        val names = ZipFile(out!!).use { z -> z.entries().asSequence().map { it.name }.toList() }
        assertEquals(listOf("META-INF/MANIFEST.MF", "com/mio/libpatcher/transformer/oshi/OshiLibcFunctionsStub.class"), names)
    }

    @Test fun noStubNoJar() {
        assertNull(AgentStubs.extract(jar("com/mio/libpatcher/MainAgent.class"), File(tmp.root, "oshi.jar")))
        assertNull(AgentStubs.extract(File(tmp.root, "missing.jar"), File(tmp.root, "oshi2.jar")))
    }

    @Test fun onlyForOshiFfm() {
        assertTrue(AgentStubs.needed(listOf("net.fabricmc:fabric-loader:0.20.1", "com.github.oshi:oshi-core-ffm:7.7.2")))
        assertFalse(AgentStubs.needed(listOf("com.github.oshi:oshi-core:6.6.5")))
    }
}
