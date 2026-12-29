package com.example.peachbrowser.util

import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.WebKit.WKWebsiteDataStore
import com.example.peachbrowser.webview.IosTabWebViewPool

actual fun clearBrowserSession() {
    try {
        val dataStore = IosTabWebViewPool.sessionStore
        IosTabWebViewPool.rotateSessionStore()
        val dataTypes = WKWebsiteDataStore.allWebsiteDataTypes()
        val dateFrom = NSDate.dateWithTimeIntervalSince1970(0.0)
        dataStore.removeDataOfTypes(dataTypes, modifiedSince = dateFrom) {}
        // Also remove persistent records from earlier installations.
        WKWebsiteDataStore.defaultDataStore().removeDataOfTypes(dataTypes, modifiedSince = dateFrom) {}
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

// WKWebView uses the existing nonpersistent session store.
actual fun clearLoginProfiles(host: String?) = Unit
actual fun supportsLoginProfiles() = false

actual fun stopPlatformMediaService() {
    com.example.peachbrowser.webview.IosTabWebViewPool.pauseAll()
}

actual fun exitBrowserApp() {
    // The shared timer has returned to the landing page. iOS owns process lifetime.
}

actual fun shredSiteData(host: String) {
    try {
        val domainsToShred = UrlSanitizer.parentDomainsForShredding(host)
        if (domainsToShred.isEmpty()) return
        val dataStore = IosTabWebViewPool.sessionStore
        val dataTypes = WKWebsiteDataStore.allWebsiteDataTypes()
        dataStore.fetchDataRecordsOfTypes(dataTypes) { records ->
            records?.forEach { record ->
                val r = record as? platform.WebKit.WKWebsiteDataRecord
                val displayName = r?.displayName?.lowercase()?.trimEnd('.') ?: ""
                if (r != null && domainsToShred.any { displayName == it || displayName.endsWith(".$it") }) {
                    dataStore.removeDataOfTypes(r.dataTypes, listOf(r)) {}
                }
            }
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

