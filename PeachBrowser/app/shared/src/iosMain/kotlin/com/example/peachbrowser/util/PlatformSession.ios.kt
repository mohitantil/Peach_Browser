package com.example.peachbrowser.util

import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.WebKit.WKWebsiteDataStore
import com.example.peachbrowser.util.UrlSanitizer

actual fun clearBrowserSession() {
    try {
        val dataStore = WKWebsiteDataStore.defaultDataStore()
        val dataTypes = WKWebsiteDataStore.allWebsiteDataTypes()
        val dateFrom = NSDate.dateWithTimeIntervalSince1970(0.0)
        dataStore.removeDataOfTypes(dataTypes, modifiedSince = dateFrom) {}
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

actual fun stopPlatformMediaService() {
    com.example.peachbrowser.webview.IosTabWebViewPool.pauseAll()
}

actual fun exitBrowserApp() {
    try {
        clearBrowserSession()
        // On iOS, graceful exit is handled by delegating to OS lifecycle rather than illegal exit(0)
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

actual fun shredSiteData(host: String) {
    try {
        val domainsToShred = UrlSanitizer.parentDomainsForShredding(host)
        if (domainsToShred.isEmpty()) return
        val dataStore = WKWebsiteDataStore.defaultDataStore()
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

