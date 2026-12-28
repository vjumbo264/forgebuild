package com.forgebuild.everbrowse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.forgebuild.engine.ui.icons.EngineIcons
import com.forgebuild.everbrowse.core.download.Category
import com.forgebuild.everbrowse.core.download.Plan
import com.forgebuild.everbrowse.core.download.Link
import com.forgebuild.everbrowse.ui.*

private enum class Filter(val label: String) { ALL("All"), ACTIVE("Active"), DONE("Done"), FAILED("Failed") }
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

    var searching by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    BackHandler {
        when {
            selected.isNotEmpty() -> selected = emptySet()
            searching -> { searching = false; search = "" }
            else -> onClose()
        }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))) {
            Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (selected.isEmpty()) {
                    IconButton(onClick = onClose) { Icon(EngineIcons.ArrowBack, "Back") }
                    Text("Downloads", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).padding(start = 4.dp))
                    IconButton(onClick = { searching = !searching; if (!searching) search = "" }) {
                        Icon(EngineIcons.Search, "Search downloads")
                    }
                    Box {
                        IconButton(onClick = { sorting = true }) { Icon(Glyphs.Sort, "Sort by ${sort.label}") }
                        DropdownMenu(sorting, { sorting = false }) {
                            Sort.entries.forEach { o ->
                                DropdownMenuItem(text = { Text(o.label) }, onClick = { sort = o; sorting = false },
                                    trailingIcon = { RadioButton(sort == o, null) })
                            }
                        }
                    }
                    IconButton(onClick = { DownloadCoordinator.openDownloadsFolder(context) }) { Icon(EngineIcons.Folder, "Open folder") }
                } else {
                    IconButton(onClick = { selected = emptySet() }) { Icon(EngineIcons.Close, "Clear selection") }
                    Text("${selected.size} selected", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { selected = shown.map { it.id }.toSet() }) { Text("Select all") }
                }
            }
            if (searching) Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).height(48.dp)
            ) {
                Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(EngineIcons.Search, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (search.isEmpty()) Text("Search downloads", style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        BasicTextField(
                            value = search,
                            onValueChange = { search = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary)
                        )
                    }
                    if (search.isNotEmpty()) IconButton(onClick = { search = "" }) {
                        Icon(EngineIcons.Close, "Clear search", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Chips {
                Filter.entries.forEach { f -> FilterChip(filter == f, { filter = f }, { Text(f.label) }) }
                Category.entries.forEach { c ->
                    FilterChip(category == c, { category = if (category == c) null else c }, { Text(c.folder) })
                }
            }
            if (shown.isEmpty()) {
                EmptyState(EngineIcons.Download, if (records.isEmpty()) "No downloads yet" else "Nothing matches",
                    if (records.isEmpty()) "Files you download will show up here." else "Try another filter or search.",
                    Modifier.weight(1f).fillMaxWidth())
            } else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(shown, key = { it.id }) { r ->
                    DownloadCard(r, r.id in selected, selected.isNotEmpty(), { toggle(r.id) },
                        onDelete = { deleting = listOf(r) }, onCancel = { cancelling = r },
                        onEdit = { editing = r }, onRestart = { restarting = r }, onRefresh = { onRefreshFromBrowser(r) })
                }
            }
            if (selected.isNotEmpty()) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.fillMaxWidth().padding(4.dp), Arrangement.SpaceEvenly) {
                    SelectionAction(Glyphs.Pause, "Pause") {
                        chosen.filter { it.running }.forEach { DownloadCoordinator.pauseDownload(context, it.id) }
                    }
                    SelectionAction(Glyphs.Play, "Resume") {
                        chosen.filter { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED }
                            .forEach { DownloadCoordinator.resumeDownload(context, it.id) }
                    }
                    SelectionAction(Glyphs.Share, "Share") {
                        DownloadCoordinator.shareFiles(context, chosen.filter { it.status == DownloadStatus.COMPLETED })
                    }
                    SelectionAction(EngineIcons.Delete, "Delete") { deleting = chosen }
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
        ChoiceDialog(if (list.size == 1) "Delete this download?" else "Delete ${list.size} downloads?",
            "Unfinished downloads lose their partial data either way.",
            listOf(Choice("Remove from list") { delete(false) }, Choice("Also delete the file", true) { delete(true) }),
            { deleting = emptyList() })
    }
    cancelling?.let { r ->
        AppDialog("Cancel this download?", "The part already downloaded is deleted.", "Cancel download",
            { DownloadCoordinator.cancelDownload(context, r.id); cancelling = null }, { cancelling = null }, destructive = true)
    }
    restarting?.let { r ->
        AppDialog("Start over?", "The part already downloaded is deleted and the file is fetched again.", "Start over",
            { DownloadCoordinator.restart(context, r.id); restarting = null }, { restarting = null }, destructive = true)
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
private fun SelectionAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(Modifier.widthIn(min = 72.dp).clickable(onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null)
        Text(label, style = MaterialTheme.typography.labelMedium)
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
                    // An unfinished download gets the full width for its name; its buttons sit below.
                    Text(Plan.middle(r.fileName, if (done) 26 else 36), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (done) size(r.totalBytes) else "${size(r.downloadedBytes)} of ${size(r.totalBytes)}",
                        style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1)
                }
                // While selecting, the bar at the bottom is the only place to act.
                if (done && !selecting) {
                    IconButton(onClick = { DownloadCoordinator.shareFile(context, r) }) { Icon(Glyphs.Share, "Share") }
                    IconButton(onClick = onDelete) { Icon(EngineIcons.Delete, "Delete") }
                }
            }
            if (!done) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (r.totalBytes > 0) "${(r.progress * 100).toInt()}%" else "",
                    Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                if (r.running) IconButton(onClick = { DownloadCoordinator.pauseDownload(context, r.id) }) { Icon(Glyphs.Pause, "Pause") }
                else IconButton(onClick = { DownloadCoordinator.resumeDownload(context, r.id) }) {
                    Icon(if (r.status == DownloadStatus.FAILED) EngineIcons.Refresh else Glyphs.Play,
                        if (r.status == DownloadStatus.FAILED) "Retry" else "Resume")
                }
                IconButton(onClick = onCancel) { Icon(EngineIcons.Close, "Cancel") }
            }
            if (!done) {
                ConnectionBar(
                    parts = r.parts,
                    progress = r.progress,
                    failed = r.status == DownloadStatus.FAILED,
                    paused = r.status == DownloadStatus.PAUSED,
                    waiting = r.waitingNetwork,
                    retrying = r.retrying,
                    modifier = Modifier.fillMaxWidth().padding(end = 8.dp).height(18.dp)
                )
                val state = when {
                    r.needsLink -> "Link expired"
                    r.status == DownloadStatus.FAILED -> "Failed: ${r.errorMessage ?: "unknown error"}"
                    r.status == DownloadStatus.PAUSED -> "Paused"
                    r.waitingNetwork -> "Waiting for network"
                    r.retrying -> "Retrying: " + (r.retryReason ?: "the connection closed")
                    r.status == DownloadStatus.PENDING -> "Queued"
                    else -> r.detail().ifEmpty { "Connecting" }
                }
                val stateColor = when {
                    r.status == DownloadStatus.FAILED || r.needsLink -> MaterialTheme.colorScheme.error
                    r.waitingNetwork || r.retrying -> MaterialTheme.colorScheme.tertiary
                    else -> muted
                }
                Text(state, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = stateColor)
            }
            if (r.status == DownloadStatus.FAILED || (details && !done)) Row(Modifier.horizontalScroll(rememberScrollState())) {
                if (!r.referer.isNullOrBlank()) TextButton(onClick = onRefresh) { Text("Refresh from browser") }
                TextButton(onClick = onEdit) { Text("Edit link") }
                if (r.status == DownloadStatus.FAILED) TextButton(onClick = onRestart) { Text("Restart") }
                TextButton(onClick = onDelete) { Text("Delete") }
            }
            if (!done && r.parts.isNotEmpty()) TextButton(
                onClick = { details = !details },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 40.dp)
            ) {
                Text(if (details) "Hide connections" else "Connections (${r.parts.count { it.link != Link.IDLE }} active)")
            }
            if (details && !done) {
                HorizontalDivider(
                    modifier = Modifier.padding(end = 8.dp, bottom = 6.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                )
                r.parts.sortedBy { it.start }.forEachIndexed { i, p ->
                    val doing = when {
                        p.fill >= 1f -> "Done"
                        !r.running -> "Stopped"
                        p.link == Link.CONNECTING -> "Connecting"
                        p.link == Link.RECEIVING -> "Receiving"
                        p.link == Link.RETRYING -> "Retrying"
                        else -> "Waiting"
                    }
                    val doingColor = when {
                        p.fill >= 1f -> MaterialTheme.colorScheme.primary
                        p.link == Link.RETRYING -> MaterialTheme.colorScheme.tertiary
                        else -> muted
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, bottom = 4.dp)) {
                        Text("Part ${i + 1}", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                        Text("${(p.fill * 100).toInt()}% of ${size((p.length * r.totalBytes).toLong())}",
                            Modifier.weight(2f), style = MaterialTheme.typography.labelMedium, color = muted)
                        Text(doing, style = MaterialTheme.typography.labelMedium, color = doingColor)
                    }
                }
            }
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
