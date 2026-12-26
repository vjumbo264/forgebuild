package com.forgebuild.everbrowse.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.forgebuild.engine.ui.icons.EngineIcons

/** Thumb-reach actions, so the address field gets the whole width of the screen. */
@Composable
fun BrowserBottomBar(
    tabCount: Int,
    atHome: Boolean,
    downloading: Int,
    onHome: () -> Unit,
    onNewTab: () -> Unit,
    onDownloads: () -> Unit,
    onMenu: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.navigationBarsPadding().height(56.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            IconButton(onClick = onHome) {
                Icon(EngineIcons.Home, "Home page", tint = if (atHome) scheme.primary else scheme.onSurfaceVariant)
            }
            IconButton(onClick = onNewTab) { Icon(EngineIcons.Add, "New tab", tint = scheme.onSurfaceVariant) }
            BadgedBox(badge = { if (downloading > 0) Badge { Text("$downloading") } }) {
                IconButton(onClick = onDownloads) { Icon(EngineIcons.Download, "Open downloads", tint = scheme.onSurfaceVariant) }
            }
            BadgedBox(badge = { if (tabCount > 1) Badge(containerColor = scheme.primary, contentColor = scheme.onPrimary) { Text("$tabCount") } }) {
                IconButton(onClick = onMenu) { Icon(EngineIcons.Menu, "Menu and tabs") }
            }
        }
    }
}
