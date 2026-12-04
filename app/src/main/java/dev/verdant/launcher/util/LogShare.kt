package dev.verdant.launcher.util

import android.content.Context
import dev.verdant.ui.util.Share
import java.io.File

/** Shares an instance's game logs through the system share sheet (works on Android 11+ without adb). */
object LogShare {
    fun share(context: Context, gameDir: File) =
        Share.files(context, Share.gameLogs(gameDir), "Verdant Launcher logs (${gameDir.name})", "No logs yet in ${gameDir.name}")
}
