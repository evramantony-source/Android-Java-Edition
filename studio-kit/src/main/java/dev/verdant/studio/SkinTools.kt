package dev.verdant.studio

import kotlin.random.Random

/** Skin templates, randomizing and old-format conversion. Templates are drawn here: no Mojang art is bundled. */
object SkinTools {
    /** Colours of a generated skin. */
    data class Look(
        val skin: Int, val hair: Int, val eyes: Int, val shirt: Int, val trousers: Int, val shoes: Int,
        val longHair: Boolean = false, val hood: Boolean = false,
    )

    data class Template(val id: String, val name: String, val look: Look?)

    private fun c(v: Long) = v.toInt()

    val TEMPLATES = listOf(
        Template("blank", "Blank", null),
        Template("explorer", "Explorer", Look(c(0xFFE0AC69), c(0xFF4A2F1B), c(0xFF3F51B5), c(0xFF00897B), c(0xFF283593), c(0xFF424242))),
        Template("builder", "Builder", Look(c(0xFFF1C27D), c(0xFF8D5524), c(0xFF2E7D32), c(0xFFEF6C00), c(0xFF5D4037), c(0xFF3E2723))),
        Template("adventurer", "Adventurer", Look(c(0xFFC68642), c(0xFF1B1B1B), c(0xFF6D4C41), c(0xFFAD1457), c(0xFF37474F), c(0xFF212121), longHair = true)),
        Template("night", "Night walker", Look(c(0xFFFFDBAC), c(0xFFE0E0E0), c(0xFF7B1FA2), c(0xFF263238), c(0xFF212121), c(0xFF000000), hood = true)),
        Template("forest", "Forest", Look(c(0xFF8D5524), c(0xFF2B1B0E), c(0xFF388E3C), c(0xFF3C8527), c(0xFF6B4226), c(0xFF3E2723))),
    )

    /** Draws [look] on a 64×64 skin, with a little per-pixel shading so it isn't flat. */
    fun draw(look: Look, slim: Boolean, seed: Int = 1): PixelImage {
        val img = PixelImage(64, 64)
        val l = TextureLayout.skin(slim)
        val rnd = Random(seed)
        fun shade(c: Int) = rnd.nextInt(-10, 11).let { d -> PixelImage.argb(255, (PixelImage.red(c) + d).coerceIn(0, 255), (PixelImage.green(c) + d).coerceIn(0, 255), (PixelImage.blue(c) + d).coerceIn(0, 255)) }
        fun paint(box: String, colourAt: (Face, Int, Int, TexRect) -> Int?) {
            val b = l.box(box)
            for (f in Face.entries) { val r = b.rect(f); for (y in 0 until r.h) for (x in 0 until r.w) colourAt(f, x, y, r)?.let { img[r.x + x, r.y + y] = shade(it) } }
        }
        paint("head") { f, x, y, r ->
            when (f) {
                Face.TOP, Face.BACK -> look.hair
                Face.BOTTOM -> look.skin
                Face.FRONT -> when {
                    y < 2 || (look.longHair && (x == 0 || x == r.w - 1)) -> look.hair
                    y == 4 && (x == 1 || x == 6) -> 0xFFFFFFFF.toInt()
                    y == 4 && (x == 2 || x == 5) -> look.eyes
                    y == 6 && x in 3..4 -> darker(look.skin)
                    else -> look.skin
                }
                else -> if (y < 3 || (look.longHair && y < 7)) look.hair else look.skin
            }
        }
        if (look.hood) paint("hat") { f, _, y, _ -> if (f == Face.FRONT && y > 1) null else if (f == Face.BOTTOM) null else look.shirt }
        paint("body") { f, _, y, _ -> if (f != Face.TOP && f != Face.BOTTOM && y == 11) darker(look.trousers) else look.shirt }
        for (arm in listOf("rightArm", "leftArm")) paint(arm) { f, _, y, _ ->
            when (f) { Face.TOP -> look.shirt; Face.BOTTOM -> look.skin; else -> if (y < 4) look.shirt else look.skin }
        }
        for (leg in listOf("rightLeg", "leftLeg")) paint(leg) { f, _, y, _ ->
            when (f) { Face.TOP -> look.trousers; Face.BOTTOM -> look.shoes; else -> if (y >= 10) look.shoes else look.trousers }
        }
        return img
    }

