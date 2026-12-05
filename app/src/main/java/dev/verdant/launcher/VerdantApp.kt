package dev.verdant.launcher

import android.app.Application
import android.os.Build
import android.util.Log
import com.movtery.zalithlauncher.utils.logging.Logger
import dagger.hilt.android.HiltAndroidApp
import dev.verdant.core.log.LauncherLog
import dev.verdant.core.net.Http
import dev.verdant.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@HiltAndroidApp
class VerdantApp : Application() {
    @Inject lateinit var launcherLog: dagger.Lazy<LauncherLog>
    @Inject lateinit var settings: dagger.Lazy<SettingsRepository>
    @Inject lateinit var compat: dagger.Lazy<dev.verdant.core.compat.CompatStore>
    @Inject lateinit var launcher: dagger.Lazy<dev.verdant.core.launch.LaunchController>
    @Inject lateinit var tasks: dagger.Lazy<dev.verdant.core.tasks.TaskQueue>

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        Http.userAgent = "${BuildConfig.APP_IDENTIFIER}/${BuildConfig.VERSION_NAME}"
        // The game process (":game") writes its own logs into the instance folder.
        if (isMainProcess()) {
            startLauncherLog()
            // Fetch the newest compat/overrides.json; the cached or built-in copy is used meanwhile.
            scope.launch { compat.get().refresh() }
            dev.verdant.launcher.work.WorkService.follow(this, scope, launcher.get(), tasks.get())
        }
    }

    private fun startLauncherLog() = scope.launch {
        val log = launcherLog.get()
        if (!log.open()) return@launch
        Logger.sink = { level, tag, msg, t -> log.write(levelChar(level), tag, msg, t) }
        dev.verdant.core.install.ParseWarnings.listener = { msg -> log.write('W', "VersionJson", msg) }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            log.write('E', "Crash", "Uncaught exception on ${thread.name}", e)
            log.close()
            previous?.uncaughtException(thread, e)
        }
        log.write('I', "Launcher", "${BuildConfig.APP_NAME} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) on ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ABIs ${Build.SUPPORTED_ABIS.joinToString()}")
        val days = runCatching { settings.get().current().launcherLogRetentionDays }.getOrDefault(7)
        val removed = log.prune(days)
        if (removed > 0) log.write('I', "Launcher", "Deleted $removed launcher log(s) older than $days days")
    }

    private fun isMainProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) getProcessName()
        else runCatching { File("/proc/self/cmdline").readText().trimEnd('\u0000') }.getOrNull()
        return name == null || name == packageName
    }

    private fun levelChar(level: Int) = when (level) { Log.ERROR -> 'E'; Log.WARN -> 'W'; Log.INFO -> 'I'; Log.DEBUG -> 'D'; else -> 'V' }
}
