package com.forgebuild.everbrowse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.forgebuild.engine.ui.icons.EngineIcons
import com.forgebuild.everbrowse.core.download.Category
import com.forgebuild.everbrowse.core.download.Plan

private enum class Filter(val label: String) { ALL("All"), ACTIVE("Downloading"), DONE("Completed"), FAILED("Failed") }
private enum class Sort(val label: String) { NEWEST("Newest"), NAME("Name"), SIZE("Size") }

private val DownloadRecord.running
    get() = status == DownloadStatus.DOWNLOADING || status == DownloadStatus.PENDING

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    records: List<DownloadRecord>,
    onRefreshFromBrowser: (DownloadRecord) -> Unit,
    onClose: () -> Unit,
    askCancel: String? = null,
    onAsked: () -> Unit = {},
) {
    val context = LocalContext.current
    var filter by remember { mutableStateOf(Filter.ALL) }
    var category by remember { mutableStateOf<Category?>(null) }
    var sort by remember { mutableStateOf(Sort.NEWEST) }
    var search by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var deleting by remember { mutableStateOf<List<DownloadRecord>>(emptyList()) }
    var cancelling by remember { mutableStateOf<DownloadRecord?>(null) }
    var editing by remember { mutableStateOf<DownloadRecord?>(null) }
    var restarting by remember { mutableStateOf<DownloadRecord?>(null) }
    LaunchedEffect(askCancel, records.size) {
        records.firstOrNull { it.id == askCancel }?.let { cancelling = it; onAsked() }
    }

    val shown = records.filter { r ->
        when (filter) {
            Filter.ALL -> true
            Filter.ACTIVE -> r.running || r.status == DownloadStatus.PAUSED
            Filter.DONE -> r.status == DownloadStatus.COMPLETED
            Filter.FAILED -> r.status == DownloadStatus.FAILED
        } && (category == null || r.category == category) && r.fileName.contains(search.trim(), true)
    }.let { list ->
        when (sort) {
            Sort.NEWEST -> list.sortedByDescending { it.timestamp }
            Sort.NAME -> list.sortedBy { it.fileName.lowercase() }
            Sort.SIZE -> list.sortedByDescending { it.totalBytes }
        }
    }
    val chosen = records.filter { it.id in selected }
    fun toggle(id: String) { selected = if (id in selected) selected - id else selected + id }

    BackHandler { if (selected.isNotEmpty()) selected = emptySet() else onClose() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (selected.isEmpty()) {
                    IconButton(onClick = onClose) { Icon(EngineIcons.ArrowBack, "Back") }
                    Text("Downloads", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { sort = Sort.entries[(sort.ordinal + 1) % Sort.entries.size] }) { Text("Sort: ${sort.label}") }
                    IconButton(onClick = { DownloadCoordinator.openDownloadsFolder(context) }) { Icon(EngineIcons.Folder, "Open folder") }
                } else {
                    IconButton(onClick = { selected = emptySet() }) { Icon(EngineIcons.Close, "Clear selection") }
                    Text("${selected.size} selected", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { selected = shown.map { it.id }.toSet() }) { Text("Select all") }
                }
            }
            if (selected.isNotEmpty()) Row(Modifier.padding(horizontal = 8.dp)) {
                TextButton(onClick = { chosen.filter { it.running }.forEach { DownloadCoordinator.pauseDownload(context, it.id) } }) { Text("Pause") }
                TextButton(onClick = {
                    chosen.filter { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED }
                        .forEach { DownloadCoordinator.resumeDownload(context, it.id) }
                }) { Text("Resume") }
                TextButton(onClick = {
                    DownloadCoordinator.shareFiles(context, chosen.filter { it.status == DownloadStatus.COMPLETED })
                }) { Text("Share") }
                TextButton(onClick = { deleting = chosen }) { Text("Delete") }
            }
            OutlinedTextField(search, { search = it }, placeholder = { Text("Search downloads") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            Chips { Filter.entries.forEach { f -> FilterChip(filter == f, { filter = f }, { Text(f.label) }) } }
            Chips {
                Category.entries.forEach { c ->
                    FilterChip(category == c, { category = if (category == c) null else c }, { Text(c.folder) })
                }
            }
            if (shown.isEmpty()) {
                Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                    Icon(EngineIcons.Download, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    Text(if (records.isEmpty()) "No downloads yet" else "Nothing matches", style = MaterialTheme.typography.titleMedium)
                    Text("Files you download will show up here.", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(shown, key = { it.id }) { r ->
                    DownloadCard(r, r.id in selected, selected.isNotEmpty(), { toggle(r.id) },
                        onDelete = { deleting = listOf(r) }, onCancel = { cancelling = r },
                        onEdit = { editing = r }, onRestart = { restarting = r }, onRefresh = { onRefreshFromBrowser(r) })
                }
            }
        }
    }

    if (deleting.isNotEmpty()) {
        val list = deleting
        fun delete(files: Boolean) {
            list.forEach { DownloadCoordinator.removeDownload(context, it, files) }
            deleting = emptyList()
            selected = emptySet()
        }
        AlertDialog(
            onDismissRequest = { deleting = emptyList() },
            title = { Text(if (list.size == 1) "Delete this download?" else "Delete ${list.size} downloads?") },
            text = { Text("Remove from the list only, or also delete the file. Unfinished downloads lose their partial data either way.") },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = { delete(false) }) { Text("Remove from list") }
                    TextButton(onClick = { delete(true) }) { Text("Also delete the file") }
                    TextButton(onClick = { deleting = emptyList() }) { Text("Keep") }
                }
            })
    }
    cancelling?.let { r ->
        AlertDialog(
            onDismissRequest = { cancelling = null },
            title = { Text("Cancel this download?") },
            text = { Text("The part already downloaded is deleted.") },
            confirmButton = { TextButton(onClick = { DownloadCoordinator.cancelDownload(context, r.id); cancelling = null }) { Text("Cancel download") } },
            dismissButton = { TextButton(onClick = { cancelling = null }) { Text("Keep") } })
    }
    restarting?.let { r ->
        AlertDialog(
            onDismissRequest = { restarting = null },
            title = { Text("Start over?") },
            text = { Text("The part already downloaded is deleted and the file is fetched again.") },
            confirmButton = { TextButton(onClick = { DownloadCoordinator.restart(context, r.id); restarting = null }) { Text("Start over") } },
            dismissButton = { TextButton(onClick = { restarting = null }) { Text("Keep") } })
    }
    editing?.let { r ->
        var url by remember(r.id) { mutableStateOf(r.url) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Edit link") },
            text = { OutlinedTextField(url, { url = it }, maxLines = 4) },
            confirmButton = {
                TextButton(enabled = url.startsWith("http"), onClick = { DownloadCoordinator.editLink(context, r, url); editing = null }) { Text("Use link") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Close") } })
    }
}

@Composable
private fun Chips(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)

private fun size(bytes: Long) = if (bytes < 0) "Unknown size" else DownloadCoordinator.formatBytes(bytes)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DownloadCard(
    r: DownloadRecord,
    selected: Boolean,
    selecting: Boolean,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
    onEdit: () -> Unit,
    onRestart: () -> Unit,
    onRefresh: () -> Unit,
) {
    val context = LocalContext.current
    var details by remember { mutableStateOf(false) }
    val done = r.status == DownloadStatus.COMPLETED
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().combinedClickable(
            onClick = {
                when {
                    selecting -> onToggle()
                    done -> DownloadCoordinator.openFile(context, r)
                    else -> details = !details
                }
            },
            onLongClick = onToggle),
    ) {
        Column(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Glyphs.of(r.category), r.category.folder, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(Plan.middle(r.fileName, if (done) 26 else 24), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (done) size(r.totalBytes) else "${size(r.downloadedBytes)} of ${size(r.totalBytes)}",
                        style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1)
                }
                if (done) {
                    IconButton(onClick = { DownloadCoordinator.shareFile(context, r) }) { Icon(Glyphs.Share, "Share") }
                    IconButton(onClick = onDelete) { Icon(EngineIcons.Delete, "Delete") }
                } else {
                    if (r.totalBytes > 0) Text("${(r.progress * 100).toInt()}%", style = MaterialTheme.typography.titleLarge)
                    if (r.running) IconButton(onClick = { DownloadCoordinator.pauseDownload(context, r.id) }) { Icon(Glyphs.Pause, "Pause") }
                    else IconButton(onClick = { DownloadCoordinator.resumeDownload(context, r.id) }) {
                        Icon(if (r.status == DownloadStatus.FAILED) EngineIcons.Refresh else Glyphs.Play,
                            if (r.status == DownloadStatus.FAILED) "Retry" else "Resume")
                    }
                    IconButton(onClick = onCancel) { Icon(EngineIcons.Close, "Cancel") }
                }
            }
            if (!done) {
                SegmentBar(r, Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp).height(8.dp))
                val state = when {
                    r.needsLink -> "Link expired"
                    r.status == DownloadStatus.FAILED -> "Failed: ${r.errorMessage ?: "unknown error"}"
                    r.status == DownloadStatus.PAUSED -> "Paused"
                    r.waitingNetwork -> "Waiting for network"
                    r.status == DownloadStatus.PENDING -> "Queued"
                    else -> r.detail().ifEmpty { "Connecting" }
                }
                Text(state, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall,
                    color = if (r.status == DownloadStatus.FAILED) MaterialTheme.colorScheme.error else muted)
            }
            if (r.status == DownloadStatus.FAILED || (details && !done)) Row(Modifier.horizontalScroll(rememberScrollState())) {
                if (!r.referer.isNullOrBlank()) TextButton(onClick = onRefresh) { Text("Refresh from browser") }
                TextButton(onClick = onEdit) { Text("Edit link") }
                if (r.status == DownloadStatus.FAILED) TextButton(onClick = onRestart) { Text("Restart") }
                TextButton(onClick = onDelete) { Text("Delete") }
            }
            if (details && !done) r.parts.forEachIndexed { i, p ->
                Text("Connection ${i + 1}: ${(p.fill * 100).toInt()}% of ${size((p.length * r.totalBytes).toLong())}",
                    style = MaterialTheme.typography.labelSmall, color = muted)
            }
        }
    }
}

/** IDM-style bar: every part drawn where it sits in the file, so splits simply appear. */
@Composable
private fun SegmentBar(r: DownloadRecord, modifier: Modifier) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val fill = if (r.status == DownloadStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val line = MaterialTheme.colorScheme.outline
    val parts = r.parts
    Canvas(modifier) {
        drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2))
        if (parts.isEmpty()) drawRect(fill, size = Size(size.width * r.progress, size.height))
        parts.forEach { p ->
            drawRect(fill, Offset(size.width * p.start, 0f), Size(size.width * p.length * p.fill, size.height))
            if (p.start > 0f) drawRect(line, Offset(size.width * p.start, 0f), Size(1.dp.toPx(), size.height))
        }
    }
}

@Composable
fun StartedBar(name: String, onDetails: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.inverseSurface) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Download started: ${Plan.middle(name)}", Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onDetails) { Text("Details", color = MaterialTheme.colorScheme.inversePrimary) }
        }
    }
}
