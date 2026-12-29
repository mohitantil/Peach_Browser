package com.example.peachbrowser.webview

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.mvi.BrowserState
import com.example.peachbrowser.presentation.viewmodel.BrowserViewModel
import com.example.peachbrowser.util.UrlSanitizer
import org.json.JSONObject

// Open-web browsing has no fixed set of domains. Treat every message as untrusted.
// Only the current HTTPS main frame can report playback, never an embedded frame.
internal fun PeachNativeWebView.listenForPlayback(tabId: String, browser: BrowserViewModel) {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
    WebViewCompat.addWebMessageListener(this, "PeachPlayback", setOf("*")) { view, message, origin, main, _ ->
        if (!main || origin.scheme != "https" || origin.host.isNullOrBlank() ||
            message.type != WebMessageCompat.TYPE_STRING || AndroidTabWebViewPool.get(tabId) !== view
        ) return@addWebMessageListener
        val current = Uri.parse(view.url ?: return@addWebMessageListener)
        if (current.scheme != "https" || !current.host.equals(origin.host, true) ||
            (if (current.port == -1) 443 else current.port) != (if (origin.port == -1) 443 else origin.port)
        ) return@addWebMessageListener
        val text = message.data?.takeIf { it.length <= 2048 } ?: return@addWebMessageListener
        val event = runCatching { JSONObject(text) }.getOrNull() ?: return@addWebMessageListener
        val playing = event.opt("playing") as? Boolean ?: return@addWebMessageListener
        val state = browser.state.value
        if (tabId != state.activeTabId && tabId != state.mediaTabId) return@addWebMessageListener
        if (playing && !userInteracted && tabId != state.mediaTabId) return@addWebMessageListener
        if (playing && state.mediaTabId != null && state.mediaTabId != tabId) {
            AndroidTabWebViewPool.mediaControl(state.mediaTabId, "pause")
        }
        hasPlayingMedia = playing
        if (event.has("title")) {
            val title = event.opt("title") as? String ?: return@addWebMessageListener
            val artist = event.opt("artist") as? String ?: return@addWebMessageListener
            browser.processIntent(BrowserIntent.UpdateMediaMetadata(title.take(160), artist.take(100), "", playing, tabId))
        } else {
            browser.processIntent(BrowserIntent.SetAudioPlaying(playing, tabId))
        }
    }
}

/** Only inject the settings for the matching site. Never send a list of other sites to a page. */
internal fun PeachNativeWebView.installScripts(source: String) {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
    documentScripts.forEach { it.remove() }
    documentScripts.clear()
    fun register(script: String, rules: Set<String>) {
        documentScripts.add(WebViewCompat.addDocumentStartJavaScript(this, protectedDocumentScript(script), rules))
    }
    fun config(shield: Boolean, farbling: Boolean, exception: Boolean = false) =
        "window.__PEACH_CONFIG__ = {shieldActive: $shield, farblingActive: $farbling, " +
            "bgPlayActive: $isBackgroundPlayActive, isSiteException: $exception};"

    fun registerSite(host: String, script: String) {
        if (host.isBlank() || host.any { !it.isLetterOrDigit() && it !in ".-[]:" }) return
        val rules = mutableSetOf("https://$host")
        if (!UrlSanitizer.isIpAddress(host)) rules.add("https://*.$host")
        try {
            register(script, rules)
        } catch (_: IllegalArgumentException) {
            // Older WebViews may reject non-ASCII origins. The navigation callback also applies settings.
        }
    }
    register(config(isShieldEnabled, isShieldEnabled && isFarblingEnabled), setOf("*"))
    siteShieldOverrides.entries.sortedBy { it.key.length }.forEach { (host, settings) ->
        registerSite(host, config(settings.shieldsUp && settings.blockAds,
            settings.shieldsUp && settings.blockFingerprinting))
    }
    siteExceptions.forEach { registerSite(it, config(false, false, true)) }
    register(source, setOf("*"))
}

internal fun PeachNativeWebView.updatePrivacy(state: BrowserState) {
    isShieldEnabled = state.isAdBlockEnabled
    isFarblingEnabled = state.isFarblingEnabled
    isTrackingProtectionEnabled = state.isTrackingProtectionEnabled
    isDeAmpEnabled = state.isDeAmpEnabled
    isPrivateMode = state.isPrivateMode
    siteShieldOverrides = state.siteShieldOverrides
    siteExceptions = state.siteExceptions
}

/** Revoke the old origin's grant before a redirect. Only apply a new grant on page start. */
internal fun PeachNativeWebView.restrictBeforeNavigation(url: String) {
    val target = UrlSanitizer.extractHost(url)
    if (target != currentMainFrameHost) {
        awaitingNewHost = true
        cookies.setAcceptThirdPartyCookies(this, false)
        if (isScriptBlockedForHost(target)) settings.javaScriptEnabled = false
    }
}

internal fun PeachNativeWebView.applyDocumentPolicy(host: String) {
    // A Compose update can still see the outgoing origin between redirect and page start.
    if (awaitingNewHost) return
    currentMainFrameHost = host
    val allowScripts = !isScriptBlockedForHost(host)
    if (settings.javaScriptEnabled != allowScripts) settings.javaScriptEnabled = allowScripts
    val accept = isThirdPartyCookieAllowedForHost(host)
    val manager = cookies
    if (manager.acceptThirdPartyCookies(this) != accept) manager.setAcceptThirdPartyCookies(this, accept)
}

internal fun PeachNativeWebView.onDocumentStart(url: String, scripts: String) {
    awaitingNewHost = false
    signInJourney.onPageStarted(url)
    val host = UrlSanitizer.extractHost(url)
    applyDocumentPolicy(host)
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) && settings.javaScriptEnabled) {
        val config = "window.__PEACH_CONFIG__ = {shieldActive: ${isShieldActiveForHost(host)}, " +
            "farblingActive: ${isFarblingActiveForHost(host)}, bgPlayActive: $isBackgroundPlayActive, " +
            "isSiteException: ${isSiteException(host)}};"
        evaluateJavascript(protectedDocumentScript("$config\n$scripts"), null)
    }
}

/** Called on WebView's request thread for both tabs and child windows. Never inspect a
 * request body, inject credentials, or exempt a tracker based on query or referrer text. */
internal fun PeachNativeWebView.filterResource(request: WebResourceRequest?): WebResourceResponse? {
    if (request == null || request.isForMainFrame || !AdBlocker.isAdRequest(request.url)) return null
    val owner = currentMainFrameHost
    val block = if (AdBlocker.isTracker(request.url)) blocksTrackers(owner) else isShieldActiveForHost(owner)
    if (!block) return null
    AdBlocker.recordBlocked(owner)
    return AdBlocker.createEmptyResponse()
}
