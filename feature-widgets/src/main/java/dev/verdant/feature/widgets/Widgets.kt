package dev.verdant.feature.widgets

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import dev.verdant.core.model.Instance
import dev.verdant.studio.PlayerModel
import dev.verdant.studio.Png
import dev.verdant.studio.renderModel
import dev.verdant.ui.util.InstanceShortcuts

private fun openApp(context: Context): Action? =
    context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { actionStartActivity(it) }

private fun launch(context: Context, inst: Instance): Action = actionStartActivity(InstanceShortcuts.launchIntent(context, inst.id))

@Composable
private fun Frame(onClick: Action?, content: @Composable () -> Unit) {
    val m = GlanceModifier.fillMaxSize().background(GlanceTheme.colors.widgetBackground).cornerRadius(20.dp).padding(12.dp)
    Column(if (onClick != null) m.clickable(onClick) else m, verticalAlignment = Alignment.CenterVertically) { content() }
}

@Composable
private fun Title(text: String) = Text(text, style = TextStyle(color = GlanceTheme.colors.primary, fontSize = 12.sp, fontWeight = FontWeight.Medium))

@Composable
private fun Big(text: String) = Text(text, maxLines = 1, style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 18.sp, fontWeight = FontWeight.Bold))

@Composable
private fun Small(text: String) = Text(text, maxLines = 2, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp))

@Composable
private fun Off(context: Context) = Frame(openApp(context)) { Small(context.getString(R.string.widgets_off)) }

@Composable
private fun PlayChip(text: String) {
    Row(GlanceModifier.background(GlanceTheme.colors.primary).cornerRadius(14.dp).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text("▶  $text", style = TextStyle(color = GlanceTheme.colors.onPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium))
    }
}

/** "Continue playing": the instance played last, one tap to start it. */
class ContinueWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val on = HomeWidgets.enabled(context)
        val inst = if (on) runCatching { HomeWidgets.lastPlayed(HomeWidgets.deps(context).instances().reload()) }.getOrNull() else null
        provideContent {
            GlanceTheme {
                val c = LocalContext.current
                when {
                    !on -> Off(c)
                    inst == null -> Frame(openApp(c)) { Title(c.getString(R.string.widgets_continue)); Small(c.getString(R.string.widgets_nothing_yet)) }
                    else -> Frame(launch(c, inst)) {
                        Title(c.getString(R.string.widgets_continue))
                        Big(inst.name)
                        Small(listOf(inst.mcVersion, inst.loader.display).joinToString(" · "))
                        Spacer(GlanceModifier.height(8.dp))
                        PlayChip(c.getString(R.string.widgets_play))
                    }
                }
            }
        }
    }
}

/** Quick launch: pinned instances (or the most played), each one tap to start. */
class FavoritesWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val on = HomeWidgets.enabled(context)
        val list = if (on) runCatching { HomeWidgets.favorites(HomeWidgets.deps(context).instances().reload()) }.getOrDefault(emptyList()) else emptyList()
        provideContent {
            GlanceTheme {
                val c = LocalContext.current
                if (!on) Off(c) else Frame(if (list.isEmpty()) openApp(c) else null) {
                    Title(c.getString(R.string.widgets_favorites))
                    if (list.isEmpty()) Small(c.getString(R.string.widgets_pin_hint))
                    list.forEach { inst ->
                        Spacer(GlanceModifier.height(6.dp))
                        Row(GlanceModifier.fillMaxWidth().background(GlanceTheme.colors.secondaryContainer).cornerRadius(12.dp).padding(horizontal = 10.dp, vertical = 6.dp).clickable(launch(c, inst)),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("▶", style = TextStyle(color = GlanceTheme.colors.onSecondaryContainer, fontSize = 13.sp))
                            Spacer(GlanceModifier.size(8.dp))
                            Column {
                                Text(inst.name, maxLines = 1, style = TextStyle(color = GlanceTheme.colors.onSecondaryContainer, fontSize = 14.sp, fontWeight = FontWeight.Medium))
                                Text(inst.mcVersion, maxLines = 1, style = TextStyle(color = GlanceTheme.colors.onSecondaryContainer, fontSize = 11.sp))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A random skin from the library, a new one each day; tap to open it in Skin Studio. */
class SkinWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val on = HomeWidgets.enabled(context)
        var name: String? = null; var skinId: String? = null; var picture: Bitmap? = null
        if (on) runCatching {
            val lib = HomeWidgets.library(context)
            val day = System.currentTimeMillis() / 86_400_000L
            HomeWidgets.skinOfTheDay(lib.all(), day)?.let { e ->
                val img = lib.png(e.id)?.let(Png::decode)
                if (img != null) {
                    picture = renderModel(PlayerModel.parts(e.slim), listOf(img), 180, 270, PlayerModel.View(yaw = 25f, pitch = 8f))
                    name = e.name; skinId = e.id
                }
            }
        }
        provideContent {
            GlanceTheme {
                val c = LocalContext.current
                val bmp = picture; val sid = skinId
                when {
                    !on -> Off(c)
                    bmp == null || sid == null -> Frame(openApp(c)) { Title(c.getString(R.string.widgets_skin)); Small(c.getString(R.string.widgets_no_skins)) }
                    else -> Column(
                        GlanceModifier.fillMaxSize().background(GlanceTheme.colors.widgetBackground).cornerRadius(20.dp).padding(8.dp)
                            .clickable(actionStartActivity(HomeWidgets.skinIntent(c, sid))),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Title(c.getString(R.string.widgets_skin))
                        Image(ImageProvider(bmp), name ?: "", GlanceModifier.defaultWeight().fillMaxWidth())
                        Text(name ?: "", maxLines = 1, style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium))
                    }
                }
            }
        }
    }
}

class ContinueReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = ContinueWidget() }
class FavoritesReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = FavoritesWidget() }
class SkinReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = SkinWidget() }

