package com.example.peachbrowser.webview

import android.app.Activity
import android.print.PrintAttributes
import android.print.PrintManager
import android.widget.Toast
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.peachbrowser.presentation.mvi.BrowserState
import com.example.peachbrowser.presentation.mvi.BrowserTheme
import com.example.peachbrowser.presentation.mvi.canSuggest
import com.example.peachbrowser.util.UrlSanitizer

internal fun PeachNativeWebView.applyDisplay(state: BrowserState, initial: Boolean = false) {
    if (settings.textZoom != state.textZoom) settings.textZoom = state.textZoom
    if (initial && WebViewFeature.isFeatureSupported(WebViewFeature.DOWNLOAD_FAVICONS_ENABLED)) {
        WebSettingsCompat.setDownloadFaviconsEnabled(settings, false)
    }
    if (initial && profileName != null && WebViewFeature.isFeatureSupported(WebViewFeature.HTTP_CACHE_MANAGER)) {
        val cache = WebViewCompat.getProfile(this).httpCache
        // An isolated profile gets its own disk quota. Avoid multiplying the full default per site.
        val cap = 32L * 1024 * 1024
        if (cache.quotaBytes > cap) runCatching { cache.quotaBytes = cap }
    }
    if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
        val dark = state.theme != BrowserTheme.LIGHT
        if (WebSettingsCompat.isAlgorithmicDarkeningAllowed(settings) != dark) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, dark)
        }
    }
    val desktop = state.currentTab?.desktopSite == true
    if (desktopSite == desktop) return
    desktopSite = desktop
    val chrome = mobileAgent.substringAfter("Chrome/", "131.0.0.0").substringBefore(" ")
    settings.userAgentString = if (desktop) {
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chrome Safari/537.36"
    } else mobileAgent
    if (!initial && url != null) reload()
}

internal fun PeachNativeWebView.printDocument(activity: Activity) {
    if (!isAttachedToWindow || activity.isFinishing || activity.isDestroyed) return
    val name = "Peach page"
    runCatching {
        activity.getSystemService(PrintManager::class.java)
            .print(name, createPrintDocumentAdapter(name), PrintAttributes.Builder().build())
    }.onFailure {
        Toast.makeText(activity, "Printing is unavailable on this device", Toast.LENGTH_SHORT).show()
    }
}

/** Recovery is in memory only. Never include a sign-in flow or a different host's history. */
internal fun PeachNativeWebView.rememberBackHistory(page: String?) {
    recovery = null
    if (page == null || page != url || isPrivateMode || profileName != null ||
        signInJourney.isSignInContinuation || !WebViewFeature.isFeatureSupported(WebViewFeature.SAVE_STATE)
    ) return
    val history = copyBackForwardList()
    if (history.currentIndex !in 1..32) return
    val host = UrlSanitizer.extractRawHost(page)
    for (index in 0..history.currentIndex) {
        val entry = history.getItemAtIndex(index)?.url ?: return
        if (!canSuggest(entry) || UrlSanitizer.extractRawHost(entry) != host) return
    }
    val bundle = android.os.Bundle()
    runCatching { WebViewCompat.saveState(this, bundle, 128 * 1024, false) }
        .onSuccess { if (!bundle.isEmpty) recovery = page to bundle }
}
