package com.forgebuild.everbrowse

import android.app.Application
import android.os.Build
import com.forgebuild.everbrowse.app.BrowserData
import com.forgebuild.everbrowse.app.NetworkState
import com.forgebuild.everbrowse.app.WebProfiles
import com.forgebuild.everbrowse.core.CrashLogger
import com.forgebuild.everbrowse.core.backup.RestoreSwap
import java.io.File

class EverBrowseApp : Application() {
    val data by lazy { BrowserData(this) }

    override fun onCreate() {
        super.onCreate()
        CrashLogger.install(File(filesDir, "browser")) {
            val ver = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
            "App: EverBrowse $ver | Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        }
        // Before any WebView or cookie call: move a verified restore into place.
        RestoreSwap.applyIfReady(dataDir, File(filesDir, "restore-staging"))
        NetworkState.start(this)
    }

    private var cleaned = false

    /** Deletes removed or abandoned profiles; only possible before this process loads them. */
    fun deleteDoomedProfiles() {
        if (cleaned) return
        cleaned = true
        data.profiles.doomed().forEach { if (WebProfiles.delete(it)) data.profiles.deleted(it) }
    }
}
