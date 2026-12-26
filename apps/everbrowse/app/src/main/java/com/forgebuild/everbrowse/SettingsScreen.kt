package com.forgebuild.everbrowse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.forgebuild.engine.ui.icons.EngineIcons
import com.forgebuild.everbrowse.core.ThemeChoice
import com.forgebuild.everbrowse.core.SitePerms
import androidx.compose.runtime.*
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    theme: ThemeChoice,
    version: String,
    onTheme: (ThemeChoice) -> Unit,
    darkenUnsupported: Boolean,
    onDarkenUnsupported: (Boolean) -> Unit,
    onlineSuggestions: Boolean,
    onOnlineSuggestions: (Boolean) -> Unit,
    onHistory: () -> Unit,
    downloadPrompt: Boolean,
    onDownloadPrompt: (Boolean) -> Unit,
    downloadFolder: String,
    onDownloadFolder: (String) -> Unit,
    adblock: Boolean,
    onAdblock: (Boolean) -> Unit,
    scale: Int,
    onScale: (Int) -> Unit,
    permissions: List<Triple<SitePerms.Kind, String, Boolean>>,
    onRevoke: (SitePerms.Kind, String) -> Unit,
    onFlip: (SitePerms.Kind, String, Boolean) -> Unit,
    onBackup: () -> Unit,
    onKeepAlive: () -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState())) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(EngineIcons.ArrowBack, "Back") }
                Text("Settings", style = MaterialTheme.typography.titleLarge)
            }
            Section("Appearance")
            Text("Theme for the app and websites", Modifier.padding(horizontal = 16.dp))
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeChoice.entries.forEach { c ->
                    FilterChip(selected = c == theme, onClick = { onTheme(c) },
                        label = { Text(c.name.lowercase().replaceFirstChar(Char::uppercase)) })
                }
            }
            ListItem(
                headlineContent = { Text("Force dark on websites") },
                supportingContent = { Text("Darkens sites without a dark theme while the app is dark") },
                trailingContent = { Switch(checked = darkenUnsupported, onCheckedChange = onDarkenUnsupported) })
            var slider by remember(scale) { mutableFloatStateOf(scale.toFloat()) }
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Website scale ${slider.toInt()}%", Modifier.weight(1f))
                TextButton(onClick = { slider = 100f; onScale(100) }) { Text("Reset") }
            }
            Slider(slider, { slider = (it / 5).roundToInt() * 5f }, Modifier.padding(horizontal = 16.dp),
                valueRange = 50f..200f, onValueChangeFinished = { onScale(slider.toInt()) })
            Section("Ads and tracking")
            ListItem(
                headlineContent = { Text("Ad blocker") },
                supportingContent = { Text("EasyList, EasyPrivacy and an annoyance list. Some ads, including YouTube video ads, can still appear.") },
                trailingContent = { Switch(checked = adblock, onCheckedChange = onAdblock) })
            Section("Search")
            ListItem(
                headlineContent = { Text("Search suggestions") },
                supportingContent = { Text("Sends what you type to Google, never web addresses") },
                trailingContent = { Switch(checked = onlineSuggestions, onCheckedChange = onOnlineSuggestions) })
            Section("Downloads")
            ListItem(
                headlineContent = { Text("Ask before downloading") },
                supportingContent = { Text("Name, size and place, with Start or Download later") },
                trailingContent = { Switch(checked = downloadPrompt, onCheckedChange = onDownloadPrompt) })
            var folder by remember(downloadFolder) { mutableStateOf(downloadFolder) }
            OutlinedTextField(folder, { folder = it }, label = { Text("Folder inside Download") }, singleLine = true,
                modifier = Modifier.padding(horizontal = 16.dp),
                trailingIcon = { TextButton(onClick = { onDownloadFolder(folder) }) { Text("Save") } })
            Section("Your data")
            Entry("History", "Search, remove or clear", onHistory)
            Entry("Backup and restore", "Encrypted backup to a folder you choose", onBackup)
            Section("Background")
            Entry("Keep-alive and permissions", "Stop Android closing your tabs", onKeepAlive)
            Section("Site permissions")
            Text("Website notifications arrive only while the tab is open here. Android's WebView has no Web Push, " +
                "so closed tabs cannot notify you.", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
            if (permissions.isEmpty()) Entry("No sites yet", "Sites you allow or block are listed here", null)
            permissions.forEach { (kind, origin, allowed) ->
                ListItem(
                    headlineContent = { Text(origin.substringAfter("://")) },
                    supportingContent = { Text(kind.name.lowercase().replaceFirstChar(Char::uppercase) +
                        if (allowed) ": allowed" else ": blocked") },
                    trailingContent = {
                        Row {
                            TextButton(onClick = { onFlip(kind, origin, !allowed) }) { Text(if (allowed) "Block" else "Allow") }
                            TextButton(onClick = { onRevoke(kind, origin) }) { Text("Remove") }
                        }
                    })
            }
            Section("About")
            Entry("EverBrowse", "Version $version", null)
        }
    }
}

@Composable
private fun Section(title: String) = Text(
    title, Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp),
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
private fun Entry(title: String, subtitle: String, onClick: (() -> Unit)?) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
}
