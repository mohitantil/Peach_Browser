package com.example.peachbrowser.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import java.io.File

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

actual fun clearBrowserSession() {
    try {
        com.example.peachbrowser.webview.AdBlocker.resetAllCounts()
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeAllCookies(null)
        cookieManager.removeSessionCookies(null)
        cookieManager.flush()
        WebStorage.getInstance().deleteAllData()

        AndroidContextHolder.context?.let { ctx ->
            Handler(Looper.getMainLooper()).post {
                try {
                    val dummyWv = WebView(ctx)
                    dummyWv.clearCache(true)
                    dummyWv.clearFormData()
                    dummyWv.destroy()
                } catch (_: Exception) {}
            }
            try {
                val webViewCacheDir = File(ctx.cacheDir, "org.chromium.android_webview")
                if (webViewCacheDir.exists()) webViewCacheDir.deleteRecursively()
                val defaultWvCache = File(ctx.cacheDir, "WebView")
                if (defaultWvCache.exists()) defaultWvCache.deleteRecursively()
            } catch (_: Exception) {}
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
        com.example.peachbrowser.webview.clearAllTabWebViews()
        clearBrowserSession()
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
