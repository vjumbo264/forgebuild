package com.forgebuild.everbrowse

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Pause, resume, cancel and pause-all buttons on download notifications. */
class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_PAUSE_ALL) return DownloadCoordinator.pauseAll(context)
        val id = intent.getStringExtra(EXTRA_DOWNLOAD_ID) ?: return
        when (intent.action) {
            ACTION_PAUSE_DOWNLOAD -> DownloadCoordinator.pauseDownload(context, id)
            ACTION_RESUME_DOWNLOAD -> DownloadCoordinator.resumeDownload(context, id)
            ACTION_CANCEL_DOWNLOAD -> DownloadCoordinator.cancelDownload(context, id)
        }
    }

    companion object {
        const val ACTION_PAUSE_DOWNLOAD = "com.forgebuild.everbrowse.ACTION_PAUSE_DOWNLOAD"
        const val ACTION_RESUME_DOWNLOAD = "com.forgebuild.everbrowse.ACTION_RESUME_DOWNLOAD"
        const val ACTION_CANCEL_DOWNLOAD = "com.forgebuild.everbrowse.ACTION_CANCEL_DOWNLOAD"
        const val ACTION_PAUSE_ALL = "com.forgebuild.everbrowse.ACTION_PAUSE_ALL"
        const val EXTRA_DOWNLOAD_ID = "download_id"
    }
}
