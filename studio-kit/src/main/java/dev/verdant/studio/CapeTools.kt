package dev.verdant.studio

import kotlin.random.Random

/** Starting points for the cape editor, drawn in code (nothing of Mojang's is bundled). */
object CapeTools {
    enum class Pattern { SOLID, BORDER, STRIPES, CHEVRON, CROSS, GRADIENT }

    data class Style(val id: String, val name: String, val base: Int, val accent: Int, val pattern: Pattern)

    private fun c(v: Long) = v.toInt()

    val STYLES = listOf(
        Style("blank", "Blank", c(0xFFBDBDBD), c(0xFFBDBDBD), Pattern.SOLID),
        Style("verdant", "Verdant", c(0xFF1B5E20), c(0xFF66BB6A), Pattern.BORDER),
        Style("royal", "Royal", c(0xFF283593), c(0xFFFFC107), Pattern.CROSS),
        Style("ember", "Ember", c(0xFF3E2723), c(0xFFFF7043), Pattern.CHEVRON),
        Style("ocean", "Ocean", c(0xFF0D47A1), c(0xFF4FC3F7), Pattern.GRADIENT),
        Style("candy", "Candy", c(0xFFF8BBD0), c(0xFFFFFFFF), Pattern.STRIPES),
    )

    /** Draws [style] on the cape and the elytra wing, with a little shading so it isn't flat. */
    fun draw(style: Style, seed: Int = 1): PixelImage {
        val img = PixelImage(64, 32)
        val rnd = Random(seed)
        fun shade(c: Int) = rnd.nextInt(-8, 9).let { d -> PixelImage.argb(255, (PixelImage.red(c) + d).coerceIn(0, 255), (PixelImage.green(c) + d).coerceIn(0, 255), (PixelImage.blue(c) + d).coerceIn(0, 255)) }
        for (b in TextureLayout.CAPE.boxes) for (f in Face.entries) {
            val r = b.rect(f)
            val patterned = f == Face.FRONT || f == Face.BACK
            for (y in 0 until r.h) for (x in 0 until r.w) {
                val col = if (patterned && onPattern(style.pattern, x, y, r.w, r.h)) style.accent
                    else if (style.pattern == Pattern.GRADIENT && patterned) mix(style.base, style.accent, y / (r.h - 1f).coerceAtLeast(1f))
                    else style.base
                img[r.x + x, r.y + y] = shade(col)
            }
        }
        return img
    }

    private fun onPattern(p: Pattern, x: Int, y: Int, w: Int, h: Int): Boolean = when (p) {
        Pattern.SOLID, Pattern.GRADIENT -> false
        Pattern.BORDER -> x == 0 || y == 0 || x == w - 1 || y == h - 1
        Pattern.STRIPES -> (y / 2) % 2 == 1
        Pattern.CHEVRON -> { val mid = (w - 1) / 2f; val d = kotlin.math.abs(x - mid); ((y - d).toInt() % 5 + 5) % 5 < 2 }
        Pattern.CROSS -> x == w / 2 || x == (w - 1) / 2 || y == h / 3
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(f: (Int) -> Int) = (f(a) + (f(b) - f(a)) * t).toInt().coerceIn(0, 255)
        return PixelImage.argb(255, ch(PixelImage::red), ch(PixelImage::green), ch(PixelImage::blue))
    }

    /** A new random cape each time. */
    fun randomize(random: Random = Random.Default): PixelImage {
        fun colour() = PixelImage.argb(255, random.nextInt(256), random.nextInt(256), random.nextInt(256))
        return draw(Style("random", "Random", colour(), colour(), Pattern.entries[random.nextInt(Pattern.entries.size)]), random.nextInt())
    }

    /** 64×32 as is; HD multiples (128×64, …) scaled down; the old 22×17 layout placed in a 64×32 image; else null. */
    fun normalize(img: PixelImage): PixelImage? = when {
        img.width == 64 && img.height == 32 -> img
        img.width > 64 && img.width % 64 == 0 && img.height * 2 == img.width -> {
            val f = img.width / 64
            PixelImage(64, 32).also { s -> for (y in 0 until 32) for (x in 0 until 64) s[x, y] = img[x * f, y * f] }
        }
        img.width == 22 && img.height == 17 -> PixelImage(64, 32).also { it.blit(img, 0, 0, 0, 0, 22, 17) }
        else -> null
    }
}