    /** A plain starting base: every base-layer pixel one neutral colour, overlay empty. */
    fun blank(slim: Boolean, colour: Int = 0xFFBDBDBD.toInt()): PixelImage {
        val img = PixelImage(64, 64)
        val l = TextureLayout.skin(slim)
        for (b in l.boxes.filter { !it.overlay }) for (f in Face.entries) { val r = b.rect(f); for (y in 0 until r.h) for (x in 0 until r.w) img[r.x + x, r.y + y] = colour }
        return img
    }

    fun template(t: Template, slim: Boolean) = t.look?.let { draw(it, slim) } ?: blank(slim)

    /** A random look, for quick ideas. */
    fun randomize(slim: Boolean, random: Random = Random.Default): PixelImage {
        val skins = TextureEditor.PALETTE.take(6)
        val hair = listOf(0xFF2B1B0E, 0xFF4A2F1B, 0xFF8D5524, 0xFFE6BE8A, 0xFF1B1B1B, 0xFFB71C1C, 0xFFE0E0E0, 0xFF6A1B9A).map { it.toInt() }
        val bright = TextureEditor.PALETTE.drop(11).take(12)
        val dark = listOf(0xFF283593, 0xFF37474F, 0xFF5D4037, 0xFF212121, 0xFF1B5E20, 0xFF4E342E).map { it.toInt() }
        val look = Look(skins.random(random), hair.random(random), bright.random(random), bright.random(random), dark.random(random), dark.random(random),
            longHair = random.nextBoolean(), hood = random.nextInt(4) == 0)
        return draw(look, slim, random.nextInt())
    }

    /**
     * Converts an old 64×32 skin to 64×64 as Minecraft does: the left arm and leg copy the right
     * ones, mirrored, and the new overlay areas stay empty.
     */
    fun upgradeLegacy(old: PixelImage): PixelImage {
        if (old.height == 64) return old
        require(old.width == 64 && old.height == 32) { "Expected a 64×32 skin" }
        val img = PixelImage(64, 64)
        img.blit(old, 0, 0, 0, 0, 64, 32)
        val l = TextureLayout.skin(false)
        for (src in listOf("rightLeg", "rightArm")) {
            val b = l.box(src)
            for (f in Face.entries) { val r = b.rect(f); for (y in 0 until r.h) for (x in 0 until r.w) {
                val m = l.mirror(Texel(b, f, x, y)); img[m.x, m.y] = old[r.x + x, r.y + y]
            } }
        }
        return img
    }

    /** 64×64 as is, 64×32 upgraded, square HD skins (128, 256…) scaled down; else null. */
    fun normalize(img: PixelImage): PixelImage? = when {
        img.width == 64 && img.height == 64 -> img
        img.width == 64 && img.height == 32 -> upgradeLegacy(img)
        img.width > 64 && img.width % 64 == 0 && (img.height == img.width || img.height * 2 == img.width) -> {
            val f = img.width / 64
            val small = PixelImage(64, img.height / f)
            for (y in 0 until small.height) for (x in 0 until 64) small[x, y] = img[x * f, y * f]
            if (small.height == 32) upgradeLegacy(small) else small
        }
        else -> null
    }

    /** Guesses whether a skin was drawn for slim arms: the 4th column of the right arm is empty. */
    fun looksSlim(img: PixelImage): Boolean = img.height == 64 && (16 until 20).all { y -> PixelImage.alpha(img[50, y]) == 0 && PixelImage.alpha(img[51, y]) == 0 }

    private fun darker(c: Int) = PixelImage.argb(255, PixelImage.red(c) * 3 / 4, PixelImage.green(c) * 3 / 4, PixelImage.blue(c) * 3 / 4)
}
