package com.example.peachbrowser.util

import com.example.peachbrowser.webview.SiteProfiles
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun deleteWebViewCacheDirectories(context: Context) {
    val cacheDirs = listOf(
        File(context.cacheDir, "WebView"),
        File(context.cacheDir, "org.chromium.android_webview"),
        File(context.cacheDir, "Code Cache")
    )
    for (dir in cacheDirs) {
        try {
            if (dir.exists()) dir.deleteRecursively()
        } catch (_: Exception) {}
    }
}

/**
 * Synchronously deletes persisted Chromium profile and cache directories before any
 * WebView or CookieManager is instantiated in the process.
 */
fun clearWebViewFilesPreInit(context: Context) {
    try {
        com.example.peachbrowser.webview.AdBlocker.resetAllCounts()
    } catch (_: Exception) {}

    val profileDirs = linkedSetOf<File>().apply {
        try { add(File(context.dataDir, "app_webview")) } catch (_: Exception) {}
        try { add(context.getDir("webview", Context.MODE_PRIVATE)) } catch (_: Exception) {}
    }
    for (dir in profileDirs) {
        try {
            if (dir.exists()) dir.deleteRecursively()
        } catch (_: Exception) {}
    }
    deleteWebViewCacheDirectories(context)
}

actual fun supportsLoginProfiles() = SiteProfiles.supported

actual fun clearLoginProfiles(host: String?) = SiteProfiles.forget(host)

actual fun clearBrowserSession() {
    duckDuckGoLookup.clearSession()
    try {
        com.example.peachbrowser.webview.AdBlocker.resetAllCounts()
        val ctx = AndroidContextHolder.context
        val clearAction = {
            SiteProfiles.endSession(clearOrdinary = true)
            try {
                val cookieManager = CookieManager.getInstance()
                cookieManager.removeAllCookies(null)
                cookieManager.removeSessionCookies(null)
                cookieManager.flush()
            } catch (_: Exception) {}

            val clearedByProvider = WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA) &&
                runCatching { WebStorageCompat.deleteBrowsingData(WebStorage.getInstance()) {} }.isSuccess
            if (!clearedByProvider) runCatching { WebStorage.getInstance().deleteAllData() }

            if (ctx != null) {
                try {
                    WebViewDatabase.getInstance(ctx).apply {
                        clearFormData()
                        clearHttpAuthUsernamePassword()
                    }
                } catch (_: Exception) {}

                // Once Chromium is live it owns the cache directories, including those of
                // remembered profiles. Direct deletion races its cache index writers.
                if (!clearedByProvider) {
                    try {
                        WebView(ctx).apply {
                            clearCache(true)
                            clearFormData()
                            destroy()
                        }
                    } catch (_: Exception) {}
                }
            }
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            clearAction()
        } else {
            val latch = CountDownLatch(1)
            val posted = Handler(Looper.getMainLooper()).post {
                try {
                    clearAction()
                } finally {
                    latch.countDown()
                }
            }
            if (posted) {
                try {
                    latch.await(1500L, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

actual fun stopPlatformMediaService() {
    try {
        com.example.peachbrowser.webview.AndroidTabWebViewPool.pauseAllMedia()
        AndroidContextHolder.context?.let { ctx ->
            val intent = android.content.Intent().apply {
                component = android.content.ComponentName(
                    ctx,
                    "com.example.peachbrowser.service.PeachMediaService"
                )
            }
            ctx.stopService(intent)
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

actual fun exitBrowserApp() {
    try {
        stopPlatformMediaService()
        val activity = AndroidContextHolder.currentActivity?.get()
            ?: AndroidContextHolder.context?.findActivity()
        if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
            val finishAction = {
                try {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        activity.finishAffinity()
                    }
                } catch (_: Exception) {}
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                finishAction()
            } else {
                Handler(Looper.getMainLooper()).post(finishAction)
            }
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

actual fun shredSiteData(host: String) {
    try {
        val rootHost = UrlSanitizer.extractHost(host)
        if (rootHost.isBlank()) return
        com.example.peachbrowser.webview.AdBlocker.resetHostCount(rootHost)

        if (SiteProfiles.clearOrdinarySite(rootHost)) return
        val domainsToExpire = UrlSanitizer.parentDomainsForShredding(host)
        val origins = linkedSetOf<String>()
        for (domain in domainsToExpire) {
            origins.add("https://$domain")
            origins.add("http://$domain")
        }
        if (!UrlSanitizer.isIpAddress(rootHost) && rootHost != "localhost") {
            origins.add("https://www.$rootHost")
            origins.add("http://www.$rootHost")
        }

        val webStorage = WebStorage.getInstance()
        for (origin in origins) {
            webStorage.deleteOrigin(origin)
        }

        val cookieManager = CookieManager.getInstance()
        for (url in origins) {
            val cookies = cookieManager.getCookie(url)
            if (!cookies.isNullOrBlank()) {
                val cookieList = cookies.split(";")
                for (cookie in cookieList) {
                    val cookieName = cookie.substringBefore("=").trim()
                    if (cookieName.isNotEmpty()) {
                        val isHostPrefixed = cookieName.startsWith("__Host-", ignoreCase = true)
                        val isSecurePrefixed = cookieName.startsWith("__Secure-", ignoreCase = true)
                        val secureFlag = if (isHostPrefixed || isSecurePrefixed || url.startsWith("https://")) "; Secure" else ""

                        if (isHostPrefixed) {
                            cookieManager.setCookie(url, "$cookieName=; Path=/; Expires=Thu, 01 Jan 1970 00:00:00 GMT$secureFlag")
                        } else {
                            for (domain in domainsToExpire) {
                                cookieManager.setCookie(url, "$cookieName=; Path=/; Domain=$domain; Expires=Thu, 01 Jan 1970 00:00:00 GMT$secureFlag")
                                cookieManager.setCookie(url, "$cookieName=; Path=/; Domain=.$domain; Expires=Thu, 01 Jan 1970 00:00:00 GMT$secureFlag")
                            }
                            cookieManager.setCookie(url, "$cookieName=; Path=/; Expires=Thu, 01 Jan 1970 00:00:00 GMT$secureFlag")
                        }
                    }
                }
            }
        }
        cookieManager.flush()
    } catch (e: Exception) {
        e.printStackTrace()
    }
}
