package com.hoco.intercom.service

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
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.hoco.intercom.MainActivity
import com.hoco.intercom.R

class IntercomService : Service() {

    private var boundSessionGen: Long = 0L
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        IntercomSessionController.ensureInitialized(this)
        when (intent?.action) {
            ACTION_LEAVE -> {
                IntercomSessionController.leaveSession(this)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                promoteToForeground("Room closed")
                if (shouldStopOnStopAction(pendingStop)) {
                    pendingStop = false
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            else -> {
                if (intent != null && intent.hasExtra(EXTRA_SESSION_GEN)) {
                    boundSessionGen = intent.getLongExtra(EXTRA_SESSION_GEN, boundSessionGen)
                }
                if (!promoteToForeground("Room active")) {
                    IntercomSessionController.handleServiceStartFailed(
                        "Allow Microphone permission in phone Settings to keep the room active."
                    )
                    stopSelf()
                    return START_NOT_STICKY
                }
                acquireScreenOffLocks()
                if (pendingStop) {
                    pendingStop = false
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        val destroyedGen = boundSessionGen
        releaseScreenOffLocks()
        isForegroundActive = false
        pendingStop = false
        startRequested = false
        IntercomSessionController.handleServiceDestroyed(destroyedGen)
        super.onDestroy()
    }

    private fun promoteToForeground(statusText: String): Boolean {
        ensureChannel(this)
        val notification = buildNotification(this, statusText)
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            0
        }
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            isForegroundActive = true
            true
        } catch (_: SecurityException) {
            isForegroundActive = false
            false
        } catch (_: Throwable) {
            isForegroundActive = false
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireScreenOffLocks() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hoco:room-wakelock").apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(MAX_LOCK_DURATION_MS)
            }
        } catch (_: Throwable) {
            // Best-effort CPU wake lock.
        }
        try {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "hoco:room-wifilock").apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld == false) {
                wifiLock?.acquire()
            }
        } catch (_: Throwable) {
            // Best-effort low-latency Wi-Fi lock.
        }
    }

    private fun releaseScreenOffLocks() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Throwable) {
        }
        wakeLock = null
        try {
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (_: Throwable) {
        }
        wifiLock = null
    }

    companion object {
        const val ACTION_START = "com.hoco.intercom.action.START"
        const val ACTION_LEAVE = "com.hoco.intercom.action.LEAVE"
        const val ACTION_STOP = "com.hoco.intercom.action.STOP"
        const val EXTRA_SESSION_GEN = "com.hoco.intercom.extra.SESSION_GEN"
        private const val CHANNEL_ID = "hoco_session"
        private const val NOTIFICATION_ID = 1001
        private const val MAX_LOCK_DURATION_MS = 12L * 60L * 60L * 1000L // 12h safety cap

        @Volatile
        private var isForegroundActive = false
        @Volatile
        private var pendingStop = false
        @Volatile
        private var startRequested = false

        internal fun shouldStopOnStopAction(pendingStop: Boolean): Boolean = pendingStop

        fun requestStart(context: Context, sessionGen: Long) {
            pendingStop = false
            startRequested = true
            val intent = Intent(context, IntercomService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SESSION_GEN, sessionGen)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        /**
         * Safely stops the service even if startForegroundService() hasn't delivered
         * onStartCommand() yet, preventing ForegroundServiceDidNotStartInTimeException.
         */
        fun requestStop(context: Context) {
            if (isForegroundActive) {
                startRequested = false
                pendingStop = false
                context.stopService(Intent(context, IntercomService::class.java))
            } else if (startRequested) {
                pendingStop = true
                startRequested = false
                val intent = Intent(context, IntercomService::class.java).apply {
                    action = ACTION_STOP
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.notification_channel_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }

        fun updateStatusNotification(context: Context, statusText: String) {
            if (!isForegroundActive) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) return
            nm.notify(NOTIFICATION_ID, buildNotification(context, statusText))
        }

        private fun buildNotification(context: Context, statusText: String): Notification {
            val openAppIntent = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val leaveIntent = PendingIntent.getService(
                context,
                1,
                Intent(context, IntercomService::class.java).apply { action = ACTION_LEAVE },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_hoco)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(statusText)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setContentIntent(openAppIntent)
                .addAction(0, "Leave", leaveIntent)
                .build()
        }
    }
}
