package com.example.peachbrowser.webview

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.webkit.ProfileStore
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.peachbrowser.presentation.mvi.BrowserState
import com.example.peachbrowser.presentation.mvi.LoginLifetime
import com.example.peachbrowser.util.AndroidContextHolder
import com.example.peachbrowser.util.UrlSanitizer
import com.example.peachbrowser.util.clearWebViewFilesPreInit
import java.util.UUID

/** WebView owns all cookies and storage. Peach stores only opaque profile IDs. Main thread only. */
object SiteProfiles {
    private const val PREFIX = "peach-"
    private data class Scope(val host: String, val tab: String?)
    private val temporary = mutableMapOf<Scope, String>()
    private val usedRememberedProfiles = mutableSetOf<String>()
    private val saved get() = checkNotNull(AndroidContextHolder.context)
        .getSharedPreferences("remembered_webviews", Context.MODE_PRIVATE)
    private fun freshName() = PREFIX + UUID.randomUUID()
    private var ordinary: String? = null
    private fun canIsolate(hasFeature: (String) -> Boolean) =
        hasFeature(WebViewFeature.MULTI_PROFILE) && hasFeature(WebViewFeature.DELETE_BROWSING_DATA)

    val supported get() = canIsolate(WebViewFeature::isFeatureSupported)

    /** Called before the first WebView. Retire orphan profiles from process death before loading them. */
    fun start(context: Context, clear: Boolean) {
        val keep = saved.all.values.filterIsInstance<String>().toSet()
        if (clear && keep.isEmpty()) {
            clearWebViewFilesPreInit(context)
            return
        }
        if (!supported) {
            if (clear) clearWebViewFilesPreInit(context)
            return
        }
        val store = ProfileStore.getInstance()
        for (name in store.allProfileNames) {
            if (name.startsWith(PREFIX) && name !in keep) runCatching { store.deleteProfile(name) }
        }
        if (clear) {
            // Never race a new page against asynchronous deletion of the previous default profile.
            ordinary = freshName()
            WebStorageCompat.deleteBrowsingData(WebStorage.getInstance()) {}
        }
    }

    internal fun resolve(
        tab: String, url: String, state: BrowserState,
        hasFeature: (String) -> Boolean = WebViewFeature::isFeatureSupported
    ): String? {
        if (!canIsolate(hasFeature)) return null
        if (state.isPrivateMode) return temporary.getOrPut(Scope("", null), ::freshName)
        if (!url.startsWith("https://", true)) return ordinary
        val host = UrlSanitizer.extractRawHost(url)
        return when (state.loginLifetimes[host]) {
            LoginLifetime.TAB -> temporary.getOrPut(Scope(host, tab), ::freshName)
            LoginLifetime.BROWSER -> temporary.getOrPut(Scope(host, null), ::freshName)
            LoginLifetime.MANUAL -> {
                val name = saved.getString(host, null) ?: freshName().also {
                    saved.edit().putString(host, it).apply()
                }
                usedRememberedProfiles.add(name)
                name
            }
            null -> ordinary
        }
    }

    // Each WebView profile has its own cookie manager. Flushing the default one on
    // exit misses persistent cookies written just before a remembered tab closed.
    fun flushRememberedCookies() {
        if (usedRememberedProfiles.isEmpty()) return
        val store = ProfileStore.getInstance()
        for (name in usedRememberedProfiles.intersect(store.allProfileNames.toSet())) {
            try {
                store.getProfile(name)?.cookieManager?.flush()
            } catch (error: RuntimeException) {
                android.util.Log.w("SiteProfiles", "WebView could not flush remembered cookies", error)
            }
        }
    }

    // An initialized profile can still be held by Chromium after destroy(). Wipe it now
    // and never reuse its ID. The next process can delete the empty profile itself.
    private fun retire(names: Set<String>) {
        if (names.isEmpty() || !supported) return
        usedRememberedProfiles.removeAll(names)
        AndroidTabWebViewPool.resetProfiles(names)
        val store = ProfileStore.getInstance()
        // WebView 133 can throw when getProfile is called for an allocated but unused ID.
        for (name in names.intersect(store.allProfileNames.toSet())) {
            store.getProfile(name)?.let { WebStorageCompat.deleteBrowsingData(it.webStorage) {} }
        }
    }

    private fun dropTemporary(matches: (Scope) -> Boolean) {
        val keys = temporary.keys.filter(matches)
        retire(keys.mapNotNull { temporary.remove(it) }.toSet())
    }

    internal fun closeTab(tab: String) = dropTemporary { it.tab == tab }

    fun endSession(clearOrdinary: Boolean) {
        dropTemporary { true }
        if (clearOrdinary) {
            ordinary?.let { retire(setOf(it)) }
            if (supported && (ordinary != null || saved.all.isNotEmpty())) ordinary = freshName()
        }
    }

    internal fun forget(host: String?) {
        val entries = saved.all.filterKeys { host == null || it == host }
        val editor = saved.edit()
        entries.keys.forEach { editor.remove(it) }
        editor.apply()
        dropTemporary { host == null || it.host == host }
        retire(entries.values.filterIsInstance<String>().toSet())
    }

    internal fun clearOrdinarySite(host: String): Boolean {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) return false
        val name = temporary[Scope("", null)] ?: ordinary
        val storage = if (name == null) WebStorage.getInstance() else {
            val store = ProfileStore.getInstance()
            if (name !in store.allProfileNames) return true
            store.getProfile(name)?.webStorage ?: return true
        }
        return runCatching {
            WebStorageCompat.deleteBrowsingDataForSite(storage, "https://$host") {
                AndroidTabWebViewPool.resetSite(name, host)
            }
        }.isSuccess
    }
}

internal val PeachNativeWebView.cookies: CookieManager
    get() = if (profileName == null) CookieManager.getInstance() else WebViewCompat.getProfile(this).cookieManager
