package com.forgebuild.everbrowse

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/** Foreground service that exists only while downloads are running or queued. */
class DownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(DownloadCoordinator.CHANNEL_ID, "EverBrowse Downloads", NotificationManager.IMPORTANCE_LOW))
        val notification = NotificationCompat.Builder(this, DownloadCoordinator.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_everbrowse)
            .setContentTitle("Downloads running")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1002, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1002, notification)
        // The engine restores its own queue, so a restart after a kill resumes the work.
        DownloadCoordinator.init(this)
        if (!wanted) stopSelf()
        return START_STICKY
    }

    companion object {
        private var wanted = true
        private var started = false

        fun update(context: Context, running: Int) {
            wanted = running > 0
            val intent = Intent(context, DownloadService::class.java)
            if (wanted && !started) {
                // Refused when the app is in the background; the keep-alive service still holds the process.
                started = runCatching { context.startForegroundService(intent) }.isSuccess
            } else if (!wanted && started) {
                context.stopService(intent)
                started = false
            }
        }
    }
}
