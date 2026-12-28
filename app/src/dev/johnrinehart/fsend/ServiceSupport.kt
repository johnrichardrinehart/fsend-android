package dev.johnrinehart.fsend

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager

internal class RadioLockGuard(
    private val wake: PowerManager.WakeLock?,
    private val wifi: WifiManager.WifiLock?,
    private val multicast: WifiManager.MulticastLock?,
) {
    fun release() {
        if (multicast?.isHeld == true) {
            multicast.release()
        }
        if (wifi?.isHeld == true) {
            wifi.release()
        }
        if (wake?.isHeld == true) {
            wake.release()
        }
    }

    companion object {
        private const val MAX_LOCK_MS = 6L * 60L * 60L * 1000L

        fun acquire(context: Context): RadioLockGuard {
            val appCtx = context.applicationContext
            val pm = context.getSystemService(PowerManager::class.java)
            val wm = appCtx.getSystemService(WifiManager::class.java)
            val wake =
                pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fsend:transfer")?.apply {
                    setReferenceCounted(false)
                    acquire(MAX_LOCK_MS)
                }
            @Suppress("DEPRECATION")
            val wifiMode =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
            val wifi =
                wm?.createWifiLock(wifiMode, "fsend:wifi")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            val mcast =
                wm?.createMulticastLock("fsend:mdns")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            return RadioLockGuard(wake, wifi, mcast)
        }
    }
}

internal object TransferNotifications {
    private const val CHANNEL_ID = "fsend_transfers"
    private const val NOTIFICATION_ID = 1001

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                "Active fsend transfers",
                NotificationManager.IMPORTANCE_LOW,
            )
        nm.createNotificationChannel(channel)
    }

    fun promoteForeground(service: Service, text: String) {
        val notification = build(service, text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            service.startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            service.startForeground(NOTIFICATION_ID, notification)
        }
    }

    fun update(context: Context, text: String) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, build(context, text))
    }

    private fun build(context: Context, content: String): Notification {
        val openIntent =
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        return Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(content)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }
}
