package dev.verdant.launcher.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import dev.verdant.core.model.Account
import dev.verdant.core.model.AccountType
import dev.verdant.core.model.GlobalGameSettings
import dev.verdant.core.model.Instance
import dev.verdant.core.model.InstanceSettings
import dev.verdant.engine.api.LaunchRequest
import org.junit.Assert.assertEquals
import org.junit.Test

class GameDisplayTest {
    private fun request(global: GlobalGameSettings, own: InstanceSettings = InstanceSettings()) = LaunchRequest(
        instance = Instance(id = "a", name = "A", mcVersion = "1.20.1", versionId = "1.20.1", settings = own),
        account = Account("o", AccountType.OFFLINE, "Steve", "00000000-0000-0000-0000-000000000000"),
        global = global, gameHome = "/x", gameDir = "/x",
    )

    @Test fun percentageOfTheScreen() {
        assertEquals(IntSize(1200, 540), gameResolution(request(GlobalGameSettings(resolutionScale = 50)), 2400, 1080))
        // The instance's own setting wins; sizes are even.
        assertEquals(IntSize(1798, 810), gameResolution(request(GlobalGameSettings(), InstanceSettings(resolutionScale = 75)), 2399, 1080))
    }

    @Test fun customWidthAndHeight() {
        val g = GlobalGameSettings(customResolution = true, customWidth = 1281, customHeight = 720, resolutionScale = 50)
        assertEquals(IntSize(1280, 720), gameResolution(request(g), 2400, 1080))
        // Switched on but never set: falls back to the percentage.
        assertEquals(IntSize(1200, 540), gameResolution(request(g.copy(customWidth = 0)), 2400, 1080))
    }

    @Test fun magnifierStaysInsideTheFrame() {
        val bmp = IntSize(1200, 540); val screen = IntSize(2400, 1080); val window = IntSize(1440, 400)
        // Bottom left at 2×: 360×100 bitmap pixels, pushed back inside the frame.
        assertEquals(IntOffset(0, 440) to IntSize(360, 100), magnifierSource(bmp, screen, window, 2f, Offset(0f, 1f)))
        val (o, s) = magnifierSource(bmp, screen, window, 4f, Offset(0.5f, 0.5f))
        assertEquals(IntSize(180, 50), s)
        assertEquals(IntOffset(510, 245), o)
        // Zoomed out past the frame: the whole frame.
        assertEquals(IntOffset(0, 0) to bmp, magnifierSource(bmp, screen, IntSize(4800, 2160), 1f, Offset(0.5f, 0.5f)))
    }
}
