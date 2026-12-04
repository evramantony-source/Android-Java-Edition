package dev.verdant.core.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ModMetadataTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun fabric() {
        val m = ModMetadata.fabric("""{"schemaVersion":1,"id":"sodium","version":"0.5.8","name":"Sodium","description":"Fast","authors":["JellySquid",{"name":"IMS"}],"icon":"assets/sodium/icon.png"}""")!!
        assertEquals("sodium", m.id); assertEquals("Sodium", m.name); assertEquals("0.5.8", m.version)
        assertEquals(listOf("JellySquid", "IMS"), m.authors)
        assertEquals("assets/sodium/icon.png", m.icon!!.decodeToString())
    }

    @Test fun forgeToml() {
        val toml = """
            modLoader="javafml" # comment
            loaderVersion="[47,)"
            authors="Top Author"
            [[mods]]
            modId="jei"
            version="${'$'}{file.jarVersion}"
            displayName="Just Enough Items"
            description='''
            Item list
            mod'''
            logoFile="logo.png"
            [[dependencies.jei]]
            modId="forge"
            [[mods]]
            modId="second"
        """.trimIndent()
        val m = ModMetadata.forgeToml(toml, "Forge")!!
        assertEquals("jei", m.id); assertEquals("Just Enough Items", m.name)
        assertEquals("Item list\nmod", m.description)
        assertEquals(listOf("Top Author"), m.authors)
        assertEquals("logo.png", m.icon!!.decodeToString())
    }

    @Test fun mcmodInfo() {
        assertEquals("OptiFine-ish", ModMetadata.mcmodInfo("""[{"modid":"x","name":"OptiFine-ish","version":"1.0","authorList":["a"]}]""")!!.name)
        assertEquals("y", ModMetadata.mcmodInfo("""{"modListVersion":2,"modList":[{"modid":"y"}]}""")!!.name)
        assertNull(ModMetadata.mcmodInfo("not json"))
    }

    @Test fun jarWithManifestVersionAndIcon() {
        val jar = File(tmp.root, "jei.jar")
        ZipOutputStream(jar.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("META-INF/MANIFEST.MF")); z.write("Manifest-Version: 1.0\nImplementation-Version: 15.2.0\n".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("META-INF/mods.toml")); z.write("[[mods]]\nmodId=\"jei\"\nversion=\"\${file.jarVersion}\"\nlogoFile=\"logo.png\"\n".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("logo.png")); z.write(byteArrayOf(1, 2, 3)); z.closeEntry()
        }
        val m = ModMetadata.read(jar)!!
        assertEquals("15.2.0", m.version)
        assertEquals(3, m.icon!!.size)
    }
}
