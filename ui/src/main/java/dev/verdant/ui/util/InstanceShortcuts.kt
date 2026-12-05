package dev.verdant.ui.util

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import dev.verdant.core.model.Instance
import dev.verdant.ui.components.color

/**
 * Home-screen shortcuts for instances (enhancement 7). A pinned shortcut, or one of the
 * launcher's long-press shortcuts (the most recently played instances), opens the instance and
 * starts it with the selected account.
 */
object InstanceShortcuts {
    const val ACTION_LAUNCH = "dev.verdant.launcher.action.LAUNCH_INSTANCE"
    const val EXTRA_INSTANCE = "dev.verdant.launcher.extra.INSTANCE_ID"
    private const val DYNAMIC_COUNT = 4

    fun id(instanceId: String) = "instance:$instanceId"

    /**
     * The instance id a shortcut intent asks to launch, or null. The activity is exported, so any
     * app can send this: only plain folder names are accepted, never a path.
     */
    fun instanceFrom(intent: Intent?): String? =
        intent?.takeIf { it.action == ACTION_LAUNCH }?.getStringExtra(EXTRA_INSTANCE)?.takeIf(::validId)

    fun validId(id: String) = id.length in 1..80 && !id.startsWith('.') && id.all { it.isLetterOrDigit() && it.code < 128 || it in "._-" }

    fun pinSupported(context: Context) = ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    /** Asks the home screen to pin a shortcut; false when it can't. */
    fun pin(context: Context, instance: Instance): Boolean {
        if (!pinSupported(context)) return false
        return ShortcutManagerCompat.requestPinShortcut(context, info(context, instance, 0), null)
    }

    /**
     * Keeps the long-press shortcuts on the last played (pinned first) instances, refreshes
     * names and icons of pinned ones, and disables pinned shortcuts of deleted instances.
     */
    fun sync(context: Context, instances: List<Instance>, disabledMessage: String) {
        runCatching {
            val recent = instances.filter { it.lastPlayed > 0 || it.pinned }
                .sortedWith(compareByDescending<Instance> { it.pinned }.thenByDescending { it.lastPlayed })
                .take(DYNAMIC_COUNT.coerceAtMost(ShortcutManagerCompat.getMaxShortcutCountPerActivity(context)))
            ShortcutManagerCompat.setDynamicShortcuts(context, recent.mapIndexed { i, inst -> info(context, inst, i) })
            val pinned = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
            val byId = instances.associateBy { id(it.id) }
            val live = pinned.mapNotNull { s -> byId[s.id]?.let { info(context, it, 0) } }
            if (live.isNotEmpty()) ShortcutManagerCompat.updateShortcuts(context, live)
            val gone = pinned.map { it.id }.filter { it !in byId }
            if (gone.isNotEmpty()) ShortcutManagerCompat.disableShortcuts(context, gone, disabledMessage)
            val back = pinned.filter { !it.isEnabled && it.id in byId }.map { it.id }
            if (back.isNotEmpty()) ShortcutManagerCompat.enableShortcuts(context, back.mapNotNull { byId[it]?.let { inst -> info(context, inst, 0) } })
        }
    }

    fun launchIntent(context: Context, instanceId: String): Intent {
        // The app's own launcher activity, without naming its class here.
        val main = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component
        return Intent(ACTION_LAUNCH).apply {
            if (main != null) component = main else setPackage(context.packageName)
            putExtra(EXTRA_INSTANCE, instanceId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
    }

    private fun info(context: Context, instance: Instance, rank: Int) =
        ShortcutInfoCompat.Builder(context, id(instance.id))
            .setShortLabel(instance.name.take(24).ifBlank { instance.mcVersion })
            .setLongLabel(listOf(instance.name, instance.mcVersion).filter { it.isNotBlank() }.distinct().joinToString(" · ").take(40))
            .setIcon(IconCompat.createWithAdaptiveBitmap(iconBitmap(instance)))
            .setIntent(launchIntent(context, instance.id))
            .setRank(rank)
            .build()

    /**
     * A 108-unit adaptive icon: the instance's own picture, or its first letter on the loader's
     * colour, inside the 72-unit safe zone.
     */
    fun iconBitmap(instance: Instance, size: Int = 216): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val color = instance.loader.color().toArgb()
        c.drawColor(0xFF1B1D21.toInt())
        val safe = size * 72f / 108f
        val inset = (size - safe) / 2f
        val inner = RectF(inset, inset, size - inset, size - inset)
        val picture = instance.iconPath?.let { p -> runCatching { BitmapFactory.decodeFile(p) }.getOrNull() }
        if (picture != null) {
            c.drawBitmap(picture, Rect(0, 0, picture.width, picture.height), inner, Paint(Paint.FILTER_BITMAP_FLAG))
        } else {
            c.drawRoundRect(inner, safe / 4, safe / 4, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = (color and 0x00FFFFFF) or 0x55000000 })
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color; textSize = safe * 0.55f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
            }
            val letter = instance.name.trim().take(1).uppercase().ifEmpty { "?" }
            c.drawText(letter, size / 2f, size / 2f - (text.descent() + text.ascent()) / 2, text)
        }
        return bmp
    }
}
