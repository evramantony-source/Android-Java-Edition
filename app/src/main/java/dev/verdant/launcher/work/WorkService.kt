package dev.verdant.launcher.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.verdant.core.launch.LaunchController
import dev.verdant.core.launch.LaunchState
import dev.verdant.core.tasks.TaskQueue
import dev.verdant.launcher.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Foreground service that runs while the launcher downloads or installs something (preparing a
 * game, Browse installs, modpack imports). Without it Android 14 freezes the app's process as soon
 * as you switch to another app, and a first download of 5,000 files would stop halfway.
 */
class WorkService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.work_running), NotificationManager.IMPORTANCE_LOW))
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.work_running))
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(packageManager.getLaunchIntentForPackage(packageName)?.let {
                android.app.PendingIntent.getActivity(this, 0, it, android.app.PendingIntent.FLAG_IMMUTABLE)
            })
            .build()
        runCatching {
            ServiceCompat.startForeground(this, ID, n, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        }.onFailure { stopSelf() }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "work"
        private const val ID = 2

        /** Starts the service while a launch is being prepared or a task runs, and stops it after. */
        fun follow(context: Context, scope: CoroutineScope, launcher: LaunchController, tasks: TaskQueue) {
            scope.launch {
                combine(launcher.state, tasks.tasks) { s, t -> s is LaunchState.Working || t.any { it.active } }
                    .distinctUntilChanged()
                    .collect { busy ->
                        val intent = Intent(context, WorkService::class.java)
                        if (busy) runCatching { ContextCompat.startForegroundService(context, intent) }
                        else context.stopService(intent)
                    }
            }
        }
    }
}
