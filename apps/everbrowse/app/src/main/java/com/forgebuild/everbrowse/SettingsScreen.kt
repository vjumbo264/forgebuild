package com.forgebuild.everbrowse

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.forgebuild.engine.ui.icons.EngineIcons
import com.forgebuild.everbrowse.core.SitePerms
import com.forgebuild.everbrowse.core.ThemeChoice
import com.forgebuild.everbrowse.ui.*
import kotlin.math.roundToInt

private fun permissionLabel(kind: SitePerms.Kind): String = when (kind) {
    SitePerms.Kind.NOTIFICATIONS -> "Notifications"
    SitePerms.Kind.CAMERA -> "Camera"
    SitePerms.Kind.MICROPHONE -> "Microphone"
    SitePerms.Kind.LOCATION -> "Location"
    SitePerms.Kind.CLIPBOARD_READ -> "Clipboard read"
    SitePerms.Kind.MIDI -> "MIDI devices"
    SitePerms.Kind.PROTECTED_MEDIA -> "Protected media"
}

@Composable
fun SettingsScreen(
    theme: ThemeChoice,
    version: String,
    onTheme: (ThemeChoice) -> Unit,
    darkenUnsupported: Boolean,
    onDarkenUnsupported: (Boolean) -> Unit,
    onlineSuggestions: Boolean,
    onOnlineSuggestions: (Boolean) -> Unit,
    autoplay: Boolean,
    onAutoplay: (Boolean) -> Unit,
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
    hasCrashReport: Boolean,
    onCopyCrashReport: () -> Unit,
    onClearCrashReport: () -> Unit,
    onBackup: () -> Unit,
    onKeepAlive: () -> Unit,
    onClose: () -> Unit,
) {
    ScreenScaffold("Settings", onClose) {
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
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                SwitchItem("Force dark on websites", "Darkens sites without a dark theme while the app is dark",
                    darkenUnsupported, onDarkenUnsupported)
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                var slider by remember(scale) { mutableFloatStateOf(scale.toFloat()) }
                Item("Website scale ${slider.toInt()}%") { TextButton(onClick = { slider = 100f; onScale(100) }) { Text("Reset") } }
                Slider(slider, { slider = (it / 5).roundToInt() * 5f }, Modifier.padding(horizontal = 16.dp),
                    valueRange = 50f..200f, onValueChangeFinished = { onScale(slider.toInt()) })
            }
            Group("Browsing") {
                SwitchItem("Ad blocker", "Some ads, including YouTube video ads, can still appear.", adblock, onAdblock)
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                SwitchItem("Autoplay media", "Let websites play audio and video without a tap first", autoplay, onAutoplay)
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                SwitchItem("Search suggestions", "Sends what you type to Google, never web addresses",
                    onlineSuggestions, onOnlineSuggestions)
            }
            Group("Downloads") {
                SwitchItem("Ask before downloading", "Name, size and place, with Start or Download later",
                    downloadPrompt, onDownloadPrompt)
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                var limit by remember { mutableIntStateOf(DownloadCoordinator.retryLimit) }
                Item("Retry limit", "Failed tries in a row before a download stops")
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(-1 to "Unlimited", 10 to "10", 50 to "50", 200 to "200").forEach { (value, label) ->
                        FilterChip(limit == value, { limit = value; DownloadCoordinator.retryLimit = value }, { Text(label) })
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                var connections by remember { mutableIntStateOf(DownloadCoordinator.connections) }
                Stepper("Connections per file", connections, 1, 16) { connections = it; DownloadCoordinator.connections = it }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                var active by remember { mutableIntStateOf(DownloadCoordinator.maxActive) }
                Stepper("Downloads at once", active, 1, 6) { active = it; DownloadCoordinator.maxActive = it }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                var editFolder by remember { mutableStateOf(false) }
                Item("Folder", "Download/$downloadFolder", { editFolder = true })
                if (editFolder) {
                    var folder by remember { mutableStateOf(downloadFolder) }
                    AlertDialog(
                        onDismissRequest = { editFolder = false },
                        title = { Text("Folder inside Download") },
                        text = { OutlinedTextField(folder, { folder = it }, singleLine = true) },
                        confirmButton = { Button(onClick = { onDownloadFolder(folder); editFolder = false }) { Text("Save") } },
                        dismissButton = { TextButton(onClick = { editFolder = false }) { Text("Cancel") } })
                }
            }
            Group("Your data") {
                Item("History", "Search, remove or clear", onHistory)
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                Item("Backup and restore", "Encrypted backup to a folder you choose", onBackup)
            }
            Group("Background") {
                Item("Keep-alive and permissions", "Stop Android closing your tabs", onKeepAlive)
            }
            Group("Site permissions") {
                if (permissions.isEmpty()) Item("No sites yet", "Sites you allow or block are listed here")
                permissions.forEach { (kind, origin, allowed) ->
                    Item(
                        origin.substringAfter("://"),
                        permissionLabel(kind) + if (allowed) ": allowed" else ": blocked"
                    ) {
                        Row {
                            TextButton(onClick = { onFlip(kind, origin, !allowed) }) { Text(if (allowed) "Block" else "Allow") }
                            TextButton(onClick = { onRevoke(kind, origin) }) { Text("Remove") }
                        }
                    }
                }
                Text(
                    "Shared across signed-in profiles. Guest tabs remember nothing. Website notifications arrive while the tab is open; Web Push is unavailable in Android System WebView.",
                    Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Group("Diagnostics") {
                Item(
                    "Copy last crash report",
                    if (hasCrashReport) "Stack trace only, with links, tokens, and accounts stripped" else "No crash recorded"
                ) {
                    Row {
                        TextButton(onClick = onCopyCrashReport, enabled = hasCrashReport) { Text("Copy") }
                        if (hasCrashReport) {
                            TextButton(onClick = onClearCrashReport) { Text("Clear") }
                        }
                    }
                }
            }
            Group("About") { Item("EverBrowse", "Version $version") }
        }
    }
}

@Composable
private fun Stepper(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    Item(label) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton({ onChange(value - 1) }, enabled = value > min) { Icon(Glyphs.Minus, "Fewer") }
            Text("$value", Modifier.widthIn(min = 32.dp), style = MaterialTheme.typography.titleMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            FilledTonalIconButton({ onChange(value + 1) }, enabled = value < max) { Icon(EngineIcons.Add, "More") }
        }
    }
}
