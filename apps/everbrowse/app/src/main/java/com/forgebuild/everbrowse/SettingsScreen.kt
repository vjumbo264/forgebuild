package com.forgebuild.everbrowse

import androidx.activity.compose.BackHandler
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
import com.forgebuild.everbrowse.ui.*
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
            Column(Modifier.padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Group("Appearance") {
                    Text("Theme for the app and websites", Modifier.padding(start = 16.dp, top = 8.dp),
                        style = MaterialTheme.typography.bodyLarge)
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeChoice.entries.forEach { c ->
                            FilterChip(selected = c == theme, onClick = { onTheme(c) },
                                label = { Text(c.name.lowercase().replaceFirstChar(Char::uppercase)) })
                        }
                    }
                    SwitchItem("Force dark on websites", "Darkens sites without a dark theme while the app is dark",
                        darkenUnsupported, onDarkenUnsupported)
                    var slider by remember(scale) { mutableFloatStateOf(scale.toFloat()) }
                    Item("Website scale ${slider.toInt()}%") { TextButton(onClick = { slider = 100f; onScale(100) }) { Text("Reset") } }
                    Slider(slider, { slider = (it / 5).roundToInt() * 5f }, Modifier.padding(horizontal = 16.dp),
                        valueRange = 50f..200f, onValueChangeFinished = { onScale(slider.toInt()) })
                }
                Group("Browsing") {
                    SwitchItem("Ad blocker", "Some ads, including YouTube video ads, can still appear.", adblock, onAdblock)
                    SwitchItem("Search suggestions", "Sends what you type to Google, never web addresses",
                        onlineSuggestions, onOnlineSuggestions)
                }
                Group("Downloads") {
                    SwitchItem("Ask before downloading", "Name, size and place, with Start or Download later",
                        downloadPrompt, onDownloadPrompt)
                    var limit by remember { mutableIntStateOf(DownloadCoordinator.retryLimit) }
                    Item("Retry limit", "Failed tries in a row before a download stops")
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(-1 to "Unlimited", 10 to "10", 50 to "50", 200 to "200").forEach { (value, label) ->
                            FilterChip(limit == value, { limit = value; DownloadCoordinator.retryLimit = value }, { Text(label) })
                        }
                    }
                    var folder by remember(downloadFolder) { mutableStateOf(downloadFolder) }
                    OutlinedTextField(folder, { folder = it }, label = { Text("Folder inside Download") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        trailingIcon = { TextButton(onClick = { onDownloadFolder(folder) }) { Text("Save") } })
                }
                Group("Your data") {
                    Item("History", "Search, remove or clear", onHistory)
                    Item("Backup and restore", "Encrypted backup to a folder you choose", onBackup)
                }
                Group("Background") {
                    Item("Keep-alive and permissions", "Stop Android closing your tabs", onKeepAlive)
                }
                Group("Site permissions") {
                    if (permissions.isEmpty()) Item("No sites yet", "Sites you allow or block are listed here")
                    permissions.forEach { (kind, origin, allowed) ->
                        Item(origin.substringAfter("://"), kind.name.lowercase().replaceFirstChar(Char::uppercase) +
                            if (allowed) ": allowed" else ": blocked") {
                            Row {
                                TextButton(onClick = { onFlip(kind, origin, !allowed) }) { Text(if (allowed) "Block" else "Allow") }
                                TextButton(onClick = { onRevoke(kind, origin) }) { Text("Remove") }
                            }
                        }
                    }
                    Text("Website notifications arrive only while the tab is open here.",
                        Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Group("About") { Item("EverBrowse", "Version $version") }
            }
        }
    }
}
