package com.competitivewords.app.network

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
import com.competitivewords.app.MainActivity
import com.competitivewords.app.R

/**
 * Lightweight Foreground Service that keeps [LocalWebHostServer] alive when the host
 * locks their screen or switches apps during a local Wi-Fi browser match (Issue #12).
 */
class LocalWebHostService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            onStopRequested?.invoke()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        val url = intent?.getStringExtra(EXTRA_SERVER_URL).orEmpty()
        ensureChannel()
        val notification = buildNotification(url)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure { err ->
            android.util.Log.w("LocalWebHostService", "Failed to start foreground web host service", err)
            onForegroundUnavailable?.invoke()
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopForegroundCompat()
        super.onDestroy()
    }

    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (_: Throwable) {}
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.web_host_notif_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(url: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, LocalWebHostService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val bodyText = if (url.isNotBlank()) {
            getString(R.string.web_host_notif_body, url)
        } else {
            getString(R.string.web_host_notif_channel)
        }

        val stopAction = Notification.Action.Builder(
            null,
            getString(R.string.web_host_notif_stop),
            stopPending
        ).build()

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(getString(R.string.web_host_notif_title))
            .setContentText(bodyText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(stopAction)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "cw_local_web_host"
        private const val NOTIFICATION_ID = 4109
        private const val ACTION_START = "com.competitivewords.app.action.START_WEB_HOST"
        private const val ACTION_STOP = "com.competitivewords.app.action.STOP_WEB_HOST"
        private const val EXTRA_SERVER_URL = "extra_server_url"

        @Volatile
        var onStopRequested: (() -> Unit)? = null

        /** Called when Android refuses to promote the running service to the foreground. */
        @Volatile
        var onForegroundUnavailable: (() -> Unit)? = null

        /**
         * Asks Android to run the foreground service. Returns false when the launch is refused
         * (e.g. a background start without an exemption); promotion can still fail later, which
         * [onForegroundUnavailable] reports.
         */
        fun start(context: Context, url: String): Boolean = try {
            val intent = Intent(context, LocalWebHostService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SERVER_URL, url)
            }
            context.startForegroundService(intent) != null
        } catch (err: Throwable) {
            android.util.Log.w("LocalWebHostService", "Foreground web host service launch refused", err)
            false
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, LocalWebHostService::class.java))
            } catch (_: Throwable) {}
        }
    }
}
