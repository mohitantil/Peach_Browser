package com.example.peachbrowser.util

import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.viewmodel.BrowserViewModel

object ExternalLinkRouter {

    @Volatile
    var activeViewModel: BrowserViewModel? = null

    var onNavigateToBrowserHome: (() -> Unit)? = null

    private val URL_REGEX = Regex(
        """https?://[a-zA-Z0-9.\-_~:/?#\[\]@!$&'()*+,;=%]+""",
        RegexOption.IGNORE_CASE
    )

    fun extractUrl(text: String): String? {
        val trimmed = text.trim().take(16384)
        val match = URL_REGEX.find(trimmed) ?: return null
        var url = match.value

        // Clean trailing sentence punctuation attached from natural language text
        while (url.isNotEmpty() && (url.endsWith('.') || url.endsWith(',') || url.endsWith(';') || 
                                    url.endsWith(':') || url.endsWith('!') || url.endsWith('?'))) {
            url = url.dropLast(1)
        }

        // Handle unbalanced trailing closing parenthesis e.g. "(https://example.com)"
        while (url.endsWith(')')) {
            val openCount = url.count { it == '(' }
            val closeCount = url.count { it == ')' }
            if (closeCount > openCount) {
                url = url.dropLast(1)
            } else {
                break
            }
        }

        // Handle unbalanced trailing closing square bracket e.g. "[https://example.com]"
        while (url.endsWith(']')) {
            val openCount = url.count { it == '[' }
            val closeCount = url.count { it == ']' }
            if (closeCount > openCount) {
                url = url.dropLast(1)
            } else {
                break
            }
        }

        return url.ifBlank { null }
    }

    /**
     * Handles raw shared text (e.g. from Android ACTION_SEND or share sheets).
     * Extracts an HTTP/HTTPS link if present, or treats text as a search query.
     */
    fun handleSharedText(sharedText: String, viewModel: BrowserViewModel? = activeViewModel) {
        val vm = viewModel ?: activeViewModel ?: return
        val trimmed = sharedText.trim()
        if (trimmed.isBlank()) return

        val extracted = extractUrl(trimmed)
        if (extracted != null) {
            handleIncomingUrl(extracted, vm)
        } else {
            if (vm.state.value.currentUrl.isNotBlank()) vm.processIntent(BrowserIntent.AddTab(""))
            vm.processIntent(BrowserIntent.SearchQuery(trimmed))
            onNavigateToBrowserHome?.invoke()
        }
    }

    /**
     * Accept only web navigation. Android previews explicitly granted documents separately.
     */
    fun handleIncomingUrl(rawUri: String, viewModel: BrowserViewModel? = activeViewModel) {
        val vm = viewModel ?: activeViewModel ?: return
        val trimmed = rawUri.trim()
        if (!UrlSanitizer.isWebUrl(trimmed)) return
        val state = vm.state.value
        val targetUrl = trimmed
        val activeTab = state.currentTab

        // If current tab is empty / on landing page, load within this tab;
        // Otherwise, spawn a new tab so user's ongoing reading/playback session is not wiped.
        if (activeTab == null || activeTab.url.isBlank()) {
            vm.processIntent(BrowserIntent.LoadUrl(targetUrl))
        } else {
            vm.processIntent(BrowserIntent.AddTab(targetUrl))
        }

        onNavigateToBrowserHome?.invoke()
    }

    fun handleSharedText(sharedText: String) {
        handleSharedText(sharedText, activeViewModel)
    }

    fun handleIncomingUrl(rawUri: String) {
        handleIncomingUrl(rawUri, activeViewModel)
    }
}
