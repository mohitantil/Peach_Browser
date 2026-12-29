package com.example.peachbrowser.webview

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebViewFeature
import com.example.peachbrowser.presentation.mvi.SiteShieldConfig
import com.example.peachbrowser.util.UrlSanitizer
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

object AdBlocker {
    // Infrastructure required for core page rendering, media delivery, and login/verification.
    val ESSENTIAL_DOMAINS = setOf(
        "gstatic.com",
        "ytimg.com",
        "googleapis.com",
        "googlevideo.com",
        "ggpht.com",
        "googleusercontent.com",
        "challenges.cloudflare.com",
        "accounts.google.com",
        "appleid.apple.com",
        "login.microsoftonline.com",
        "login.live.com",
        "auth0.com",
        "okta.com",
        "clerk.com",
        "clerk.accounts.dev"
    )

    private val trackers = setOf(
        "google-analytics.com", "googletagmanager.com", "scorecardresearch.com", "quantserve.com",
        "flurry.com", "hotjar.com", "fullstory.com", "mixpanel.com", "segment.io", "amplitude.com",
        "branch.io", "appsflyer.com", "adjust.com", "omtrdc.net", "demdex.net"
    )

    fun isTracker(url: Uri) = isDomainMatching(url.host.orEmpty().lowercase().trimEnd('.'), trackers) ||
        (url.path.orEmpty().startsWith("/ptracking") && isDomainMatching(url.host.orEmpty(), setOf("youtube.com")))

