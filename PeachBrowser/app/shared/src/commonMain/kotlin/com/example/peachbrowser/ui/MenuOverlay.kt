package com.example.peachbrowser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.peachbrowser.ui.theme.PeachColors

@Composable
fun MenuOverlay(
    onDismiss: () -> Unit,
    onExit: (() -> Unit)? = null,
    desktopSite: Boolean = false,
    onDesktopSite: ((Boolean) -> Unit)? = null,
    onPrint: (() -> Unit)? = null,
    onReopen: (() -> Unit)? = null,
    onFind: (() -> Unit)? = null,
    onForward: (() -> Unit)? = null,
    isFocusMode: Boolean = false,
    onToggleFocusMode: (Boolean) -> Unit = {},
    isPrivacyShieldEnabled: Boolean = true,
    onTogglePrivacyShield: (Boolean) -> Unit = {},
    isPrivateBrowsingEnabled: Boolean = false,
    onTogglePrivateBrowsing: (Boolean) -> Unit = {},
    canBookmarkCurrentPage: Boolean = false,
    isCurrentPageBookmarked: Boolean = false,
    onToggleBookmarkCurrentPage: () -> Unit = {},
    onNavigateToHistory: () -> Unit = {},
    onNavigateToBookmarks: () -> Unit = {},
    onNavigateToDownloads: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    onShareCurrentPage: () -> Unit = {},
    onOpenSleepTimer: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        color = PeachColors.SurfaceMuted,
        tonalElevation = 16.dp,
        shadowElevation = 24.dp
    ) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Menu",
                    color = PeachColors.Ink,
                    fontSize = 18.sp,
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    shape = CircleShape,
                    color = PeachColors.AccentSoft,
                    modifier = Modifier.size(34.dp).clickable(onClick = onDismiss)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("✕", fontSize = 13.sp, color = PeachColors.Ink)
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = PeachColors.Surface,
                shadowElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    MenuOption(
                        icon = "🛡️",
                        title = "Privacy Shield",
                        hasToggle = true,
                        toggleState = isPrivacyShieldEnabled,
                        onToggle = onTogglePrivacyShield
                    )
                    HorizontalDivider(color = PeachColors.Border)
                    MenuOption(
                        icon = "🔒",
                        title = "Private Mode",
                        hasToggle = true,
                        toggleState = isPrivateBrowsingEnabled,
                        onToggle = onTogglePrivateBrowsing
                    )
                    HorizontalDivider(color = PeachColors.Border)
                    MenuOption(
                        icon = "◎",
                        title = "Focus mode",
                        hasToggle = true,
                        toggleState = isFocusMode,
                        onToggle = onToggleFocusMode
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = PeachColors.Surface,
                shadowElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    if (onDesktopSite != null) {
                        MenuOption("▣", "Desktop site", hasToggle = true, toggleState = desktopSite,
                            onToggle = { onDismiss(); onDesktopSite(it) })
                        HorizontalDivider(color = PeachColors.Border)
                    }
                    if (onPrint != null) {
                        MenuOption("▤", "Save page as PDF", onClick = { onDismiss(); onPrint() })
                        HorizontalDivider(color = PeachColors.Border)
                    }
                    if (onReopen != null) {
                        MenuOption("↶", "Reopen closed tab", onClick = { onDismiss(); onReopen() })
                        HorizontalDivider(color = PeachColors.Border)
                    }
                    if (onFind != null) {
                        MenuOption("🔎", "Find in page", onClick = {
                            onDismiss()
                            onFind()
                        })
                        HorizontalDivider(color = PeachColors.Border)
                    }
                    if (onForward != null) {
                        MenuOption("→", "Forward", onClick = { onDismiss(); onForward() })
                        HorizontalDivider(color = PeachColors.Border)
                    }
                    if (canBookmarkCurrentPage) {
                        MenuOption(
                            icon = if (isCurrentPageBookmarked) "★" else "☆",
                            title = if (isCurrentPageBookmarked) "Remove Bookmark" else "Bookmark Page",
                            onClick = {
                                onToggleBookmarkCurrentPage()
                                onDismiss()
                            }
                        )
                        HorizontalDivider(color = PeachColors.Border)
                    }
                    MenuOption("🕒", "History", onClick = {
                        onDismiss()
                        onNavigateToHistory()
                    })
                    HorizontalDivider(color = PeachColors.Border)
                    MenuOption("★", "Bookmarks", onClick = {
                        onDismiss()
                        onNavigateToBookmarks()
                    })
                    HorizontalDivider(color = PeachColors.Border)
                    MenuOption("📥", "Downloads", onClick = {
                        onDismiss()
                        onNavigateToDownloads()
                    })
                    HorizontalDivider(color = PeachColors.Border)
                    MenuOption("🌙", "Sleep Timer", onClick = {
                        onDismiss()
                        onOpenSleepTimer()
                    })
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = PeachColors.Surface,
                shadowElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    if (canBookmarkCurrentPage) {
                        MenuOption("↗", "Share page", onClick = { onDismiss(); onShareCurrentPage() })
                        HorizontalDivider(color = PeachColors.Border)
                    }
                    MenuOption("⚙️", "Settings", onClick = {
                        onDismiss()
                        onNavigateToSettings()
                    })
                    if (onExit != null) {
                        HorizontalDivider(color = PeachColors.Border)
                        MenuOption("×", "Clear session and exit", onClick = { onDismiss(); onExit() })
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
fun MenuOption(
    icon: String,
    title: String,
    hasToggle: Boolean = false,
    toggleState: Boolean = false,
    onToggle: (Boolean) -> Unit = {},
    onClick: () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { if (hasToggle) onToggle(!toggleState) else onClick() }
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = icon, fontSize = 18.sp, modifier = Modifier.padding(end = 14.dp))
        Text(
            text = title,
            color = PeachColors.Ink,
            fontSize = 15.sp,
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        if (hasToggle) {
            Switch(
                checked = toggleState,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = PeachColors.OnAccent,
                    checkedTrackColor = PeachColors.Accent
                )
            )
        }
    }
}
