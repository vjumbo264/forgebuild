package com.forgebuild.everbrowse

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import com.forgebuild.everbrowse.ui.SwitchItem

import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.forgebuild.engine.ui.icons.EngineIcons
import com.forgebuild.engine.ui.theme.SpacingTokens

@Composable
fun TabsDrawerSheet(
    tabs: List<BrowserTab>,
    activeTabIndex: Int,
    isDesktop: Boolean,
    onSelectTab: (Int) -> Unit,
    onCloseTab: (Int) -> Unit,
    onNewTab: () -> Unit,
    onCloseAllTabs: () -> Unit,
    onToggleDesktopMode: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSettings: () -> Unit,
    /** Whether this site may be darkened; null when the question does not arise. */
    darkenSite: Boolean?,
    onToggleDarken: () -> Unit,
    adblockSite: Boolean?,
    onToggleAdblock: () -> Unit,
    onOpenPanel: (Panel) -> Unit,
    onCloseDrawer: () -> Unit,
    modifier: Modifier = Modifier
) {
    val s = SpacingTokens.Spacing

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .fillMaxHeight()
            .width(320.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = s.sm, vertical = s.sm),
            verticalArrangement = Arrangement.spacedBy(s.sm)
        ) {
            // --- Header: Title + Tab Count Badge + Close Button ---
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = EngineIcons.Tabs,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(Modifier.width(s.xs))
                Text(
                    text = "Tabs",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Badge(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(end = s.xs)
                ) {
                    Text(
                        text = "${tabs.size}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(onClick = onCloseDrawer) {
                    Icon(
                        imageVector = EngineIcons.Close,
                        contentDescription = "Close tabs drawer",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            FilledTonalButton(onClick = onNewTab, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(EngineIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(s.xs))
                Text("New tab")
            }

            // --- Tab List with Generous Rounded Cards ---
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(s.xs)
            ) {
                itemsIndexed(tabs, key = { _, tab -> tab.id }) { index, tab ->
                    val isSelected = index == activeTabIndex
                    val containerColor = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                    val contentColor = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }

                    Surface(
                        onClick = { onSelectTab(index) },
                        shape = MaterialTheme.shapes.large,
                        color = containerColor,
                        border = if (isSelected) {
                            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                        } else null,
                        tonalElevation = if (isSelected) 2.dp else 0.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(s.xs),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = if (isSelected) MaterialTheme.colorScheme.surface.copy(alpha = 0.6f) else MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (tab.isHomePage) EngineIcons.Home else EngineIcons.Language,
                                        contentDescription = null,
                                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.width(s.xs))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tab.displayTitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = contentColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!tab.isHomePage) Text(
                                    text = tab.displayUrl,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) contentColor.copy(alpha = 0.75f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { onCloseTab(index) },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = EngineIcons.Close,
                                    contentDescription = "Close tab",
                                    tint = if (isSelected) contentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (tabs.size > 1) TextButton(onClick = onCloseAllTabs, modifier = Modifier.align(Alignment.End)) {
                Text("Close other tabs")
            }
            HorizontalDivider()
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(s.xs)) {
                FilterChip(isDesktop, onToggleDesktopMode, { Text("Desktop site") })
                if (darkenSite != null) FilterChip(darkenSite, onToggleDarken, { Text("Darken site") })
            }
            if (adblockSite != null) SwitchItem("Disable ad blocker for this site", null, !adblockSite) { onToggleAdblock() }
            Row(Modifier.fillMaxWidth()) {
                MenuAction(EngineIcons.Download, "Downloads", Modifier.weight(1f), onOpenDownloads)
                MenuAction(EngineIcons.Folder, "Bookmarks", Modifier.weight(1f)) { onOpenPanel(Panel.LIBRARY) }
                MenuAction(EngineIcons.Security, "Profiles", Modifier.weight(1f)) { onOpenPanel(Panel.PROFILES) }
                MenuAction(EngineIcons.Settings, "Settings", Modifier.weight(1f), onOpenSettings)
            }
        }
    }
}

@Composable
private fun MenuAction(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}
