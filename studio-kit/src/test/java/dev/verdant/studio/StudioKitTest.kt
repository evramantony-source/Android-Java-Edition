package dev.verdant.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioKitTest {
    private val red = 0xFFFF0000.toInt()
    private val blue = 0xFF0000FF.toInt()

    @Test fun skinFacesSitWhereMinecraftPutsThem() {
        val l = TextureLayout.skin(slim = false)
        assertEquals(TexRect(8, 8, 8, 8), l.box("head").rect(Face.FRONT))
        assertEquals(TexRect(40, 8, 8, 8), l.box("hat").rect(Face.FRONT))
        assertEquals(TexRect(20, 20, 8, 12), l.box("body").rect(Face.FRONT))
        assertEquals(TexRect(44, 20, 4, 12), l.box("rightArm").rect(Face.FRONT))
        assertEquals(TexRect(36, 52, 4, 12), l.box("leftArm").rect(Face.FRONT))
        assertEquals(TexRect(36, 52, 3, 12), TextureLayout.skin(slim = true).box("leftArm").rect(Face.FRONT))
        assertEquals(TexRect(52, 52, 3, 12), TextureLayout.skin(slim = true).box("leftSleeve").rect(Face.FRONT))
        assertNull(l.texelAt(0, 0)) // corner left unused by the head
        assertEquals("head", l.texelAt(8, 0)?.box?.id)
    }

    @Test fun mirrorSwapsLeftAndRightAndIsItsOwnInverse() {
        for (slim in listOf(false, true)) {
            val l = TextureLayout.skin(slim)
            for (y in 0 until 64) for (x in 0 until 64) {
                val m = l.mirror(x, y) ?: continue
                assertEquals("($x,$y) slim=$slim", x to y, l.mirror(m.first, m.second))
            }
        }
        val l = TextureLayout.skin(false)
        assertEquals(39 to 52, l.mirror(44, 20)) // right arm front, outer column -> left arm front, outer column
        assertEquals(15 to 8, l.mirror(8, 8)) // head front flips within itself
        assertEquals(16 to 8, l.mirror(7, 8)?.let { it }) // head right side (back edge) -> left side (back edge)
    }

    @Test fun pencilUndoRedo() {
        val e = TextureEditor(SkinTools.blank(false), TextureLayout.skin(false))
        e.color = red
        assertTrue(e.apply(10, 10))
        assertEquals(red, e.image[10, 10])
        e.undo(); assertEquals(0xFFBDBDBD.toInt(), e.image[10, 10])
        e.redo(); assertEquals(red, e.image[10, 10])
        assertFalse("unused pixel can't be painted", e.apply(0, 0))
    }

    @Test fun strokeIsOneUndoStep() {
        val e = TextureEditor(SkinTools.blank(false), TextureLayout.skin(false))
        e.color = red
        e.beginStroke(); for (x in 8 until 16) e.apply(x, 9); e.endStroke()
        e.undo()
        assertTrue((8 until 16).all { e.image[it, 9] != red })
        assertFalse(e.canUndo)
    }

    @Test fun mirrorPaintsTheOtherSide() {
        val e = TextureEditor(SkinTools.blank(false), TextureLayout.skin(false))
        e.color = red; e.mirror = true
        e.apply(44, 20)
        assertEquals(red, e.image[44, 20]); assertEquals(red, e.image[39, 52])
    }

    @Test fun layerLimitsPainting() {
        val e = TextureEditor(SkinTools.blank(false), TextureLayout.skin(false))
        e.color = red
        assertFalse("hat is the outer layer", e.apply(40, 8))
        e.layer = Layer.OVERLAY
        assertTrue(e.apply(40, 8)); assertFalse(e.apply(8, 8))
    }

    @Test fun fillStaysInsideOneFace() {
        val e = TextureEditor(SkinTools.blank(false), TextureLayout.skin(false))
        e.color = blue; e.tool = Tool.FILL
        e.apply(10, 10)
        val front = TexRect(8, 8, 8, 8)
        for (y in 0 until 64) for (x in 0 until 64) if ((x to y) in front) assertEquals(blue, e.image[x, y]) else assertTrue("($x,$y)", e.image[x, y] != blue)
        e.undo(); assertEquals(0xFFBDBDBD.toInt(), e.image[10, 10])
    }

    @Test fun eraserAndPicker() {
        val e = TextureEditor(SkinTools.blank(false), TextureLayout.skin(false))
        e.tool = Tool.ERASER; e.apply(10, 10)
        assertEquals(0, e.image[10, 10])
        e.tool = Tool.PICKER; e.apply(11, 10)
        assertEquals(0xFFBDBDBD.toInt(), e.color)
    }

    @Test fun framesLimitEditingWithoutLayout() {
        val e = TextureEditor(PixelImage(16, 48))
        e.frame = TexRect(0, 16, 16, 16)
        e.color = red
        assertFalse(e.apply(3, 3)); assertTrue(e.apply(3, 20))
        e.mirror = true; e.apply(0, 30)
        assertEquals(red, e.image[15, 30])
        e.tool = Tool.FILL; e.color = blue; e.apply(5, 25)
        assertEquals(blue, e.image[8, 17]); assertEquals(0, e.image[8, 10]); assertEquals(red, e.image[3, 20])
    }

    @Test fun legacySkinsUpgradeLikeMinecraft() {
        val old = PixelImage(64, 32)
        old[4, 20] = red // right leg front, column 0
        old[44, 20] = blue // right arm front, column 0
        val up = SkinTools.upgradeLegacy(old)
        assertEquals(64, up.height)
        assertEquals(red, up[23, 52]) // left leg front, mirrored column 3
        assertEquals(blue, up[39, 52]) // left arm front, mirrored column 3
    }

    @Test fun templatesAndRandomizeFillTheBaseLayer() {
        val l = TextureLayout.skin(false)
        for (t in SkinTools.TEMPLATES) {
            val img = SkinTools.template(t, false)
            for (b in l.boxes.filter { !it.overlay }) for (f in Face.entries) { val r = b.rect(f); assertEquals("${t.id} ${b.id}", 255, PixelImage.alpha(img[r.x, r.y])) }
        }
        assertEquals(64, SkinTools.randomize(true).height)
        assertTrue(SkinTools.looksSlim(SkinTools.blank(true)))
        assertFalse(SkinTools.looksSlim(SkinTools.blank(false)))
    }

    @Test fun modelHitFindsTheFaceInFront() {
        val img = SkinTools.blank(false)
        img[20 + 3, 20 + 6] = red // a body front pixel near the middle
        val parts = PlayerModel.parts(slim = false)
        val quads = PlayerModel.project(parts, listOf(img), PlayerModel.View(yaw = 0f, pitch = 0f, showOverlay = false), 400f, 400f)
        assertTrue(quads.isNotEmpty())
        // Front view: no back faces survive culling.
        assertTrue(quads.none { q -> l(parts).box("body").rect(Face.BACK).let { (q.tx to q.ty) in it } })
        val hit = PlayerModel.hit(quads, 200f, 200f + 4 * 10f)
        assertNotNull(hit)
        assertEquals("body", l(parts).texelAt(hit!!.tx, hit.ty)?.box?.id)
        assertEquals(Face.FRONT, l(parts).texelAt(hit.tx, hit.ty)?.face)
    }

    @Test fun transparentOverlayIsHitOnlyWhenPaintingIt() {
        val img = SkinTools.blank(false) // overlay all transparent
        val parts = PlayerModel.parts(slim = false)
        val view = PlayerModel.View(yaw = 0f, pitch = 0f, hitOverlay = true)
        val quads = PlayerModel.project(parts, listOf(img), view, 400f, 400f)
        val o = PlayerModel.hit(quads, 200f, 200f, overlay = true)
        assertNotNull(o); assertTrue(o!!.overlay && o.hidden)
        assertFalse(PlayerModel.hit(quads, 200f, 200f)!!.overlay)
    }

    @Test fun hexRoundTrip() {
        assertEquals(0xFF3C8527.toInt(), PixelImage.parseHex("#3c8527"))
        assertEquals("#3C8527", PixelImage.hex(0xFF3C8527.toInt()))
        assertNull(PixelImage.parseHex("#12345"))
    }

    private fun l(@Suppress("UNUSED_PARAMETER") parts: List<PlayerModel.Part>) = TextureLayout.skin(false)

    @Test fun normalizeAcceptsLegacyAndHdSkins() {
        assertEquals(64, SkinTools.normalize(PixelImage(64, 32))!!.height)
        val hd = PixelImage(128, 128).also { it[2, 2] = 0xFF112233.toInt() }
        val n = SkinTools.normalize(hd)!!
        assertEquals(64, n.width); assertEquals(0xFF112233.toInt(), n[1, 1])
        assertNull(SkinTools.normalize(PixelImage(50, 50)))
    }

    @Test fun capeStylesFillCapeAndElytra() {
        for (st in CapeTools.STYLES) {
            val img = CapeTools.draw(st)
            assertEquals(64, img.width); assertEquals(32, img.height)
            for (b in TextureLayout.CAPE.boxes) for (f in Face.entries) { val r = b.rect(f)
                for (y in 0 until r.h) for (x in 0 until r.w) assertEquals(255, PixelImage.alpha(img[r.x + x, r.y + y])) }
        }
        assertEquals(32, CapeTools.randomize(kotlin.random.Random(3)).height)
    }

    @Test fun capeNormalize() {
        assertNotNull(CapeTools.normalize(PixelImage(64, 32)))
        val hd = PixelImage(128, 64).also { it[4, 2] = 0xFF00FF00.toInt() }
        assertEquals(0xFF00FF00.toInt(), CapeTools.normalize(hd)!![2, 1])
        val old = PixelImage(22, 17).also { it[21, 16] = 0xFFFF0000.toInt() }
        assertEquals(0xFFFF0000.toInt(), CapeTools.normalize(old)!![21, 16])
        assertNull(CapeTools.normalize(PixelImage(64, 64)))
    }
}

