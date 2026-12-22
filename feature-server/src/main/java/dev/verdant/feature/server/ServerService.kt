package dev.verdant.feature.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dev.verdant.engine.jvm.HeadlessJvm
import dev.verdant.engine.jvm.JvmJobSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.NetworkInterface

/** What the `:server` process runs, written by [ServerManager] (also to `running.json` so the app can reattach). */
@Serializable
data class ServerRun(
    val instanceId: String,
    val name: String,
    val job: JvmJobSpec,
    val port: Int,
    val rconPassword: String,
    val motd: String,
    val startedAt: Long,
)

/**
 * The Minecraft server, in its own `:server` process (a JVM can't be unloaded, so the process
 * ends with the server). Foreground with a notification while it runs; the notification's Stop
 * asks the server to save and stop through RCON. It is only ended by force when it never answers
 * (30 s) or is still saving after 3 minutes, so a big world isn't cut off mid-save.
 * Also sends the LAN announcement once the server is ready, so it shows in friends' Multiplayer list.
 */
class ServerService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            run?.let { r -> Thread({ stopGracefully(r) }, "Server-stop").start() } ?: stopSelf()
            return START_NOT_STICKY
        }
        val r = intent?.getStringExtra(EXTRA_RUN)?.let { runCatching { Json.decodeFromString(ServerRun.serializer(), it) }.getOrNull() }
        if (r == null || run != null) { if (run == null) stopSelf(); return START_NOT_STICKY }
        run = r
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.sv_channel), NotificationManager.IMPORTANCE_LOW))
        runCatching { ServiceCompat.startForeground(this, NOTIFICATION, notification(r, ready = false), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0) }
        Thread({
            val jvm = HeadlessJvm(applicationContext, r.job)
            val code = try { jvm.run() } catch (t: Throwable) { Log.e(TAG, "Server JVM failed", t); -1 }
            jvm.writeResult(code)
            Process.killProcess(Process.myPid())
        }, "Server-JVM").start()
        Thread({ watch(r) }, "Server-LAN").apply { isDaemon = true }.start()
        return START_NOT_STICKY
    }

    private fun notification(r: ServerRun, ready: Boolean): Notification {
        val stop = PendingIntent.getService(this, 1, Intent(this, ServerService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { PendingIntent.getActivity(this, 2, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val ip = ServerFiles.localAddresses().firstOrNull()
        val text = when {
            !ready -> getString(R.string.sv_notif_starting)
            ip != null -> getString(R.string.sv_notif_address, if (r.port == 25565) ip else "$ip:${r.port}")
            else -> getString(R.string.sv_notif_no_network)
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(getString(R.string.sv_notif_title, r.name))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.sv_stop), stop)
            .build()
    }

    /** Follows the log until the server is ready, then announces it on the LAN every 1.5 s. */
    private fun watch(r: ServerRun) {
        val tail = LineTail(File(r.job.logFile))
        do Thread.sleep(500) while (tail.next().none(ServerFiles::isReady))
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(r, ready = true)) }
        val payload = ServerFiles.lanAnnouncement(r.motd, r.port).toByteArray()
        val group = InetAddress.getByName(LAN_GROUP)
        val sockets = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && it.supportsMulticast() && it.inetAddresses.toList().any { a -> a is Inet4Address } }
                .mapNotNull { ni -> runCatching { MulticastSocket().apply { networkInterface = ni; timeToLive = 1 } }.getOrNull() }
        }.getOrDefault(emptyList()).ifEmpty { listOfNotNull(runCatching { MulticastSocket() }.getOrNull()) }
        while (true) {
            for (s in sockets) runCatching { s.send(DatagramPacket(payload, payload.size, group, LAN_PORT)) }
            Thread.sleep(1500)
        }
    }

    private fun stopGracefully(r: ServerRun) {
        if (stopping) return
        stopping = true
        val result = File(r.job.resultFile)
        // RCON only answers once the server is up, so Stop during start-up keeps trying for a while.
        var asked = false
        for (i in 0 until 30) {
            if (result.isFile) return
            asked = runCatching { Rcon("127.0.0.1", r.port + ServerFiles.RCON_OFFSET, r.rconPassword).use { it.connect(); it.command("stop") } }.isSuccess
            if (asked) break
            Thread.sleep(1000)
        }
        if (asked) repeat(360) { if (result.isFile) return; Thread.sleep(500) }
        Log.w(TAG, "The server didn't stop; ending its process")
        runCatching { File(r.job.logFile).appendText("[Verdant] The server didn't stop by itself; its process was ended.\n") }
        Process.killProcess(Process.myPid())
    }

    companion object {
        const val EXTRA_RUN = "run"
        const val ACTION_STOP = "dev.verdant.feature.server.STOP"
        const val PROCESS_SUFFIX = ":server"
        const val LAN_GROUP = "224.0.2.60"
        const val LAN_PORT = 4445
        private const val CHANNEL = "server"
        private const val NOTIFICATION = 7
        private const val TAG = "ServerService"
        @Volatile private var run: ServerRun? = null
        @Volatile private var stopping = false
    }
}
