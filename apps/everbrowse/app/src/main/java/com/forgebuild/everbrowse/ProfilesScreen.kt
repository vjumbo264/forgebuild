package com.forgebuild.everbrowse

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.forgebuild.engine.ui.icons.EngineIcons
import com.forgebuild.everbrowse.core.LastUsed
import com.forgebuild.everbrowse.core.data.BrowserProfile
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [profiles] arrive most recently used first. */
@Composable
fun ProfilesScreen(
    profiles: List<BrowserProfile>,
    active: String?,
    tabCount: (String?) -> Int,
    onEnter: (String?) -> Unit,
    onAdd: () -> Unit,
    onSignIn: (BrowserProfile) -> Unit,
    onDelete: (BrowserProfile) -> Unit,
    onClose: () -> Unit,
) {
    var confirm by remember { mutableStateOf<BrowserProfile?>(null) }
    BackHandler(onBack = onClose)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        LazyColumn(
            Modifier.statusBarsPadding().navigationBarsPadding(),
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(EngineIcons.ArrowBack, "Back") }
                    Text("Profiles", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    Button(onClick = onAdd) { Text("Add profile") }
                }
            }
            item {
                OutlinedCard(onClick = { onEnter(null) }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Guest", style = MaterialTheme.typography.titleMedium)
                            Text(tabs(tabCount(null)), style = MaterialTheme.typography.bodySmall)
                        }
                        if (active == null) Text("Active", color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            itemsIndexed(profiles, key = { _, p -> p.id }) { index, p ->
                Card(onClick = { onEnter(p.id) }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(p.avatar, p.name)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(p.email, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(LastUsed.label(p.lastUsed, System.currentTimeMillis()) + " • " + tabs(tabCount(p.id)),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val badges = listOfNotNull(
                                "Last used".takeIf { index == 0 && p.lastUsed > 0 },
                                "Active".takeIf { p.id == active }, "Signed out".takeIf { p.needsLogin })
                            if (badges.isNotEmpty()) Text(badges.joinToString(" • "),
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            if (p.needsLogin) TextButton(onClick = { onSignIn(p) }) { Text("Sign in") }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            if (p.id == active) TextButton(onClick = { onEnter(null) }) { Text("Close") }
                            else TextButton(onClick = { onEnter(p.id) }) { Text("Enter") }
                            IconButton(onClick = { confirm = p }) { Icon(EngineIcons.Delete, "Delete ${p.name}") }
                        }
                    }
                }
            }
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

private fun tabs(n: Int) = if (n == 1) "1 tab" else "$n tabs"

@Composable
private fun Avatar(url: String, name: String) {
    val image by produceState<ImageBitmap?>(null, url) {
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
        Box(contentAlignment = Alignment.Center) { Text(name.take(1).uppercase()) }
    }
}
