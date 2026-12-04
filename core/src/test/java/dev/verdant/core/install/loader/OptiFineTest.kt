package dev.verdant.core.install.loader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OptiFineTest {
    // Same structure as optifine.net/downloads (sections, main/more/preview rows).
    private val page = """
        <h2>Minecraft 1.20.4</h2>
        <table class='downloadTable mainTable'>
          <tr class='downloadLine downloadLinePreview'>
            <td class='colFile'>OptiFine HD U I7 pre3</td>
            <td class='colMirror'><a href="http://optifine.net/adloadx?f=preview_OptiFine_1.20.4_HD_U_I7_pre3.jar">(Mirror)</a></td>
            <td class='colForge'>Forge N/A</td><td class='colDate'>01.02.2024</td>
          </tr>
        </table>
        <h2>Minecraft 1.20.1</h2>
        <table class='downloadTable mainTable'>
          <tr class='downloadLine downloadLineMain'>
            <td class='colFile'>OptiFine HD U I6</td>
            <td class='colDownload'><a href="http://adfoc.us/serve/sitelinks/?id=1&url=http://optifine.net/adloadx?f=OptiFine_1.20.1_HD_U_I6.jar&x=0298">Download</a></td>
            <td class='colMirror'><a href="http://optifine.net/adloadx?f=OptiFine_1.20.1_HD_U_I6.jar">(Mirror)</a></td>
            <td class='colForge'>Forge 47.2.18</td><td class='colDate'>21.12.2023</td>
          </tr>
        </table>
        <div><table class='downloadTable'>
          <tr class='downloadLine downloadLineMore'>
            <td class='colMirror'><a href="http://optifine.net/adloadx?f=OptiFine_1.20.1_HD_U_I5.jar">(Mirror)</a></td>
            <td class='colForge'>Forge 47.0.35</td><td class='colDate'>07.07.2023</td>
          </tr>
        </table></div>
        <h2>Minecraft 1.8.0</h2>
        <table><tr class='downloadLine downloadLineMain'>
          <td class='colMirror'><a href="http://optifine.net/adloadx?f=OptiFine_1.8.0_HD_U_I7.jar">(Mirror)</a></td>
        </tr></table>
    """.trimIndent()

    @Test fun parsesBuilds() {
        val b = OptiFineProvider.parse(page)
        assertEquals(4, b.size)
        val pre = b[0]
        assertEquals("1.20.4", pre.mc); assertEquals("HD_U_I7_pre3", pre.edition); assertTrue(pre.preview)
        assertEquals(null, pre.forge)
        assertEquals("preview_OptiFine_1.20.4_HD_U_I7_pre3.jar", pre.fileName)
        assertEquals(OptiFineBuild("1.20.1", "HD_U_I6", false, "Forge 47.2.18", "21.12.2023"), b[1])
        assertEquals("HD_U_I5", b[2].edition)
        assertEquals("OptiFine_1.20.1_HD_U_I6.jar", b[1].fileName)
        assertEquals("HD U I6", b[1].display)
    }

    @Test fun sameGameVersion() {
        assertTrue(OptiFineProvider.sameGame("1.8.0", "1.8"))
        assertFalse(OptiFineProvider.sameGame("1.20.1", "1.20"))
    }
}
