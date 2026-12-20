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

    val AD_HOSTS = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "google-analytics.com",
        "googletagmanager.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "tpc.googlesyndication.com",
        "taboola.com",
        "outbrain.com",
        "scorecardresearch.com",
        "criteo.com",
        "criteo.net",
        "adnxs.com",
        "adsrvr.org",
        "moatads.com",
        "quantserve.com",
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
        "flurry.com",
        "bidswitch.net",
        "sharethrough.com",
        "popads.net",
        "propellerads.com",
        "hotjar.com",
        "fullstory.com",
        "mixpanel.com",
        "segment.io",
        "amplitude.com",
        "branch.io",
        "appsflyer.com",
        "adjust.com",
        "omtrdc.net",
        "demdex.net"
    )

    @Volatile
    var globalShieldEnabled: Boolean = true

    @Volatile
    var globalSiteExceptions: Set<String> = emptySet()

    @Volatile
    var globalSiteShieldOverrides: Map<String, SiteShieldConfig> = emptyMap()

    @Volatile
    var currentMainFrameHost: String = ""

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
        val clean = host.trim().lowercase()
        return domainSet.any { clean == it || clean.endsWith(".$it") }
    }

    private fun findLongestOverride(host: String): SiteShieldConfig? {
        val cleanHost = UrlSanitizer.extractHost(host)
        if (cleanHost.isBlank()) return null
        return globalSiteShieldOverrides.entries
            .filter { cleanHost == it.key || cleanHost.endsWith(".${it.key}") }
            .maxByOrNull { it.key.length }
            ?.value
    }

    fun isShieldActiveForHost(host: String): Boolean {
        val cleanHost = UrlSanitizer.extractHost(host)
        val cleanMain = UrlSanitizer.extractHost(currentMainFrameHost)
        if (cleanHost.isNotBlank() && isDomainMatching(cleanHost, globalSiteExceptions)) {
            return false
        }
        if (cleanHost.isBlank() && cleanMain.isNotBlank() && isDomainMatching(cleanMain, globalSiteExceptions)) {
            return false
        }
        val override = if (cleanHost.isNotBlank()) {
            findLongestOverride(cleanHost)
        } else {
            findLongestOverride(cleanMain)
        }
        return if (override != null) {
            override.shieldsUp && override.blockTrackersAndAds
        } else {
            globalShieldEnabled
        }
    }

    fun isAdRequest(url: Uri): Boolean {
        val host = (url.host ?: "").trimEnd('.').lowercase()
        if (host.isBlank()) return false
        val path = (url.path ?: "").lowercase()

        if (host == "youtube.com" || host.endsWith(".youtube.com")) {
            if (path.startsWith("/api/stats/ads") ||
                path.startsWith("/pagead/") ||
                path.startsWith("/ptracking") ||
                path.contains("/ad_break") ||
                path.contains("get_midroll_info") ||
                url.getQueryParameter("adformat") != null ||
                url.getQueryParameter("ad_type") != null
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
                    if (request.isForMainFrame) return null
                    val reqUri = request.url ?: return null
                    val reqHost = (reqUri.host ?: "").lowercase()
                    if (reqHost.isBlank()) return null

                    val referer = request.requestHeaders?.get("Referer")
                        ?: request.requestHeaders?.get("referer")
                        ?: ""
                    val originHost = UrlSanitizer.extractHost(referer).ifBlank {
                        UrlSanitizer.extractHost(currentMainFrameHost)
                    }
                    if (isDomainMatching(reqHost, globalSiteExceptions) ||
                        (originHost.isNotBlank() && isDomainMatching(originHost, globalSiteExceptions)) ||
                        UrlSanitizer.isAuthOrOAuthUrl(reqUri.toString())
                    ) {
                        return null
                    }
                    val targetHost = originHost.ifBlank { reqHost }
                    if (!isShieldActiveForHost(targetHost)) {
                        return null
                    }
                    if (isAdRequest(reqUri)) {
                        recordBlocked(targetHost)
                        return createEmptyResponse()
                    }
                    return null
                }
            })
        } catch (_: Exception) {
            serviceWorkerHooked.set(false)
        }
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
