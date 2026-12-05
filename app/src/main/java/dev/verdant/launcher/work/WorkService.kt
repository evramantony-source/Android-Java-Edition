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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Foreground service that runs while the launcher downloads or installs something (preparing a
 * game, Browse installs, modpack imports). Without it Android 14 freezes the app's process as soon
 * as you switch to another app, and a first download of 5,000 files would stop halfway.
 *
 * The service always enters the foreground first and then stops itself when the work is over.
 * Stopping it from outside before it reached the foreground (work that ends within milliseconds,
 * such as a launch that stops at the pre-launch checks) makes Android kill the app (D-087).
 */
class WorkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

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
        val started = runCatching {
            ServiceCompat.startForeground(this, ID, n, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        }.isSuccess
        if (!started) { stopSelf(startId); return START_NOT_STICKY }
        lastStartId = startId
        if (watcher?.isActive != true) watcher = scope.launch {
            busy.first { !it }
            // Only stops when no newer start is waiting; a newer one starts a new watcher.
            if (stopSelfResult(lastStartId)) ServiceCompat.stopForeground(this@WorkService, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "work"
        private const val ID = 2
        private val busy = MutableStateFlow(false)

        /**
         * Starts the service while a launch is being prepared or a task runs. The service stops
         * itself when [busy] turns false; it is never stopped from here.
         */
        fun follow(context: Context, scope: CoroutineScope, launcher: LaunchController, tasks: TaskQueue) {
            scope.launch {
                combine(launcher.state, tasks.tasks) { s, t -> s is LaunchState.Working || t.any { it.active } }
                    .distinctUntilChanged()
                    .collect { now ->
                        busy.value = now
                        if (now) runCatching { ContextCompat.startForegroundService(context, Intent(context, WorkService::class.java)) }
                    }
            }
        }
    }
}
