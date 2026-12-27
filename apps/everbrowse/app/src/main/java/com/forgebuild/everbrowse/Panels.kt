package com.forgebuild.everbrowse

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import com.forgebuild.engine.ui.icons.EngineIcons
import com.forgebuild.everbrowse.ui.*

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.forgebuild.everbrowse.app.BackupManager
import com.forgebuild.everbrowse.app.BrowserData
import com.forgebuild.everbrowse.core.data.BrowserProfile
import kotlin.system.exitProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class Panel { PROFILES, LIBRARY, BACKUP }

/** Shown only when the session needs attention: signing in, or signed out. */
@Composable
fun ProfileNotice(profile: BrowserProfile?, signingIn: Boolean, onSignIn: () -> Unit, onCancel: () -> Unit) {
    if (!signingIn && profile?.needsLogin != true) return
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (signingIn) "Signing in to a profile" else "${profile?.name} is signed out",
                Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (signingIn) TextButton(onClick = onCancel) { Text("Cancel") }
            else TextButton(onClick = onSignIn) { Text("Sign in") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibrarySheet(
    data: BrowserData,
    version: Int,
    currentUrl: String?,
    currentTitle: String,
    onChanged: () -> Unit,
    onOpen: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var history by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var clearing by remember { mutableStateOf(false) }
    val rows = remember(version, history, search) {
        if (history) data.history.all().map { Triple(it.title, it.url, it.time) }
        else data.bookmarks.all().map { Triple(it.title, it.url, it.added) }
    }.filter { search.isBlank() || it.first.contains(search, true) || it.second.contains(search, true) }
    ScreenScaffold("Library", onDismiss, scroll = false, actions = {
        if (history) TextButton(onClick = { clearing = true }) { Text("Clear") }
    }) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            listOf(false to "Bookmarks", true to "History").forEachIndexed { i, (value, label) ->
                SegmentedButton(history == value, { history = value }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
            }
        }
        OutlinedTextField(search, { search = it }, placeholder = { Text("Search") }, singleLine = true,
            shape = CircleShape, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
        if (currentUrl != null && !history) FilledTonalButton(
            onClick = { data.bookmarks.toggle(currentUrl, currentTitle); onChanged() },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 48.dp),
        ) { Text(if (version >= 0 && data.bookmarks.contains(currentUrl)) "Remove bookmark" else "Bookmark this page") }
        if (rows.isEmpty()) EmptyState(EngineIcons.Search,
            if (search.isNotBlank()) "Nothing matches" else if (history) "No history yet" else "No bookmarks yet",
            if (search.isNotBlank()) "Try other words." else if (history) "Pages you visit appear here." else "Save a page to find it again here.")
        LazyColumn(Modifier.weight(1f)) {
            items(rows) { (title, url, time) ->
                Item(title.ifBlank { url }, url.substringAfter("://"), { onOpen(url) }) {
                    IconButton(onClick = {
                        if (history) data.history.remove(com.forgebuild.everbrowse.core.data.Visit(url, title, time))
                        else data.bookmarks.remove(url)
                        onChanged()
                    }) { Icon(EngineIcons.Close, "Remove") }
                }
            }
        }
    }
    if (clearing) AppDialog("Clear all history?", "This removes every visited page from the list.", "Clear history",
        { data.history.clear(); data.sites.historyCleared(); onChanged(); clearing = false }, { clearing = false }, destructive = true)
}

@Composable
private fun PasswordField(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth())
}

@Composable
fun BackupSheet(version: Int, onPickFolder: () -> Unit, onPickRestore: () -> Unit, onChanged: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    val folder = remember(version) { BackupManager.folder(context) }
    ScreenScaffold("Encrypted backup", onDismiss) {
        Column(Modifier.padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Text("If you forget the password, the backup is lost. There is no recovery.", Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            }
            Group("Folder") {
                Item(folder?.let { Uri.decode(it.lastPathSegment.orEmpty()).substringAfter(':') } ?: "No folder picked",
                    "Where the backup file is written") { TextButton(onClick = onPickFolder) { Text("Pick folder") } }
            }
            Group("Password") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PasswordField(first, if (BackupManager.enabled(context)) "New password" else "Password") { first = it }
                    PasswordField(second, "Repeat password") { second = it }
                    Button(
                        enabled = folder != null && first.length >= 8 && first == second,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        onClick = {
                            message = "Working"
                            BackupManager.setPassword(context, first.toCharArray()) { message = it; onChanged() }
                            first = ""; second = ""
                        }) { Text("Save password") }
                    Text("At least 8 characters.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Group("Backup") {
                Item(message.ifEmpty { BackupManager.status(context) })
                Item("Back up now", if (BackupManager.enabled(context)) null else "Save a password first",
                    if (BackupManager.enabled(context)) ({
                        message = "Working"
                        BackupManager.backUpNow(context) { message = it; onChanged() }
                    }) else null)
                Item("Restore from a backup file", onClick = onPickRestore)
            }
        }
    }
}

@Composable
fun RestoreDialog(file: Uri, onClose: () -> Unit) {
    val context = LocalContext.current
    var password by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("This replaces the profiles, logins, tabs, bookmarks and history on this phone.") }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("Restore backup") },
        text = { Column { Text(message); PasswordField(password, "Backup password") { password = it } } },
        confirmButton = {
            TextButton(enabled = !busy && password.isNotEmpty(), onClick = {
                busy = true
                message = "Checking the backup"
                BackupManager.restore(context, file, password.toCharArray()) { ok, text ->
                    message = text
                    // Exit so that nothing overwrites the restored data; it is applied at next start.
                    if (ok) {
                        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ exitProcess(0) }, 2000)
                    } else busy = false
                }
            }) { Text("Restore") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Cancel") } })
}
