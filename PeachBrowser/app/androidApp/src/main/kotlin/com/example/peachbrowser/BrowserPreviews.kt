package com.example.peachbrowser

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.example.peachbrowser.presentation.mvi.BookmarkEntry
import com.example.peachbrowser.presentation.mvi.BrowserState
import com.example.peachbrowser.ui.LandingPage
import com.example.peachbrowser.ui.MenuOverlay
import com.example.peachbrowser.ui.ShieldSheet
import com.example.peachbrowser.ui.screens.settings.SettingsScreen
import com.example.peachbrowser.ui.theme.PeachTheme

@Preview(showBackground = true)
@Composable
fun LandingPagePreview() {
    PeachTheme {
        LandingPage(
            bookmarks = listOf(BookmarkEntry(1, "https://kotlinlang.org/docs/", "Kotlin documentation", 0)),
            onManageBookmarks = {},
            onNavigate = {}
        )
    }
}

@Preview(showBackground = true)
@Composable
fun ShieldSheetActivePreview() {
    PeachTheme {
        ShieldSheet(
            browserState = BrowserState(blockedCountsByHost = mapOf("example.com" to 12)),
            activeUrl = "https://example.com",
            onDismiss = {},
            onToggleShields = { _, _ -> },
            onShredSiteData = {},
            onOpenSettings = {}
        )
    }
}

@Preview(showBackground = true)
@Composable
fun MenuOverlayPreview() {
    PeachTheme {
        MenuOverlay(
            onDismiss = {},
            canBookmarkCurrentPage = true,
            isCurrentPageBookmarked = false
        )
    }
}

@Preview(showBackground = true)
@Composable
fun SettingsScreenPreview() {
    PeachTheme {
        SettingsScreen(
            onIntent = {},
            onNavigateBack = {}
        )
    }
}
