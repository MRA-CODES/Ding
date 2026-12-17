package com.household.alert.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.household.alert.DingApplication
import com.household.alert.MainActivity
import com.household.alert.R
import com.household.alert.protocol.HistoryAlert
import com.household.alert.ui.widget.DingGlanceWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Persistent foreground service keeping P2P UDP discovery, HTTP/WS server,
 * and instant zero-click audio alert playback active in the background.
 */
class DiscoveryForegroundService : Service() {
    companion object {
        const val CHANNEL_SERVICE_ID = "ding_p2p_service"
        const val CHANNEL_ALERT_ID = "ding_incoming_alerts"
        const val SERVICE_NOTIFICATION_ID = 1001
        const val ACTION_STOP_URGENT = "com.household.alert.ACTION_STOP_URGENT"

        fun start(context: Context) {
            val intent = Intent(context, DiscoveryForegroundService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun postIncomingAlertNotification(context: Context, alert: HistoryAlert) {
            ensureChannels(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val tapIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                alert.id.hashCode(),
                tapIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val isUrgent = alert.type == "urgent"
            val builder = NotificationCompat.Builder(context, CHANNEL_ALERT_ID)
                .setSmallIcon(R.drawable.ic_ding_notification)
                .setContentTitle("${alert.senderName} • ${alert.label}")
                .setContentText(
                    when (alert.type) {
                        "urgent" -> "Emergency household ring"
                        "voice" -> "Voice alert played"
                        else -> "Sound alert played"
                    }
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)

            if (isUrgent) {
                val stopIntent = Intent(context, DiscoveryForegroundService::class.java).apply {
                    action = ACTION_STOP_URGENT
                }
                val stopPending = PendingIntent.getService(
                    context,
                    9009,
                    stopIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(0, "Stop Ring", stopPending)
            }
            nm.notify(alert.id.hashCode(), builder.build())
        }

        fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_SERVICE_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_SERVICE_ID,
                    context.getString(R.string.service_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.service_channel_desc)
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
            if (nm.getNotificationChannel(CHANNEL_ALERT_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ALERT_ID,
                    context.getString(R.string.alert_channel_name),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = context.getString(R.string.alert_channel_desc)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        ensureChannels(this)
        val notification = buildServiceNotification("Listening for household alerts on Wi-Fi")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                SERVICE_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(SERVICE_NOTIFICATION_ID, notification)
        }

        val app = application as DingApplication
        app.ensureNetworkingStarted()
        scope.launch {
            val cfg = app.dataStore.loadConfig()
            val houseLabel = cfg.house?.houseName ?: "Ready to pair"
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(SERVICE_NOTIFICATION_ID, buildServiceNotification("House: $houseLabel"))
            DingGlanceWidget.refreshAll(applicationContext)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as DingApplication
        if (intent?.action == ACTION_STOP_URGENT) {
            app.audioPlayback.stopUrgentPlayback()
        }
        app.ensureNetworkingStarted()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildServiceNotification(subtitle: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_SERVICE_ID)
            .setSmallIcon(R.drawable.ic_ding_notification)
            .setContentTitle("Ding Household Alerts")
            .setContentText(subtitle)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pending)
            .build()
    }
}
