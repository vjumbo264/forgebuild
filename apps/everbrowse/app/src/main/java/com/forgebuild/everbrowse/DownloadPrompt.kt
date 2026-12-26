package com.forgebuild.everbrowse

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.forgebuild.everbrowse.app.WebProfiles
import com.forgebuild.everbrowse.core.download.Category
import com.forgebuild.everbrowse.core.download.FileNames
import com.forgebuild.everbrowse.core.download.Plan
import com.forgebuild.everbrowse.core.hostOf
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Asks one byte to learn the size; -1 when the server does not say. */
private fun sizeOf(p: DownloadCoordinator.PendingDownload): Long = runCatching {
    if (!p.url.startsWith("http") || p.postBody != null) return -1
    val c = URL(p.url).openConnection() as HttpURLConnection
    c.connectTimeout = 15000
    c.readTimeout = 15000
    c.setRequestProperty("Range", "bytes=0-0")
    p.userAgent?.let { c.setRequestProperty("User-Agent", it) }
    p.referer?.let { c.setRequestProperty("Referer", it) }
    WebProfiles.cookies(p.profile)?.getCookie(p.url)?.let { c.setRequestProperty("Cookie", it) }
    try {
        when (c.responseCode) {
            206 -> c.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1
            200 -> c.getHeaderFieldLong("Content-Length", -1)
            else -> -1
        }
    } finally {
        c.disconnect()
    }
}.getOrDefault(-1)

private fun freeSpace(dir: File): Long = generateSequence(dir) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace ?: 0

@Composable
fun DownloadPrompt(
    pending: DownloadCoordinator.PendingDownload,
    onStart: (DownloadCoordinator.PendingDownload, Boolean) -> Unit,
    onRefreshOld: (String) -> Unit,
    onOverwrite: (List<String>, DownloadCoordinator.PendingDownload) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    var name by remember(pending) { mutableStateOf(FileNames.sanitize(pending.suggestedName)) }
    var confirmOverwrite by remember(pending) { mutableStateOf(false) }
    val size by produceState(-2L, pending) { value = withContext(Dispatchers.IO) { sizeOf(pending) } }
    val directory = DownloadCoordinator.directoryFor(context, name, pending.mimeType)
    val tasks = remember(pending) { DownloadCoordinator.tasks(context) }
    val duplicates = Plan.duplicates(tasks, pending.url, name, directory)
    val onDisk = File(directory, name).exists()
    val free = freeSpace(directory)
    val named = pending.copy(suggestedName = name)

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Download file") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(name, { name = it; confirmOverwrite = false }, label = { Text("Name") }, maxLines = 3)
                Text("Size: " + when { size == -2L -> "checking"; size < 0 -> "unknown"; else -> DownloadCoordinator.formatBytes(size) })
                Text("Type: ${pending.mimeType}")
                Text("From: ${hostOf(pending.url)}")
                Text("Category: ${Category.of(name, pending.mimeType).folder}")
                Text("Save to: ${directory.path.removePrefix("/storage/emulated/0/")}")
                Text("Free space: ${DownloadCoordinator.formatBytes(free)}")
                if (size > free) Text("There is not enough free space.", color = MaterialTheme.colorScheme.error)
                if (duplicates.isNotEmpty() || onDisk) Text(
                    "You already have this download or a file with this name.", color = MaterialTheme.colorScheme.error)
                if (confirmOverwrite) Text("Overwrite deletes the earlier file and its progress. Tap Overwrite again to confirm.")
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                if (duplicates.isEmpty() && !onDisk) {
                    TextButton(enabled = size <= free, onClick = { onStart(named, false) }) { Text("Start") }
                    TextButton(onClick = { onStart(named, true) }) { Text("Download later") }
                } else {
                    TextButton(enabled = size <= free, onClick = { onStart(named, false) }) { Text("Add with a numbered name") }
                    duplicates.firstOrNull { it.state != com.forgebuild.everbrowse.core.download.DownloadState.COMPLETED }?.let { old ->
                        TextButton(onClick = { onRefreshOld(old.id) }) { Text("Refresh link") }
                    }
                    TextButton(onClick = {
                        if (!confirmOverwrite) confirmOverwrite = true
                        else {
                            File(directory, name).delete()
                            onOverwrite(duplicates.map { it.id }, named)
                        }
                    }) { Text("Overwrite") }
                }
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
        })
}
