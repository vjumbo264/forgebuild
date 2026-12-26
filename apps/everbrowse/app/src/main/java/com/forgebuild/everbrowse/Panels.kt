package com.forgebuild.everbrowse

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import java.net.URL
import kotlin.system.exitProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class Panel { PROFILES, LIBRARY, BACKUP }

/** Always shows whose session is on screen: account name and Gmail address. */
@Composable
fun ProfileBar(profile: BrowserProfile?, signingIn: Boolean, onClick: () -> Unit, onSignIn: () -> Unit, onCancel: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = when {
                    signingIn -> "Signing in to a profile"
                    profile == null -> "Guest"
                    profile.needsLogin -> "${profile.name} • ${profile.email} (signed out)"
                    else -> "${profile.name} • ${profile.email}"
                },
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
            if (signingIn) TextButton(onClick = onCancel) { Text("Cancel") }
            else if (profile?.needsLogin == true) TextButton(onClick = onSignIn) { Text("Sign in") }
        }
    }
}

@Composable
private fun Avatar(url: String, fallback: String) {
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, url) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                require(url.startsWith("https://"))
                URL(url).openStream().use { BitmapFactory.decodeStream(it).asImageBitmap() }
            }.getOrNull()
        }
    }
    val bitmap = image
    if (bitmap != null) Image(bitmap, null, Modifier.size(40.dp).clip(CircleShape))
    else Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(40.dp)) {
        androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) { Text(fallback.take(1).uppercase()) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfilesSheet(
    profiles: List<BrowserProfile>,
    active: String?,
    onEnter: (String?) -> Unit,
    onAdd: () -> Unit,
    onSignIn: (BrowserProfile) -> Unit,
    onDelete: (BrowserProfile) -> Unit,
    onDismiss: () -> Unit
) {
    var confirm by remember { mutableStateOf<BrowserProfile?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            item {
                Text("Profiles", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { onEnter(null) }) { Text(if (active == null) "Guest (active)" else "Use guest mode") }
            }
            items(profiles, key = { it.id }) { p ->
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Row(Modifier.clickable { onEnter(p.id) }, verticalAlignment = Alignment.CenterVertically) {
                        Avatar(p.avatar, p.name)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.titleMedium)
                            Text(p.email, style = MaterialTheme.typography.bodyMedium)
                            if (p.id == active) Text("Active", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                            if (p.needsLogin) Text("Signed out", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Row {
                        if (p.id == active) TextButton(onClick = { onEnter(null) }) { Text("Close") }
                        else TextButton(onClick = { onEnter(p.id) }) { Text("Enter") }
                        if (p.needsLogin) TextButton(onClick = { onSignIn(p) }) { Text("Sign in") }
                        TextButton(onClick = { confirm = p }) { Text("Delete") }
                    }
                }
            }
            item { Button(onClick = onAdd, modifier = Modifier.padding(vertical = 12.dp)) { Text("Add profile") } }
        }
    }
    confirm?.let { p ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete ${p.name}?") },
            text = { Text("This removes the sign-in, cookies, site data and tabs of ${p.email} from this phone.") },
            confirmButton = { TextButton(onClick = { confirm = null; onDelete(p) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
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
    val rows = remember(version, history, search) {
        if (history) data.history.all().map { Triple(it.title, it.url, it.time) }
        else data.bookmarks.all().map { Triple(it.title, it.url, it.added) }
    }.filter { search.isBlank() || it.first.contains(search, true) || it.second.contains(search, true) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row {
                TextButton(onClick = { history = false }) { Text("Bookmarks") }
                TextButton(onClick = { history = true }) { Text("History") }
                if (history) TextButton(onClick = { data.history.clear(); onChanged() }) { Text("Clear") }
            }
            if (currentUrl != null) Button(onClick = { data.bookmarks.toggle(currentUrl, currentTitle); onChanged() }) {
                Text(if (version >= 0 && data.bookmarks.contains(currentUrl)) "Remove bookmark" else "Bookmark this page")
            }
            OutlinedTextField(search, { search = it }, label = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            LazyColumn(Modifier.heightIn(min = 200.dp)) {
                items(rows) { (title, url, time) ->
                    Row(Modifier.fillMaxWidth().clickable { onOpen(url) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(url, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                        }
                        TextButton(onClick = {
                            if (history) data.history.remove(com.forgebuild.everbrowse.core.data.Visit(url, title, time))
                            else data.bookmarks.remove(url)
                            onChanged()
                        }) { Text("Remove") }
                    }
                }
            }
        }
    }
}

@Composable
private fun PasswordField(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupSheet(version: Int, onPickFolder: () -> Unit, onPickRestore: () -> Unit, onChanged: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var connections by remember { mutableStateOf(DownloadCoordinator.connections) }
    var active by remember { mutableStateOf(DownloadCoordinator.maxActive) }
    val folder = remember(version) { BackupManager.folder(context) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Text("Encrypted backup", style = MaterialTheme.typography.titleLarge)
            Text("If you forget the password, the backup is lost. There is no recovery.", color = MaterialTheme.colorScheme.error)
            Text(folder?.let { "Folder: ${Uri.decode(it.lastPathSegment.orEmpty())}" } ?: "No folder picked")
            TextButton(onClick = onPickFolder) { Text("Pick folder") }
            PasswordField(first, if (BackupManager.enabled(context)) "New password" else "Password") { first = it }
            PasswordField(second, "Repeat password") { second = it }
            Button(
                enabled = folder != null && first.length >= 8 && first == second,
                onClick = {
                    message = "Working"
                    BackupManager.setPassword(context, first.toCharArray()) { message = it; onChanged() }
                    first = ""; second = ""
                }) { Text("Save password (8 characters or more)") }
            TextButton(enabled = BackupManager.enabled(context), onClick = {
                message = "Working"
                BackupManager.backUpNow(context) { message = it; onChanged() }
            }) { Text("Back up now") }
            TextButton(onClick = onPickRestore) { Text("Restore from a backup file") }
            Text(message.ifEmpty { BackupManager.status(context) })

            Text("Downloads", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 16.dp))
            Stepper("Connections per file", connections, 1, 16) { connections = it; DownloadCoordinator.connections = it }
            Stepper("Downloads at once", active, 1, 6) { active = it; DownloadCoordinator.maxActive = it }
        }
    }
}

@Composable
private fun Stepper(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$label: $value", Modifier.weight(1f))
        TextButton(onClick = { onChange((value - 1).coerceAtLeast(min)) }) { Text("Less") }
        TextButton(onClick = { onChange((value + 1).coerceAtMost(max)) }) { Text("More") }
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
