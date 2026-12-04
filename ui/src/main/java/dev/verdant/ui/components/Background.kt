package dev.verdant.ui.components

import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The launcher's optional background image, decoded off the main thread and scaled down to
 * about the screen size so a large photo doesn't cost hundreds of MB.
 */
@Composable
fun BackgroundImage(path: String, opacityPercent: Int, blurDp: Int, modifier: Modifier = Modifier) {
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    val maxPx = with(density) { maxOf(config.screenWidthDp, config.screenHeightDp).dp.roundToPx() }
    val image by produceState<ImageBitmap?>(null, path, maxPx) {
        value = withContext(Dispatchers.IO) { decodeSampled(path, maxPx) }
    }
    val bitmap = image ?: return
    var m = modifier.fillMaxSize()
    if (blurDp > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) m = m.blur(blurDp.dp)
    Image(bitmap, contentDescription = null, modifier = m, contentScale = ContentScale.Crop, alpha = opacityPercent.coerceIn(0, 100) / 100f)
}

private fun decodeSampled(path: String, maxPx: Int): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}.getOrNull()
