package com.forgebuild.everbrowse

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.forgebuild.engine.ui.icons.EngineIcons
import com.forgebuild.everbrowse.app.Favicons
import com.forgebuild.everbrowse.core.Site
import com.forgebuild.everbrowse.ui.*

@Composable
fun HomePageView(
    sites: List<Site>,
    onSearch: (String) -> Unit,
    onPin: (Site) -> Unit,
    onUnpin: (Site) -> Unit,
    onMove: (Site, Int) -> Unit,
    onRemove: (Site) -> Unit,
    onOpenKeepAlive: () -> Unit,
    needsKeepAliveSetup: Boolean,
    modifier: Modifier = Modifier,
) {
    var input by remember { mutableStateOf("") }
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Image(painterResource(R.drawable.splash_compass), null, Modifier.size(56.dp))
                Text("EverBrowse", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
            }
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(EngineIcons.Search, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.weight(1f)) {
                        if (input.isEmpty()) Text("Search the web", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        BasicTextField(
                            input, { input = it }, Modifier.fillMaxWidth(), singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { if (input.isNotBlank()) { onSearch(input.trim()); input = "" } }))
                    }
                }
            }
            if (sites.isEmpty()) EmptyState(EngineIcons.Search, "Nothing here yet", "Sites you visit will appear here.")
            else Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.large) {
                Column(Modifier.padding(8.dp)) {
                    sites.chunked(4).forEach { row ->
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { site ->
                                Box(Modifier.weight(1f)) { Tile(site, onSearch, onPin, onUnpin, onMove, onRemove) }
                            }
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            if (needsKeepAliveSetup) FilledTonalButton(onClick = onOpenKeepAlive) { Text("Finish background setup") }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tile(
    site: Site,
    onOpen: (String) -> Unit,
    onPin: (Site) -> Unit,
    onUnpin: (Site) -> Unit,
    onMove: (Site, Int) -> Unit,
    onRemove: (Site) -> Unit,
) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val icon = remember(site) { Favicons.load(context, site.host)?.asImageBitmap() }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = { onOpen(site.url) }, onLongClick = { menu = true }).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.size(52.dp)) {
            Box(contentAlignment = Alignment.Center) {
                if (icon != null) Image(icon, null, Modifier.size(28.dp))
                else if (site.host.firstOrNull()?.isDigit() == true) Icon(EngineIcons.Language, null)
                else Text(site.host.removePrefix("www.").take(1).uppercase(), style = MaterialTheme.typography.titleLarge)
            }
        }
        Text(site.title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
        DropdownMenu(menu, { menu = false }) {
            fun item(label: String, action: () -> Unit): @Composable () -> Unit =
                { DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() }) }
            if (site.pinned) {
                item("Unpin") { onUnpin(site) }()
                item("Move earlier") { onMove(site, -1) }()
                item("Move later") { onMove(site, 1) }()
            } else item("Pin") { onPin(site) }()
            item("Remove") { onRemove(site) }()
        }
    }
}
