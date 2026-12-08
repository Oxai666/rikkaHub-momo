package me.rerere.rikkahub.service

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
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.pty.RootPtySessionRegistry
import me.rerere.rikkahub.RouteActivity
import org.koin.android.ext.android.inject

private const val TAG = "RootPtyFgs"

/**
 * Keeps the app process alive while at least one root PTY session exists.
 *
 * The chat generation service uses dataSync and is scoped to one generation; a root shell can
 * outlive the chat turn and must not be killed when generation ends. specialUse is also required
 * on Android 15+, where dataSync has a six-hour hard limit.
 */
class RootPtyForegroundService : Service() {
    companion object {
        private const val ACTION_ACQUIRE = "me.rerere.rikkahub.action.ROOT_PTY_ACQUIRE"
        private const val ACTION_RELEASE = "me.rerere.rikkahub.action.ROOT_PTY_RELEASE"
        private const val ACTION_STOP_ALL = "me.rerere.rikkahub.action.ROOT_PTY_STOP_ALL"
        private const val EXTRA_SESSION_ID = "session_id"
        private const val EXTRA_LABEL = "label"
        private const val CHANNEL_ID = "root-pty"
        private const val NOTIFICATION_ID = 2003
        private const val WAKE_LOCK_TIMEOUT_MS = 8L * 60 * 60 * 1000

        fun acquire(context: Context, sessionId: String, label: String = "root") {
            val intent = Intent(context, RootPtyForegroundService::class.java).apply {
                action = ACTION_ACQUIRE
                putExtra(EXTRA_SESSION_ID, sessionId)
                putExtra(EXTRA_LABEL, label)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { Log.e(TAG, "Unable to acquire root PTY foreground service", it) }
        }

        fun release(context: Context, sessionId: String) {
            val intent = Intent(context, RootPtyForegroundService::class.java).apply {
                action = ACTION_RELEASE
                putExtra(EXTRA_SESSION_ID, sessionId)
            }
            runCatching { context.startService(intent) }
                .onFailure { Log.e(TAG, "Unable to release root PTY foreground service", it) }
        }

        fun stopAll(context: Context) {
            val intent = Intent(context, RootPtyForegroundService::class.java).apply {
                action = ACTION_STOP_ALL
            }
            runCatching { context.startService(intent) }
                .onFailure { Log.e(TAG, "Unable to stop root PTY foreground service", it) }
        }
    }

    private val sessions = linkedMapOf<String, String>()
    private val registry: RootPtySessionRegistry by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var renewJob: Job? = null
    private var isForeground = false
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.root_pty_notification_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = getString(R.string.root_pty_notification_channel_desc)
                    setShowBadge(false)
                }
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_ACQUIRE -> {
                val id = intent.getStringExtra(EXTRA_SESSION_ID)
                if (id == null) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                sessions[id] = intent.getStringExtra(EXTRA_LABEL).orEmpty().ifBlank { "root" }
                ensureForeground()
                ensureWakeLock()
                return START_STICKY
            }

            ACTION_RELEASE -> {
                intent.getStringExtra(EXTRA_SESSION_ID)?.let(sessions::remove)
                if (sessions.isEmpty()) stopSelf(startId) else updateNotification()
                return START_NOT_STICKY
            }

            ACTION_STOP_ALL -> {
                sessions.clear()
                stopSelf(startId)
                scope.launch { runCatching { registry.closeAll() } }
                return START_NOT_STICKY
            }

            null -> {
                // Process was restarted by the system; no PTY survives process death.
                if (sessions.isEmpty()) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                ensureForeground()
                ensureWakeLock()
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        renewJob?.cancel()
        releaseWakeLock()
        if (isForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
        super.onDestroy()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.e(TAG, "Root PTY foreground service timed out (type=$fgsType)")
        sessions.clear()
        stopSelf(startId)
    }

    private fun ensureForeground() {
        if (!isForeground) {
            try {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    buildNotification(),
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    } else {
                        0
                    },
                )
                isForeground = true
            } catch (t: Throwable) {
                Log.e(TAG, "Unable to enter root PTY foreground", t)
                sessions.clear()
                stopSelf()
                return
            }
        } else {
            updateNotification()
        }
        startRenewal()
    }

    private fun updateNotification() {
        if (!isForeground) return
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, RouteActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, RootPtyForegroundService::class.java).setAction(ACTION_STOP_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val detail = sessions.values.joinToString(" · ").ifBlank { "root" }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rikkahub)
            .setContentTitle(getString(R.string.root_pty_notification_title))
            .setContentText(detail)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, getString(R.string.root_pty_notification_stop), stopIntent)
            .build()
    }

    private fun ensureWakeLock() {
        if (wakeLock?.isHeld == true) {
            renewWakeLock()
            return
        }
        runCatching {
            val power = getSystemService(PowerManager::class.java)
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rikkahub:root-pty")
                .apply {
                    setReferenceCounted(false)
                    acquire(WAKE_LOCK_TIMEOUT_MS)
                }
            Log.i(TAG, "Root PTY WakeLock acquired")
        }.onFailure { Log.w(TAG, "Unable to acquire root PTY WakeLock", it) }
    }

    private fun renewWakeLock() {
        runCatching {
            val lock = wakeLock ?: return
            if (lock.isHeld) lock.release()
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
        }.onFailure { Log.w(TAG, "Unable to renew root PTY WakeLock", it) }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.takeIf { it.isHeld }?.release()
            Log.i(TAG, "Root PTY WakeLock released")
        }.onFailure { Log.w(TAG, "Unable to release root PTY WakeLock", it) }
        wakeLock = null
    }

    private fun startRenewal() {
        if (renewJob?.isActive == true) return
        renewJob = scope.launch {
            while (isActive && sessions.isNotEmpty()) {
                delay(10 * 60 * 1000L)
                renewWakeLock()
            }
        }
    }
}
