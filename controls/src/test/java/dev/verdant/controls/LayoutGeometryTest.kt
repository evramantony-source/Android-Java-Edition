package dev.verdant.controls

import com.movtery.layer_controller.data.VisibilityType
import com.movtery.layer_controller.layout.loadLayoutFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The default layout on landscape screens from a 5" phone to a 13" tablet: no two buttons that can
 * be on screen together overlap, none reach off screen, and none cover the menu button's default
 * spot. Sizes are the safe area (the screen minus a display cutout) in dp, at several densities.
 */
class LayoutGeometryTest {
    private val layout = loadLayoutFromString(File("src/main/assets/controls/verdant_default.json").readText())

    /** width x height in dp, landscape safe area. */
    private val screens = listOf(
        540 to 320,   // smallest supported: 5" 16:9 phone minus a cutout
        592 to 360,   // 4.7" phone
        640 to 360,   // 5" 16:9 phone
        640 to 320,   // the CI emulator (320x640 mdpi)
        732 to 412,   // 6.1" 19.5:9
        891 to 411,   // Galaxy S25 Ultra at its default resolution
        915 to 412,   // 6.7" 20:9
        960 to 448,   // 21:9
        841 to 701,   // foldable inner screen
        1024 to 768,  // 4:3 tablet
        1280 to 800,  // 10" 16:10 tablet
        1366 to 1024, // 13" tablet
    )

    @Test fun noOverlapsOrOffScreenButtonsOnAnyScreen() {
        for ((wDp, hDp) in screens) for (density in listOf(1f, 2f, 2.625f, 3.5f)) {
            val w = (wDp * density).toInt(); val h = (hDp * density).toInt()
            val boxes = LayoutGeometry.boxes(layout, w, h, density)
            assertEquals("every default widget has a fixed size", 15, boxes.size)
            val overlaps = LayoutGeometry.overlaps(boxes)
            assertTrue("${wDp}x$hDp dp @$density: $overlaps", overlaps.isEmpty())
            val off = LayoutGeometry.offScreen(boxes, w, h)
            assertTrue("${wDp}x$hDp dp @$density off screen: $off", off.isEmpty())
            // The menu button (44 dp at 2 % x 35 % of the screen by default) stays clear too.
            val ballX = 0.02f * w; val ballY = 0.35f * h; val ball = 44 * density
            val ballBox = LayoutGeometry.Box("ball", "menu", "-", VisibilityType.ALWAYS, ballX, ballY, ballX + ball, ballY + ball)
            val hit = LayoutGeometry.overlaps(boxes + ballBox).filter { it.first === ballBox || it.second === ballBox }
            assertTrue("${wDp}x$hDp dp: menu button covered by $hit", hit.isEmpty())
        }
    }

    @Test fun upstreamDefaultOverlapsOnNarrowScreens() {
        // Why Verdant has its own default: Zalith's sizes follow the screen height, so its top row
        // overlaps on anything narrower than about 20:9 (and badly in portrait).
        val upstream = loadLayoutFromString(File("../third_party/zalith/ZalithLauncher/src/main/assets/default_layout.json").readText())
        assertTrue(LayoutGeometry.overlaps(LayoutGeometry.boxes(upstream, 1280, 800, 1f)).isNotEmpty())
        assertTrue(LayoutGeometry.overlaps(LayoutGeometry.boxes(upstream, 1080, 2340, 2.625f)).isNotEmpty())
    }

    @Test fun visibilityRules() {
        val v = VisibilityType.entries
        assertEquals(VisibilityType.IN_GAME, LayoutGeometry.combine(VisibilityType.ALWAYS, VisibilityType.IN_GAME))
        assertEquals(null, LayoutGeometry.combine(VisibilityType.IN_MENU, VisibilityType.IN_GAME))
        assertEquals(3, v.size)
    }
}
