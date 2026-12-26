package com.forgebuild.everbrowse

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.forgebuild.engine.ui.theme.ForgeBuildTheme
import com.forgebuild.everbrowse.core.data.BrowserProfile

/** Debug builds only: shows screens with made-up data so CI can photograph every state. */
class GalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = intent.getBooleanExtra("dark", false)
        val screen = intent.getStringExtra("screen")
        val now = System.currentTimeMillis()
        fun record(n: Int, name: String, status: DownloadStatus, done: Long, extra: DownloadRecord.() -> Unit = {}) =
            DownloadRecord("g$n", "https://example.com/$name", name, "application/octet-stream", now - n).apply {
                totalBytes = 524_288_000
                downloadedBytes = done
                this.status = status
                extra()
            }
        val records = when (screen) {
            "empty" -> emptyList()
            "detail" -> listOf(record(1, "ubuntu-desktop-amd64.iso", DownloadStatus.DOWNLOADING, 146_800_640) {
                    speed = 3_145_728
                    parts = List(8) { Part(it / 8f, 1 / 8f, 0.2f + 0.02f * it) }
                })
            "done" -> listOf(
                record(1, "holiday-photo.jpg", DownloadStatus.COMPLETED, 524_288_000),
                record(2, "a-very-long-report-name-for-the-annual-general-meeting.pdf", DownloadStatus.COMPLETED, 524_288_000),
                record(3, "app-release.apk", DownloadStatus.COMPLETED, 524_288_000))
            else -> listOf(
                record(1, "ubuntu-desktop-amd64.iso", DownloadStatus.DOWNLOADING, 146_800_640) {
                    speed = 3_145_728
                    parts = List(8) { Part(it / 8f, 1 / 8f, 0.2f + 0.02f * it) }
                },
                record(2, "podcast-episode.mp3", DownloadStatus.PAUSED, 200_000_000) { parts = listOf(Part(0f, 1f, 0.38f)) },
                record(3, "lecture.mp4", DownloadStatus.DOWNLOADING, 90_000_000) {
                    waitingNetwork = true
                    parts = listOf(Part(0f, 0.5f, 0.3f), Part(0.5f, 0.5f, 0.05f))
                },
                record(4, "archive.zip", DownloadStatus.FAILED, 50_000_000) { errorMessage = "The server refused the request" })
        }
        setContent {
            ForgeBuildTheme(darkTheme = dark) {
                if (screen == "profiles") ProfilesScreen(
                    listOf(
                        BrowserProfile("a", "1", "ada@example.com", "Ada", "", lastUsed = now),
                        BrowserProfile("b", "2", "work.account@example.com", "Work", "", lastUsed = now - 3 * 86_400_000L),
                        BrowserProfile("c", "3", "old@example.com", "Old account", "", needsLogin = true)),
                    "a", { 2 }, {}, {}, {}, {}, {})
                else if (screen == "restore") RestoreDialog(android.net.Uri.EMPTY) {}
                else if (screen == "attach") androidx.compose.material3.AlertDialog(
                    onDismissRequest = {},
                    title = { androidx.compose.material3.Text("Use this link for the old download?") },
                    text = { androidx.compose.material3.Text("Old: report.pdf\nNew: report (1).pdf\nThe data is checked before anything is reused.") },
                    confirmButton = { androidx.compose.material3.TextButton(onClick = {}) { androidx.compose.material3.Text("Use it") } },
                    dismissButton = { androidx.compose.material3.TextButton(onClick = {}) { androidx.compose.material3.Text("Cancel") } })
                else DownloadsScreen(records, {}, {})
            }
        }
    }
}
