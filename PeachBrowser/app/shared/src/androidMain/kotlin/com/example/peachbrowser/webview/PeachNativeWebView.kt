package com.example.peachbrowser.webview

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.example.peachbrowser.presentation.mvi.SiteShieldConfig
import com.example.peachbrowser.util.UrlSanitizer

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

internal fun safeStartExternalIntent(context: Context, url: String, webView: WebView?): Boolean {
    val lower = url.trim().lowercase()
    if (lower.startsWith("file:") || lower.startsWith("content:") || UrlSanitizer.isUnsafeScheme(url)) {
        return false
    }
    val intent = try {
        Intent.parseUri(url, Intent.URI_INTENT_SCHEME).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            component = null
            selector = null
            clipData = null
            removeFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    } catch (_: Exception) {
        return false
    }

    val blockedSchemes = setOf("file", "content", "javascript", "data", "vbscript")
    val parsedScheme = intent.scheme?.lowercase()
    val dataScheme = intent.data?.scheme?.lowercase()
    if (parsedScheme in blockedSchemes || dataScheme in blockedSchemes) {
        return false
    }

    try {
        context.startActivity(intent)
        return true
    } catch (_: ActivityNotFoundException) {
        // Fall through to browser_fallback_url below
    } catch (_: Exception) {
        return false
    }

    val fallbackUrl = intent.getStringExtra("browser_fallback_url")
    if (!fallbackUrl.isNullOrBlank() &&
        (fallbackUrl.startsWith("http://", ignoreCase = true) || fallbackUrl.startsWith("https://", ignoreCase = true))
    ) {
        webView?.loadUrl(fallbackUrl)
        return true
    }
    return false
}

internal fun buildErrorHtml(description: String, failingUrl: String): String {
    val safeDesc = TextUtils.htmlEncode(description)
    val safeUrl = TextUtils.htmlEncode(failingUrl)
    return """
        <!DOCTYPE html>
        <html>
        <head><meta name="viewport" content="width=device-width, initial-scale=1.0">
        <style>
            body { font-family: sans-serif; background: #FAFAFA; color: #1E1E2E; padding: 32px 24px; text-align: center; }
            h2 { color: #6C4AB6; margin-bottom: 8px; }
            p { color: #6B6B76; font-size: 14px; margin-bottom: 24px; word-break: break-all; }
            button { background: #6C4AB6; color: white; border: none; padding: 12px 24px; border-radius: 20px; font-weight: bold; font-size: 14px; cursor: pointer; }
        </style></head>
        <body>
            <h2>Unable to Load Page</h2>
            <p>$safeDesc<br><small>$safeUrl</small></p>
            <button onclick="location.reload()">Try Again</button>
        </body></html>
    """.trimIndent()
}

class PeachNativeWebView(context: Context) : WebView(context) {
    var hasPlayingMedia = false
    @Volatile var isBackgroundPlayActive: Boolean = true
    @Volatile var isShieldEnabled: Boolean = true
    @Volatile var isFarblingEnabled: Boolean = true
    @Volatile var isTrackingProtectionEnabled: Boolean = true
    @Volatile var isDeAmpEnabled: Boolean = true
    @Volatile var isPrivateMode: Boolean = false
    @Volatile var siteShieldOverrides: Map<String, SiteShieldConfig> = emptyMap()
    @Volatile var siteExceptions: Set<String> = emptySet()
    @Volatile var currentMainFrameHost: String = ""
    @Volatile var appliedReloadTrigger: Int = 0
    @Volatile var cachedCanGoBackSmartly: Boolean = false
    @Volatile var lastSyncedBackUrl: String = ""

    var customView: View? = null
    var customViewCallback: WebChromeClient.CustomViewCallback? = null
    var customViewContainer: FrameLayout? = null
    var currentOAuthDialog: Dialog? = null
    var currentOAuthWebView: WebView? = null
    var originalOrientation: Int = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    var onFullscreenChanged: ((Boolean) -> Unit)? = null
    var onPermissionRequestHandler: ((PermissionRequest) -> Unit)? = null
    var onPermissionRequestCanceledHandler: ((PermissionRequest) -> Unit)? = null
    var onImageLongPressHandler: ((String) -> Unit)? = null

