package com.exehorizon.websitetransfer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.exehorizon.websitetransfer.core.Prefs
import com.exehorizon.websitetransfer.core.Sessions
import com.exehorizon.websitetransfer.core.Tunnels
import com.exehorizon.websitetransfer.ui.MainActivity

/**
 * Foreground service that keeps the process (and therefore the running servers and tunnels)
 * alive while the app is in the background. It exists only while something is running.
 */
class RuntimeService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_ALL) {
            Sessions.stopAll()
        }
        val servers = Sessions.runningCount()
        val tunnels = Tunnels.activeCount()
        if (servers + tunnels == 0 && intent?.action != ACTION_START) {
            releaseWakeLock()
            stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIF_ID, buildNotification(servers, tunnels))
        if (Prefs.keepAwake(this)) acquireWakeLock() else releaseWakeLock()
        return START_NOT_STICKY
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wtb:runtime").also {
            it.setReferenceCounted(false)
            it.acquire(12 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (e: Exception) { }
        wakeLock = null
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun buildNotification(servers: Int, tunnels: Int): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Running servers and tunnels", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RuntimeService::class.java).setAction(ACTION_STOP_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = "$servers server(s), $tunnels tunnel(s) running"
        val b = Notification.Builder(this, CHANNEL)
        return b.setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("WEBSITE TRANSFER & BUILD")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Stop all", stop).build())
            .build()
    }

    companion object {
        const val CHANNEL = "wtb_runtime"
        const val NOTIF_ID = 4201
        const val ACTION_STOP_ALL = "com.exehorizon.websitetransfer.STOP_ALL"
        const val ACTION_START = "com.exehorizon.websitetransfer.START"

        /** Start/refresh/stop the service so it matches what is currently running. */
        fun sync(ctx: Context) {
            val active = Sessions.runningCount() + Tunnels.activeCount()
            val i = Intent(ctx, RuntimeService::class.java)
            try {
                if (active > 0) {
                    i.action = ACTION_START
                    if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
                } else {
                    ctx.startService(i) // service stops itself when nothing is running
                }
            } catch (e: Exception) {
                // background start restrictions: the service will be started on the next UI interaction
            }
        }
    }
}
