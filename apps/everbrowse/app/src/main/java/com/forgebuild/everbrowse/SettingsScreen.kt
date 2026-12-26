package com.forgebuild.everbrowse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.forgebuild.engine.ui.icons.EngineIcons
import com.forgebuild.everbrowse.core.ThemeChoice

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
            Section("Search")
            ListItem(
                headlineContent = { Text("Search suggestions") },
                supportingContent = { Text("Sends what you type to Google, never web addresses") },
                trailingContent = { Switch(checked = onlineSuggestions, onCheckedChange = onOnlineSuggestions) })
            Section("Your data")
            Entry("History", "Search, remove or clear", onHistory)
            Entry("Backup and restore", "Encrypted backup to a folder you choose", onBackup)
            Section("Background")
            Entry("Keep-alive and permissions", "Stop Android closing your tabs", onKeepAlive)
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