    init {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        isFocusable = true
        isFocusableInTouchMode = true
    }

    private fun normalizeHost(raw: String): String = UrlSanitizer.extractHost(raw)

    private fun findOverride(host: String): SiteShieldConfig? {
        val mainHost = normalizeHost(currentMainFrameHost)
        if (mainHost.isNotBlank()) {
            siteShieldOverrides.entries
                .filter { mainHost == it.key || mainHost.endsWith(".${it.key}") }
                .maxByOrNull { it.key.length }
                ?.value
                ?.let { return it }
        }
        val cleanHost = normalizeHost(host)
        if (cleanHost.isBlank()) return null
        return siteShieldOverrides.entries
            .filter { cleanHost == it.key || cleanHost.endsWith(".${it.key}") }
            .maxByOrNull { it.key.length }
            ?.value
    }

    fun isSiteException(host: String): Boolean {
        val mainHost = normalizeHost(currentMainFrameHost)
        if (mainHost.isNotBlank() && siteExceptions.any { mainHost == it || mainHost.endsWith(".$it") }) {
            return true
        }
        val cleanHost = normalizeHost(host)
        if (cleanHost.isBlank()) return false
        return siteExceptions.any { cleanHost == it || cleanHost.endsWith(".$it") }
    }

    fun isShieldActiveForHost(host: String): Boolean {
        if (isSiteException(host)) return false
        val override = findOverride(host)
        return if (override != null) override.shieldsUp && override.blockTrackersAndAds else isShieldEnabled
    }

    fun isFarblingActiveForHost(host: String): Boolean {
        if (isSiteException(host)) return false
        val override = findOverride(host)
        return if (override != null) override.shieldsUp && override.blockFingerprinting else (isShieldEnabled && isFarblingEnabled)
    }

    fun isThirdPartyCookieAllowedForHost(host: String): Boolean {
        if (isSiteException(host)) return true
        val override = findOverride(host)
        if (override != null) {
            return !override.shieldsUp || !override.blockCookies
        }
        // Default: block third-party tracking cookies while shields or private mode are enabled.
        return !isShieldEnabled && !isPrivateMode
    }

    fun isScriptBlockedForHost(host: String): Boolean {
        if (isSiteException(host)) return false
        val override = findOverride(host)
        return override != null && override.shieldsUp && override.blockScripts
    }

    fun privacyHeadersForHost(host: String): Map<String, String> {
        return if (isTrackingProtectionEnabled && isShieldActiveForHost(host)) {
            mapOf("DNT" to "1", "Sec-GPC" to "1")
        } else {
            emptyMap()
        }
    }

    fun hideCustomViewIfShowing() {
        val cv = customView ?: return
        val act = context.findActivity()
        val decorView = act?.window?.decorView as? ViewGroup

        customViewContainer?.let { container ->
            container.removeView(cv)
            decorView?.removeView(container)
        }

        customViewCallback?.onCustomViewHidden()
        customView = null
        customViewCallback = null
        customViewContainer = null

        act?.let { a ->
            a.requestedOrientation = originalOrientation
            val insetsController = WindowCompat.getInsetsController(a.window, a.window.decorView)
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        }

        onFullscreenChanged?.invoke(false)
    }

    fun dismissOAuthPopupIfShowing() {
        val dialog = currentOAuthDialog
        val popupWebView = currentOAuthWebView
        currentOAuthDialog = null
        currentOAuthWebView = null
        var dismissed = false
        if (dialog != null) {
            val wasShowing = try { dialog.isShowing } catch (_: Exception) { false }
            try {
                if (wasShowing) {
                    dialog.dismiss()
                    dismissed = true
                }
            } catch (_: Exception) {}
        }
        if (!dismissed && popupWebView != null) {
            try {
                popupWebView.stopLoading()
                popupWebView.destroy()
            } catch (_: Exception) {}
        }
    }

    private fun isIntermediateRedirectOrAuth(url: String): Boolean {
        if (url.isBlank()) return false
        if (UrlSanitizer.isAuthOrOAuthUrl(url)) return true
        val lower = url.lowercase()
        val path = try { Uri.parse(url).path?.lowercase() ?: "" } catch (_: Exception) { "" }
        return path.contains("/oauth") ||
            path.contains("/callback") ||
            path.contains("/signin") ||
            path.contains("/login") ||
            path.contains("/sso") ||
            path.contains("/auth") ||
            lower.contains("out.reddit.com") ||
            lower.contains("t.co/") ||
            lower.contains("l.facebook.com")
    }

