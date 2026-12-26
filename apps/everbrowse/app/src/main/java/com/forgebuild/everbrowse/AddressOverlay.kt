package com.forgebuild.everbrowse

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.forgebuild.engine.ui.icons.EngineIcons
import com.forgebuild.everbrowse.app.BrowserData
import com.forgebuild.everbrowse.core.Suggest
import com.forgebuild.everbrowse.core.Suggestion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What shows under the focused address bar. [page] is the open page's title and link, if any. */
@Composable
fun AddressOverlay(
    query: String,
    page: Pair<String, String>?,
    data: BrowserData,
    onOpen: (String) -> Unit,
    onFill: (String) -> Unit,
) {
    val context = LocalContext.current
    var local by remember { mutableStateOf(emptyList<Suggestion>()) }
    var online by remember { mutableStateOf(emptyList<String>()) }
    // A new keystroke cancels the older effect, so late answers are dropped.
    LaunchedEffect(query) {
        local = withContext(Dispatchers.Default) {
            Suggest.local(query, data.history.all(), data.bookmarks.all(), System.currentTimeMillis())
        }
        if (!data.settings.onlineSuggestions || !Suggest.sendable(query)) {
            online = emptyList()
            return@LaunchedEffect
        }
        delay(200)
        online = withContext(Dispatchers.IO) { Suggest.online(query) }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        LazyColumn {
            if (page != null && query.isEmpty()) item {
                val (title, url) = page
                ListItem(
                    leadingContent = { Icon(EngineIcons.Language, null) },
                    headlineContent = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(url, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                Row(Modifier.padding(horizontal = 8.dp)) {
                    IconButton(onClick = { onFill(url) }) { Icon(Glyphs.Edit, "Edit address") }
                    TextButton(onClick = {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Link", url))
                    }) { Text("Copy link") }
                    TextButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
                        context.startActivity(Intent.createChooser(send, "Share link"))
                    }) { Text("Share") }
                }
                HorizontalDivider()
            }
            items(local) { s ->
                ListItem(
                    modifier = Modifier.clickable { onOpen(s.url) },
                    leadingContent = { Icon(if (s.bookmarked) EngineIcons.Home else EngineIcons.Language, null) },
                    headlineContent = { Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(s.url, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    trailingContent = { Fill { onFill(s.url) } })
            }
            items(online) { text ->
                ListItem(
                    modifier = Modifier.clickable { onOpen(text) },
                    leadingContent = { Icon(EngineIcons.Search, null) },
                    headlineContent = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    trailingContent = { Fill { onFill(text) } })
            }
        }
    }
}

@Composable
private fun Fill(onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(EngineIcons.ArrowBack, "Put in address bar", Modifier.graphicsRotate()) }
}

private fun Modifier.graphicsRotate() = this.then(Modifier.rotate(45f))
