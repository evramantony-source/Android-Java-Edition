/*
 * After Zalith Launcher 2 game/download/jvm_server/JvmService.kt (GPL-3.0).
 * This file is part of Verdant Launcher and is licensed under GPL-3.0-or-later.
 */
package dev.verdant.engine.jvm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.serialization.json.Json

/**
 * Runs one [JvmJobSpec] in the `:jvm` process, then ends the process: a JVM can't be unloaded,
 * so every job gets a fresh process. Foreground so Android doesn't stop it if the user switches apps.
 */
class JvmService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val spec = intent?.getStringExtra(EXTRA_JOB)?.let { runCatching { Json.decodeFromString(JvmJobSpec.serializer(), it) }.getOrNull() }
        if (spec == null) { stopSelf(); return START_NOT_STICKY }
        val title = intent.getStringExtra(EXTRA_TITLE) ?: "Installing"
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW))
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setProgress(0, 0, true)
            .setOngoing(true)
            .build()
        runCatching { ServiceCompat.startForeground(this, 2, n, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0) }
        if (started) return START_NOT_STICKY
        started = true
        Thread({
            val jvm = HeadlessJvm(applicationContext, spec)
            val code = try { jvm.run() } catch (t: Throwable) {
                Logger.error(TAG, "Headless JVM failed", t)
                -1
            }
            jvm.writeResult(code)
            Process.killProcess(Process.myPid())
        }, "Headless-JVM").start()
        return START_NOT_STICKY
    }

    companion object {
        const val EXTRA_JOB = "job"
        const val EXTRA_TITLE = "title"
        private const val CHANNEL = "jvm"
        private const val TAG = "JvmService"
        @Volatile private var started = false
    }
}
