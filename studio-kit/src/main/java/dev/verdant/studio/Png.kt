package dev.verdant.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

/** PNG ⇄ [PixelImage]. Pixels stay un-premultiplied, so colours under transparent pixels survive. */
object Png {
    fun decode(bytes: ByteArray): PixelImage? {
        val opts = BitmapFactory.Options().apply { inPremultiplied = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        return try {
            val img = PixelImage(bmp.width, bmp.height)
            bmp.getPixels(img.pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            img
        } finally { bmp.recycle() }
    }

    fun encode(img: PixelImage): ByteArray {
        val bmp = toBitmap(img)
        return try { ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() } finally { bmp.recycle() }
    }

    fun toBitmap(img: PixelImage): Bitmap = Bitmap.createBitmap(img.width, img.height, Bitmap.Config.ARGB_8888).apply {
        isPremultiplied = false
        setPixels(img.pixels, 0, img.width, 0, 0, img.width, img.height)
        isPremultiplied = true
    }
}
