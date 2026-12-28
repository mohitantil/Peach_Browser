package com.example.peachbrowser.presentation.mvi

import com.example.peachbrowser.util.UrlSanitizer

/** Keep both address fields consistent. Never forward malformed links to search. */
fun addressIntent(raw: String): BrowserIntent? {
    val text = raw.trim()
    if (text.isEmpty() || UrlSanitizer.isUnsafeScheme(text)) return null
    if (text.equals("about:blank", true)) return BrowserIntent.LoadUrl("about:blank")
    if (UrlSanitizer.hasExplicitSafeScheme(text)) {
        return text.takeIf(UrlSanitizer::isWebUrl)?.let { BrowserIntent.LoadUrl(it) }
    }
    if ("://" in text || text.startsWith("about:", true)) return null
    if (text.any { it.isWhitespace() }) return BrowserIntent.SearchQuery(text)
    val host = UrlSanitizer.extractRawHost(text)
    val looksLikeHost = host == "localhost" || UrlSanitizer.isIpAddress(host) ||
        ('.' in host && host.substringAfterLast('.').any { it.isLetter() })
    if (looksLikeHost) {
        val url = "https://$text"
        return url.takeIf(UrlSanitizer::isWebUrl)?.let { BrowserIntent.LoadUrl(it) }
    }
    return BrowserIntent.SearchQuery(text)
}
