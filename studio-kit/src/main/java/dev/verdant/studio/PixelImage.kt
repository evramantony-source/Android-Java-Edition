package dev.verdant.studio

/**
 * An ARGB image held as an [IntArray]: the texture being edited. Plain Kotlin, so every editing
 * operation is unit-tested on the JVM; conversion to and from PNG lives in [Png].
 */
class PixelImage(val width: Int, val height: Int, val pixels: IntArray = IntArray(width * height)) {
    init { require(pixels.size == width * height) { "pixels must hold width × height values" } }

    operator fun get(x: Int, y: Int): Int = pixels[y * width + x]
    operator fun set(x: Int, y: Int, argb: Int) { pixels[y * width + x] = argb }
    fun inside(x: Int, y: Int) = x in 0 until width && y in 0 until height
    fun copy() = PixelImage(width, height, pixels.copyOf())

    /** Copies [w]×[h] pixels from ([sx],[sy]) of [src] to ([dx],[dy]) here, optionally mirrored left-right. */
    fun blit(src: PixelImage, sx: Int, sy: Int, dx: Int, dy: Int, w: Int, h: Int, flipX: Boolean = false) {
        for (y in 0 until h) for (x in 0 until w) {
            val fx = if (flipX) w - 1 - x else x
            if (src.inside(sx + fx, sy + y) && inside(dx + x, dy + y)) this[dx + x, dy + y] = src[sx + fx, sy + y]
        }
    }

    override fun equals(other: Any?) = other is PixelImage && other.width == width && other.height == height && other.pixels.contentEquals(pixels)
    override fun hashCode() = 31 * (31 * width + height) + pixels.contentHashCode()

    companion object {
        const val TRANSPARENT = 0
        fun alpha(argb: Int) = argb ushr 24
        fun argb(a: Int, r: Int, g: Int, b: Int) = (a and 255 shl 24) or (r and 255 shl 16) or (g and 255 shl 8) or (b and 255)
        fun red(c: Int) = c shr 16 and 255
        fun green(c: Int) = c shr 8 and 255
        fun blue(c: Int) = c and 255
        fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)
        fun parseHex(s: String): Int? = s.trim().removePrefix("#").takeIf { it.length == 6 && it.all { ch -> ch.isDigit() || ch.lowercaseChar() in 'a'..'f' } }
            ?.toLong(16)?.toInt()?.let { it or (0xFF shl 24) }
    }
}
