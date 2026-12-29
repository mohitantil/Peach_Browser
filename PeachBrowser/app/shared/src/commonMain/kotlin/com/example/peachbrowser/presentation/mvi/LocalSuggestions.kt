package com.example.peachbrowser.presentation.mvi

import com.example.peachbrowser.domain.model.Tab
import com.example.peachbrowser.util.SignInPolicy
import com.example.peachbrowser.util.UrlSanitizer

internal data class LocalSuggestion(val title: String, val host: String, val action: BrowserIntent)

internal fun canSuggest(url: String) =
    UrlSanitizer.isWebUrl(url) && SignInPolicy.classify(url) == SignInPolicy.Page.ORDINARY

/** Never send keystrokes to a provider, or surface private, verification or redirect URLs. */
internal fun localSuggestions(
    query: String,
    tabs: List<Tab>,
    activeId: String,
    bookmarks: List<BookmarkEntry>,
    privateMode: Boolean
): List<LocalSuggestion> {
    val term = query.trim()
    if (privateMode || term.isBlank()) return emptyList()
    val seen = mutableSetOf<String>()
    val matches = mutableListOf<LocalSuggestion>()
    fun match(url: String, title: String, action: BrowserIntent) {
        if (!seen.add(url)) return
        val address = url.substringBefore('?').substringBefore('#')
        val label = title.takeIf { it.isNotBlank() && it != url && it != "New Tab" } ?: address
        if (!label.contains(term, true) && !address.contains(term, true)) return
        if (canSuggest(url)) matches += LocalSuggestion(label, UrlSanitizer.extractRawHost(url), action)
    }
    for (tab in tabs.sortedByDescending { it.lastAccessedAt }) {
        if (tab.id == activeId || tab.signInContinuation) continue
        match(tab.url, tab.title, BrowserIntent.SwitchTab(tab.id))
        if (matches.size == 5) return matches
    }
    for (bookmark in bookmarks) {
        match(bookmark.url, bookmark.title, BrowserIntent.LoadUrl(bookmark.url))
        if (matches.size == 5) break
    }
    return matches
}
