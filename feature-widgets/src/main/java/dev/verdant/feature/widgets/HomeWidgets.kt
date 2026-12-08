package dev.verdant.feature.widgets

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.updateAll
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.verdant.core.model.Instance
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.core.settings.Feature
import dev.verdant.core.settings.SettingsRepository
import dev.verdant.studio.SkinLibrary
import java.io.File

/** What the widgets read, from the app's own singletons (widgets have no view model). */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetDeps {
    fun paths(): LauncherPaths
    fun instances(): InstanceRepository
    fun settings(): SettingsRepository
}

object HomeWidgets {
    /** Opens a skin in Skin Studio (the skin-of-the-day widget). */
    const val ACTION_OPEN_SKIN = "dev.verdant.launcher.action.OPEN_SKIN"
    const val EXTRA_SKIN = "dev.verdant.launcher.extra.SKIN"

    fun deps(context: Context): WidgetDeps = EntryPointAccessors.fromApplication(context.applicationContext, WidgetDeps::class.java)

    suspend fun enabled(context: Context): Boolean =
        runCatching { Feature.enabled(deps(context).settings().current(), Feature.WIDGETS) }.getOrDefault(true)

    fun library(context: Context) = SkinLibrary(File(deps(context).paths().skins, "library"))

    fun skinIntent(context: Context, skinId: String): Intent {
        val main = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component
        return Intent(ACTION_OPEN_SKIN).apply {
            if (main != null) component = main else setPackage(context.packageName)
            putExtra(EXTRA_SKIN, skinId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
    }

    fun skinFrom(intent: Intent?): String? =
        intent?.takeIf { it.action == ACTION_OPEN_SKIN }?.getStringExtra(EXTRA_SKIN)?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) }

    /** The instance "Continue playing" offers: the one played last. */
    fun lastPlayed(instances: List<Instance>): Instance? = instances.filter { it.lastPlayed > 0 }.maxByOrNull { it.lastPlayed }

    /** Up to three favourites: pinned instances (last played first), else the most played. */
    fun favorites(instances: List<Instance>, count: Int = 3): List<Instance> {
        val pinned = instances.filter { it.pinned }.sortedByDescending { it.lastPlayed }
        return (pinned.ifEmpty { instances.filter { it.playTimeMs > 0 }.sortedByDescending { it.playTimeMs } }).take(count)
    }

    /** The same skin all day, a different one the next day (favourites count twice). */
    fun skinOfTheDay(skins: List<SkinLibrary.Entry>, day: Long): SkinLibrary.Entry? {
        if (skins.isEmpty()) return null
        val pool = skins.sortedBy { it.id }.flatMap { if (it.favorite) listOf(it, it) else listOf(it) }
        val h = (day * 2654435761L) xor (day ushr 7)
        return pool[Math.floorMod(h, pool.size.toLong()).toInt()]
    }

    /** Redraws every widget (after a launch, a pin change or a feature toggle). Never throws. */
    suspend fun updateAll(context: Context) {
        runCatching { ContinueWidget().updateAll(context) }
        runCatching { FavoritesWidget().updateAll(context) }
        runCatching { SkinWidget().updateAll(context) }
    }

    val receivers: List<Class<out GlanceAppWidgetReceiver>> = listOf(ContinueReceiver::class.java, FavoritesReceiver::class.java, SkinReceiver::class.java)

    /** Asks the home screen to add a widget, where the launcher supports it (Android 8+). */
    fun requestPin(context: Context, receiver: Class<out GlanceAppWidgetReceiver>): Boolean {
        val m = context.getSystemService(AppWidgetManager::class.java) ?: return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !m.isRequestPinAppWidgetSupported) return false
        return m.requestPinAppWidget(ComponentName(context, receiver), null, null)
    }
}