    val AD_HOSTS = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "tpc.googlesyndication.com",
        "taboola.com",
        "outbrain.com",
        "criteo.com",
        "criteo.net",
        "adnxs.com",
        "adsrvr.org",
        "moatads.com",
        "amazon-adsystem.com",
        "rubiconproject.com",
        "pubmatic.com",
        "openx.net",
        "casalemedia.com",
        "smartadserver.com",
        "advertising.com",
        "applovin.com",
        "inmobi.com",
        "media.net",
        "unityads.unity3d.com",
        "sovrn.com",
        "lijit.com",
        "advertising.yahoo.com",
        "adtechus.com",
        "chartboost.com",
        "vungle.com",
        "ironsrc.com",
        "adcolony.com",
        "bidswitch.net",
        "sharethrough.com",
        "popads.net",
        "propellerads.com",
    ) + trackers

    @Volatile
    var globalShieldEnabled: Boolean = true

    @Volatile
    var globalSiteExceptions: Set<String> = emptySet()

    @Volatile
    var globalSiteShieldOverrides: Map<String, SiteShieldConfig> = emptyMap()

    @Volatile
    var onBlockedCountChanged: ((host: String, count: Int) -> Unit)? = null

    private val blockedCounts = ConcurrentHashMap<String, AtomicInteger>()
    private val serviceWorkerHooked = AtomicBoolean(false)

    fun recordBlocked(originHost: String) {
        val clean = UrlSanitizer.extractHost(originHost)
        if (clean.isBlank()) return
        val newCount = blockedCounts.computeIfAbsent(clean) { AtomicInteger(0) }.incrementAndGet()
        onBlockedCountChanged?.invoke(clean, newCount)
    }

    fun getBlockedCount(host: String): Int {
        val clean = UrlSanitizer.extractHost(host)
        if (clean.isBlank()) return 0
        return blockedCounts[clean]?.get() ?: 0
    }

    fun resetHostCount(host: String) {
        val clean = UrlSanitizer.extractHost(host)
        if (clean.isNotBlank()) blockedCounts.remove(clean)
    }

    fun resetAllCounts() {
        blockedCounts.clear()
    }

    fun isDomainMatching(host: String, domainSet: Set<String>): Boolean {
        if (host.isBlank()) return false
        var candidate = host.trim().trimEnd('.').lowercase()
        while (candidate.isNotEmpty()) {
            if (candidate in domainSet) return true
            candidate = candidate.substringAfter('.', "")
        }
        return false
    }

    private fun findLongestOverride(host: String): SiteShieldConfig? {
        val cleanHost = UrlSanitizer.extractHost(host)
        if (cleanHost.isBlank()) return null
        return globalSiteShieldOverrides.entries
            .filter { cleanHost == it.key || cleanHost.endsWith(".${it.key}") }
            .maxByOrNull { it.key.length }
            ?.value
    }

    fun isShieldActiveForHost(host: String, tracker: Boolean = false): Boolean {
        val cleanHost = UrlSanitizer.extractHost(host)
        if (cleanHost.isBlank()) {
            // Without an attributable origin the process-wide worker cannot inherit
            // the most recently viewed tab's cookie or filtering exceptions.
            return globalShieldEnabled || globalSiteShieldOverrides.values.any {
                it.shieldsUp && (if (tracker) it.blockTrackers else it.blockAds)
            }
        }
        if (isDomainMatching(cleanHost, globalSiteExceptions)) return false
        val override = findLongestOverride(cleanHost)
        return if (override != null) {
            override.shieldsUp && (if (tracker) override.blockTrackers else override.blockAds)
        } else {
            globalShieldEnabled
        }
    }

    fun isAdRequest(url: Uri): Boolean {
        val host = (url.host ?: "").trimEnd('.').lowercase()
        if (host.isBlank()) return false
        val path = (url.path ?: "").lowercase()

        if (host == "youtube.com" || host.endsWith(".youtube.com") ||
            host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com")
        ) {
            if (path.startsWith("/api/stats/ads") ||
                path.startsWith("/pagead/") ||
                path.startsWith("/ptracking") ||
                path == "/get_midroll_info"
            ) {
                return true
            }
        }

        if (isDomainMatching(host, ESSENTIAL_DOMAINS)) {
            return false
        }
        return isDomainMatching(host, AD_HOSTS)
    }

    fun ensureServiceWorkerHooked() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) return
        if (!serviceWorkerHooked.compareAndSet(false, true)) return
        try {
            val controller = ServiceWorkerControllerCompat.getInstance()
            controller.setServiceWorkerClient(object : ServiceWorkerClientCompat() {
                override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                    return filterWorkerRequest(request)
                }
            })
        } catch (_: Exception) {
            serviceWorkerHooked.set(false)
        }
    }

    internal fun watchProfile(profile: androidx.webkit.Profile) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) return
        profile.serviceWorkerController.setServiceWorkerClient(object : android.webkit.ServiceWorkerClient() {
            override fun shouldInterceptRequest(request: WebResourceRequest) = filterWorkerRequest(request)
        })
    }

    private fun filterWorkerRequest(request: WebResourceRequest): WebResourceResponse? {
        if (request.isForMainFrame) return null
        val reqUri = request.url ?: return null
        val reqHost = (reqUri.host ?: "").lowercase()
        if (reqHost.isBlank() || !isAdRequest(reqUri)) return null

        val referer = request.requestHeaders?.get("Referer")
            ?: request.requestHeaders?.get("referer")
            ?: ""
        // The worker is process-wide. An unrelated tab's exception is not evidence
        // about this request. OAuth-looking parameters never exempt a tracker.
        val originHost = UrlSanitizer.extractHost(referer)
        val targetHost = originHost.ifBlank { reqHost }
        if (!isShieldActiveForHost(originHost, isTracker(reqUri))) return null
        recordBlocked(targetHost)
        return createEmptyResponse()
    }

    fun createEmptyResponse(): WebResourceResponse {
        val headers = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Access-Control-Allow-Methods" to "GET, POST, OPTIONS, HEAD",
            "Access-Control-Allow-Headers" to "*",
            "Cache-Control" to "no-store"
        )
        return WebResourceResponse(
            "text/plain",
            "UTF-8",
            204,
            "No Content",
            headers,
            ByteArrayInputStream(ByteArray(0))
        )
    }
}
