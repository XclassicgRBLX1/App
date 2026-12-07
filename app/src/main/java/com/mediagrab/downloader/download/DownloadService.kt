package com.mediagrab.downloader.download

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.mediagrab.downloader.MediaGrabApp

/**
 * Foreground service whose only job is to keep the process alive (and show progress) while
 * downloads are running. The actual work is done by [DownloadManager].
 */
class DownloadService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notifier = (application as MediaGrabApp).graph.notifier
        try {
            ServiceCompat.startForeground(
                this,
                Notifier.FG_ID,
                notifier.progressNotification(),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
            notifier.onServiceStarted()
        } catch (ignored: Exception) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        (application as MediaGrabApp).graph.notifier.onServiceStopped()
        super.onDestroy()
    }
}
