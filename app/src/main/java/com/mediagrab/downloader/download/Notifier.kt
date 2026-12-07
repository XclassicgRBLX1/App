package com.mediagrab.downloader.download

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.mediagrab.downloader.MainActivity
import com.mediagrab.downloader.R
import com.mediagrab.downloader.data.AppSettings
import com.mediagrab.downloader.data.SettingsStore

/** Download notifications plus the foreground service that keeps downloads alive in the background. */
class Notifier(private val context: Context, private val settings: SettingsStore) {

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val manager = NotificationManagerCompat.from(app)

    @Volatile private var latest: Map<Long, LiveProgress> = emptyMap()
    @Volatile private var serviceRunning = false
    private var doneCounter = 0
    private val stopRunnable = Runnable { stopService() }

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = app.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CH_PROGRESS, app.getString(R.string.channel_progress), NotificationManager.IMPORTANCE_LOW)
                    .apply { setShowBadge(false) },
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_DONE, app.getString(R.string.channel_complete), NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
    }

    private fun canNotify(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        app,
        0,
        Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    // --- Called by the download manager ----------------------------------------------------------

    fun onActive() {
        main.post {
            main.removeCallbacks(stopRunnable)
            if (!settings.value.backgroundDownloads || serviceRunning) return@post
            try {
                ContextCompat.startForegroundService(app, Intent(app, DownloadService::class.java))
                serviceRunning = true
            } catch (ignored: Exception) {
                // Android refuses to start foreground services from the background in some cases;
                // downloads still continue while the app process is alive.
            }
        }
    }

    fun onIdle() {
        latest = emptyMap()
        main.post {
            main.removeCallbacks(stopRunnable)
            main.postDelayed(stopRunnable, 2500)
        }
    }

    fun onProgress(progress: Map<Long, LiveProgress>) {
        latest = progress
        if (serviceRunning && canNotify()) {
            try {
                manager.notify(FG_ID, progressNotification())
            } catch (ignored: SecurityException) {
            }
        }
    }

    fun onCompleted(title: String, s: AppSettings) {
        if (!s.notificationsEnabled || !s.notifyOnComplete || !canNotify()) return
        val n = NotificationCompat.Builder(app, CH_DONE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Download complete")
            .setContentText(title.take(80))
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(DONE_BASE + (doneCounter++ % 50), n)
        } catch (ignored: SecurityException) {
        }
    }

    fun onFailed(title: String, reason: String) {
        if (!settings.value.notificationsEnabled || !canNotify()) return
        val n = NotificationCompat.Builder(app, CH_DONE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Download failed")
            .setContentText("${title.take(40)}: $reason")
            .setStyle(NotificationCompat.BigTextStyle().bigText("${title.take(80)}\n$reason"))
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(DONE_BASE + (doneCounter++ % 50), n)
        } catch (ignored: SecurityException) {
        }
    }

    // --- Used by the service ---------------------------------------------------------------------

    fun progressNotification(): Notification {
        val p = latest.values
        val count = p.size
        val known = p.filter { it.total > 0 }
        val builder = NotificationCompat.Builder(app, CH_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (count <= 1) "Downloading" else "Downloading $count files")
            .setContentIntent(openApp())
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
        if (known.isNotEmpty()) {
            val total = known.sumOf { it.total }
            val done = known.sumOf { it.bytes }
            val percent = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else 0
            builder.setProgress(100, percent, false).setContentText("$percent%")
        } else {
            builder.setProgress(0, 0, true).setContentText("Preparing…")
        }
        return builder.build()
    }

    fun onServiceStarted() {
        serviceRunning = true
    }

    fun onServiceStopped() {
        serviceRunning = false
    }

    private fun stopService() {
        try {
            app.stopService(Intent(app, DownloadService::class.java))
        } catch (ignored: Exception) {
        }
        serviceRunning = false
    }

    companion object {
        const val CH_PROGRESS = "progress"
        const val CH_DONE = "done"
        const val FG_ID = 1
        private const val DONE_BASE = 1000
    }
}
