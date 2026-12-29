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
import com.example.peachbrowser.util.SignInJourney
import com.example.peachbrowser.util.SignInPolicy

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

internal fun safeStartExternalIntent(context: Context, url: String, webView: WebView?): Boolean {
    // Never forward flags, extras, a package or a component supplied by a webpage.
    val uri = Uri.parse(url)
    val action = when (uri.scheme?.lowercase()) {
        "tel" -> Intent.ACTION_DIAL
        "mailto", "sms", "smsto" -> Intent.ACTION_SENDTO
        "geo", "market" -> Intent.ACTION_VIEW
        "intent" -> {
            val fallback = runCatching {
                Intent.parseUri(url, Intent.URI_INTENT_SCHEME).getStringExtra("browser_fallback_url")
            }.getOrNull() ?: return false
            if (!fallback.startsWith("https://", true) || !UrlSanitizer.isWebUrl(fallback)) return false
            webView?.loadUrl(fallback)
            return true
        }
        else -> return false
    }
    return try {
        context.startActivity(Intent(action, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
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

class PeachNativeWebView(context: Context, internal val profileName: String? = null) : WebView(context) {
    init {
        if (profileName != null) {
            androidx.webkit.WebViewCompat.setProfile(this, profileName)
            AdBlocker.watchProfile(androidx.webkit.WebViewCompat.getProfile(this))
        }
    }
    internal val mobileAgent by lazy { settings.userAgentString }
    internal var desktopSite = false
    internal var recovery: Pair<String, android.os.Bundle>? = null
    internal var pageFiles: PageFiles? = null
    internal var pageDownload: kotlinx.coroutines.Job? = null
    internal var launchPicker: ((android.content.Intent) -> Unit)? = null
    internal val signInJourney = SignInJourney(android.os.SystemClock::elapsedRealtime)
    internal var boundController: PeachWebViewController? = null
    internal var lastLoadedUrl: String? = null
    internal var awaitingNewHost = false
    internal val documentScripts = mutableListOf<androidx.webkit.ScriptHandler>()
    internal var userInteracted = false

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_UP) userInteracted = true
        return super.onTouchEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_ENTER || keyCode == android.view.KeyEvent.KEYCODE_SPACE) {
            userInteracted = true
        }
        return super.onKeyDown(keyCode, event)
    }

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
    var downloadDialog: Dialog? = null
    var currentOAuthDialog: Dialog? = null
    var currentOAuthWebView: WebView? = null
    var originalOrientation: Int = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    var onFullscreenChanged: ((Boolean) -> Unit)? = null
    var cancelPendingSensors: (() -> Unit)? = null
    var onPermissionRequestHandler: ((PermissionRequest) -> Unit)? = null
    var onPermissionRequestCanceledHandler: ((PermissionRequest) -> Unit)? = null
    var onLongPressTarget: ((String, Boolean) -> Unit)? = null
    val pageFinder = PageFinder(
        search = { query, result ->
            setFindListener { index, count, done ->
                if (done) result(if (count > 0) index + 1 else 0, count)
            }
            findAllAsync(query)
        },
        next = { forward -> findNext(forward) },
        clear = {
            setFindListener(null)
            clearMatches()
        }
    )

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
        val cleanHost = normalizeHost(host)
        if (cleanHost.isBlank()) return null
        return siteShieldOverrides.entries
            .filter { cleanHost == it.key || cleanHost.endsWith(".${it.key}") }
            .maxByOrNull { it.key.length }
            ?.value
    }

    fun isSiteException(host: String): Boolean {
        val cleanHost = normalizeHost(host)
        if (cleanHost.isBlank()) return false
        return siteExceptions.any { cleanHost == it || cleanHost.endsWith(".$it") }
    }

    fun isShieldActiveForHost(host: String): Boolean {
        if (isSiteException(host)) return false
        val override = findOverride(host)
        return if (override != null) override.shieldsUp && override.blockAds else isShieldEnabled
    }

    fun blocksTrackers(host: String): Boolean {
        if (isSiteException(host)) return false
        return findOverride(host)?.let { it.shieldsUp && it.blockTrackers } ?: isShieldEnabled
    }

    fun isFarblingActiveForHost(host: String): Boolean {
        if (isSiteException(host)) return false
        val override = findOverride(host)
        return if (override != null) override.shieldsUp && override.blockFingerprinting else (isShieldEnabled && isFarblingEnabled)
    }

    fun isThirdPartyCookieAllowedForHost(host: String): Boolean {
        if (isPrivateMode || host.isBlank()) return false
        val override = findOverride(host)
        if (override != null) {
            return !override.shieldsUp || !override.blockCookies
        }
        // Neither document classification nor a compatibility exception grants cookie access.
        return !isShieldEnabled
    }

    fun isScriptBlockedForHost(host: String): Boolean {
        if (isSiteException(host)) return false
        val override = findOverride(host)
        return override != null && override.shieldsUp && override.blockScripts
    }

    fun privacyHeadersForHost(host: String): Map<String, String> {
        return if (isTrackingProtectionEnabled && blocksTrackers(host)) {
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
        // Registration and password steps are real history entries. Allow Back to edit them.
        val page = SignInPolicy.classify(url)
        return page == SignInPolicy.Page.CALLBACK || page == SignInPolicy.Page.VERIFICATION ||
            UrlSanitizer.extractRawHost(url) in setOf("out.reddit.com", "t.co", "l.facebook.com")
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
        if (noHash1 == noHash2 && SignInPolicy.isSignInRouteChange(url1, url2)) return false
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
