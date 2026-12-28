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
import com.forgebuild.everbrowse.ui.*
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    // Ticks so that "3 min ago" stays true while the page is open.
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(20_000); value = System.currentTimeMillis() }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(EngineIcons.ArrowBack, "Back") }
                Text("Profiles", style = MaterialTheme.typography.titleLarge)
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Group {
                        Row(
                            Modifier.clickable { onEnter(null) }.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("G", style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer)
                                }
                            }
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text("Guest", style = MaterialTheme.typography.titleMedium)
                                Text(tabs(tabCount(null)) + if (active == null) " • Active" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                itemsIndexed(profiles, key = { _, p -> p.id }) { index, p ->
                    Group {
                        Row(Modifier.clickable { onEnter(p.id) }.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Avatar(p.avatar, p.name)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(p.email, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text((if (p.id == active) "In use now" else LastUsed.label(p.lastUsed, now)) + " • " + tabs(tabCount(p.id)),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                val badges = listOfNotNull(
                                    "Last used".takeIf { index == 0 && p.lastUsed > 0 },
                                    "Signed out".takeIf { p.needsLogin })
                                if (badges.isNotEmpty()) Text(badges.joinToString(" • "),
                                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                if (p.needsLogin) FilledTonalButton(onClick = { onSignIn(p) }) { Text("Sign in") }
                            }
                            var menu by remember { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { menu = true }) { Icon(Glyphs.More, "More for ${p.name}") }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem(text = { Text(if (p.id == active) "Close profile" else "Enter") },
                                        onClick = { menu = false; onEnter(if (p.id == active) null else p.id) })
                                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; confirm = p })
                                }
                            }
                        }
                    }
                }
            }
            Button(onClick = onAdd, Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 48.dp)) { Text("Add profile") }
        }
    }
    confirm?.let { p ->
        AppDialog("Delete ${p.name}?", "This removes the sign-in, cookies, site data and tabs of ${p.email} from this phone.",
            "Delete", { confirm = null; onDelete(p) }, { confirm = null }, dismiss = "Cancel", destructive = true)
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