    private fun isSamePageOrRedirect(url1: String, url2: String): Boolean {
        if (url1.isBlank() || url2.isBlank()) return false
        if (url1 == url2) return true
        if (isIntermediateRedirectOrAuth(url2)) return true

        val clean1 = url1.removeSuffix("/").replaceFirst(Regex("^https?://", RegexOption.IGNORE_CASE), "")
        val clean2 = url2.removeSuffix("/").replaceFirst(Regex("^https?://", RegexOption.IGNORE_CASE), "")
        if (clean1 == clean2) return true

        val noHash1 = clean1.substringBefore("#")
        val noHash2 = clean2.substringBefore("#")
        val query1 = noHash1.substringAfter("?", "")
        val query2 = noHash2.substringAfter("?", "")
        if (query1 != query2) {
            val base1 = noHash1.substringBefore("?")
            val base2 = noHash2.substringBefore("?")
            if (base1.removePrefix("m.").removePrefix("www.") == base2.removePrefix("m.").removePrefix("www.")) {
                if (isIntermediateRedirectOrAuth(url1) || isIntermediateRedirectOrAuth(url2)) {
                    return true
                }
            }
            return false
        }

        val base1 = noHash1.substringBefore("?")
        val base2 = noHash2.substringBefore("?")
        return base1.removePrefix("m.").removePrefix("www.") == base2.removePrefix("m.").removePrefix("www.")
    }

    fun canGoBackSmartly(): Boolean {
        if (!canGoBack()) {
            cachedCanGoBackSmartly = false
            return false
        }
        val list = copyBackForwardList()
        val currIndex = list.currentIndex
        if (currIndex <= 0) {
            cachedCanGoBackSmartly = false
            return false
        }

        val currUrl = list.getItemAtIndex(currIndex)?.url ?: ""
        var targetIndex = currIndex - 1
        while (targetIndex >= 0) {
            val targetUrl = list.getItemAtIndex(targetIndex)?.url ?: ""
            if (!isSamePageOrRedirect(currUrl, targetUrl)) {
                cachedCanGoBackSmartly = true
                return true
            }
            targetIndex--
        }
        cachedCanGoBackSmartly = false
        return false
    }

    fun goBackSmartly(): Boolean {
        if (!canGoBack()) return false
        val list = copyBackForwardList()
        val currIndex = list.currentIndex
        if (currIndex <= 0) return false

        val currUrl = list.getItemAtIndex(currIndex)?.url ?: ""
        var targetIndex = currIndex - 1
        while (targetIndex >= 0) {
            val targetUrl = list.getItemAtIndex(targetIndex)?.url ?: ""
            if (!isSamePageOrRedirect(currUrl, targetUrl)) {
                break
            }
            targetIndex--
        }

        if (targetIndex >= 0) {
            val steps = targetIndex - currIndex
            goBackOrForward(steps)
            return true
        }
        return false
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (hasPlayingMedia && isBackgroundPlayActive && (visibility == View.GONE || visibility == View.INVISIBLE)) {
            super.onWindowVisibilityChanged(View.VISIBLE)
            return
        }
        super.onWindowVisibilityChanged(visibility)
    }

    override fun dispatchWindowVisibilityChanged(visibility: Int) {
        if (hasPlayingMedia && isBackgroundPlayActive && (visibility == View.GONE || visibility == View.INVISIBLE)) {
            super.dispatchWindowVisibilityChanged(View.VISIBLE)
            return
        }
        super.dispatchWindowVisibilityChanged(visibility)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        if (hasPlayingMedia && isBackgroundPlayActive && (visibility == View.GONE || visibility == View.INVISIBLE)) {
            super.onVisibilityChanged(changedView, View.VISIBLE)
            return
        }
        super.onVisibilityChanged(changedView, visibility)
    }

    override fun onPause() {
        if (hasPlayingMedia && isBackgroundPlayActive) return
        super.onPause()
    }

    override fun pauseTimers() {
        if (isBackgroundPlayActive) return
        super.pauseTimers()
    }
}
