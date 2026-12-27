package com.forgebuild.everbrowse

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/** Foreground service that exists only while downloads are running or queued. */
class DownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    /** CPU and Wi-Fi stay on while downloads run or wait to retry; released when the service stops. */
    private fun hold() {
        if (wake == null) wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "everbrowse:download").apply { setReferenceCounted(false); acquire() }
        @Suppress("DEPRECATION")
        val wifiMode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        if (wifi == null) wifi = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(wifiMode, "everbrowse:download").apply { setReferenceCounted(false); acquire() }
    }

    override fun onDestroy() {
        runCatching { wake?.release(); wifi?.release() }
        wake = null
        wifi = null
        super.onDestroy()
    }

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
        hold()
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