class SkinLibraryTest {
    @get:org.junit.Rule val tmp = org.junit.rules.TemporaryFolder()

    @Test fun savesSearchesTagsAndHistory() {
        val lib = SkinLibrary(tmp.newFolder("lib"))
        val a = lib.save(byteArrayOf(1), "Knight", slim = false)
        val b = lib.save(byteArrayOf(2), "Mage", slim = true)
        lib.update(a.id) { it.copy(tags = listOf(" armour ", "red", "red", "")) }
        lib.update(b.id) { it.copy(favorite = true) }
        assertEquals(listOf("Mage", "Knight"), lib.all().map { it.name }) // favourite first
        assertEquals(listOf("armour", "red"), lib.tags())
        assertEquals(listOf("Knight"), lib.search("", tag = "red").map { it.name })
        assertEquals(listOf("Knight"), lib.search("ARM").map { it.name })
        assertEquals(listOf("Mage"), lib.search("", favoritesOnly = true).map { it.name })
        // Replacing keeps the id; history records uses.
        val a2 = lib.save(byteArrayOf(3), "", slim = true, id = a.id)
        assertEquals(a.id, a2.id); assertEquals("Knight", a2.name); assertTrue(a2.slim)
        assertEquals(3, lib.png(a.id)!![0].toInt())
        lib.recordUse(a.id, "Knight", "Steve")
        assertEquals("Steve", lib.history().first().account)
        assertTrue(lib.all().first { it.id == a.id }.lastUsedAt > 0)
        lib.delete(b.id)
        assertNull(lib.png(b.id)); assertEquals(1, lib.all().size)
        // A fresh instance reads the same index.
        assertEquals(1, SkinLibrary(lib.let { tmp.root.resolve("lib") }).all().size)
    }
}
