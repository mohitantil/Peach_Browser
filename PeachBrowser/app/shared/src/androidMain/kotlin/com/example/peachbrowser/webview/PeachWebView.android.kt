package com.example.peachbrowser.webview

import android.Manifest
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.MutableContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.viewmodel.BrowserViewModel
import com.example.peachbrowser.ui.theme.PeachColors
import com.example.peachbrowser.util.AndroidContextHolder
import com.example.peachbrowser.util.SessionPermissionManager
import com.example.peachbrowser.util.UrlSanitizer
import com.example.peachbrowser.util.clearBrowserSession
import com.example.peachbrowser.util.requestPostNotificationsLazilyIfNeeded
import com.example.peachbrowser.util.revokeOsSensorPermissionsOnKill
import org.koin.compose.koinInject
import java.util.concurrent.ConcurrentHashMap

private val sessionEntropySalt = kotlin.random.Random.nextInt(10000, 999999)

private val MEDIA_STREAM_TRACKER_SCRIPT = """
(function() {
    if (window.__PEACH_MEDIA_STREAM_HOOKED__) return;
    window.__PEACH_MEDIA_STREAM_HOOKED__ = true;
    window.__PEACH_ACTIVE_MEDIA_STREAMS__ = window.__PEACH_ACTIVE_MEDIA_STREAMS__ || [];

    function trackStream(stream) {
        if (!stream || typeof stream.getTracks !== 'function') return stream;
        try {
            if (window.__PEACH_ACTIVE_MEDIA_STREAMS__.indexOf(stream) === -1) {
                window.__PEACH_ACTIVE_MEDIA_STREAMS__.push(stream);
            }
            var tracks = stream.getTracks();
            for (var i = 0; i < tracks.length; i++) {
                (function(t) {
                    if (t && typeof t.addEventListener === 'function') {
                        t.addEventListener('ended', function() {
                            try {
                                var allEnded = stream.getTracks().every(function(tr) {
                                    return tr.readyState === 'ended';
                                });
                                if (allEnded) {
                                    var idx = window.__PEACH_ACTIVE_MEDIA_STREAMS__.indexOf(stream);
                                    if (idx !== -1) window.__PEACH_ACTIVE_MEDIA_STREAMS__.splice(idx, 1);
                                }
                            } catch (_) {}
                        }, { once: true });
                    }
                })(tracks[i]);
            }
        } catch (_) {}
        return stream;
    }

    window.__PEACH_STOP_MEDIA_STREAMS__ = function() {
        try {
            var list = window.__PEACH_ACTIVE_MEDIA_STREAMS__ || [];
            for (var i = 0; i < list.length; i++) {
                try {
                    var s = list[i];
                    if (s && typeof s.getTracks === 'function') {
                        var tracks = s.getTracks();
                        for (var j = 0; j < tracks.length; j++) {
                            try { tracks[j].stop(); } catch (_) {}
                        }
                    }
                } catch (_) {}
            }
            window.__PEACH_ACTIVE_MEDIA_STREAMS__ = [];
        } catch (_) {}
        try {
            var els = document.querySelectorAll('video, audio');
            for (var k = 0; k < els.length; k++) {
                try {
                    var el = els[k];
                    if (el.srcObject && typeof el.srcObject.getTracks === 'function') {
                        var elTracks = el.srcObject.getTracks();
                        for (var m = 0; m < elTracks.length; m++) {
                            try { elTracks[m].stop(); } catch (_) {}
                        }
                        el.srcObject = null;
                    }
                } catch (_) {}
            }
        } catch (_) {}
    };

    try {
        if (navigator.mediaDevices && typeof navigator.mediaDevices.getUserMedia === 'function') {
            var origGetUserMedia = navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices);
            navigator.mediaDevices.getUserMedia = function(constraints) {
                return origGetUserMedia(constraints).then(function(stream) {
                    return trackStream(stream);
                });
            };
        }
        if (typeof navigator.getUserMedia === 'function') {
            var origLegacyGum = navigator.getUserMedia.bind(navigator);
            navigator.getUserMedia = function(constraints, successCb, errorCb) {
                return origLegacyGum(
                    constraints,
                    function(stream) {
                        trackStream(stream);
                        if (typeof successCb === 'function') successCb(stream);
                    },
                    errorCb
                );
            };
        }
    } catch (_) {}
})();
""".trimIndent()

// These four packaged assets are immutable across tab switches.
private val scriptCache = mutableMapOf<String, String>()

private fun loadAssetScript(context: Context, fileName: String): String {
    return scriptCache.getOrPut(fileName) {
        try {
            context.assets.open(fileName).bufferedReader().use { it.readText() }
        } catch (_: java.io.IOException) {
            return ""
        }
    }
}

private fun applyShieldSettings(webView: PeachNativeWebView, host: String) {
    val shieldActive = webView.isShieldActiveForHost(host)
    val shouldBlockScripts = webView.isScriptBlockedForHost(host)
    val desiredJsEnabled = !shouldBlockScripts
    if (webView.settings.javaScriptEnabled != desiredJsEnabled) {
        webView.settings.javaScriptEnabled = desiredJsEnabled
    }
    val desiredMixedMode = if (shieldActive) {
        WebSettings.MIXED_CONTENT_NEVER_ALLOW
    } else {
        WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
    }
    if (webView.settings.mixedContentMode != desiredMixedMode) {
        webView.settings.mixedContentMode = desiredMixedMode
    }
    try {
        CookieManager.getInstance().setAcceptThirdPartyCookies(
            webView,
            webView.isThirdPartyCookieAllowedForHost(host)
        )
    } catch (_: Exception) {}
}

@Composable
actual fun PeachWebView(
    tabId: String,
    url: String,
    controller: PeachWebViewController?,
    modifier: Modifier
) {
    val browserViewModel = koinInject<BrowserViewModel>()
    val browserState by browserViewModel.state.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val activity = context.findActivity()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val backgroundScript = remember(context) { loadAssetScript(context, "background_playback.bundle.js") }
    val farblingScript = remember(context) { loadAssetScript(context, "farbling.bundle.js") }
    val mediaDetectorScript = remember(context) { loadAssetScript(context, "media_detector.bundle.js") }
    val shieldScript = remember(context) { loadAssetScript(context, "privacy_shield.bundle.js") }

    var lastLoadedUrl by remember(tabId) { mutableStateOf<String?>(null) }
    var renderGeneration by remember(tabId) { mutableIntStateOf(0) }
    val poolResetVersion by AndroidTabWebViewPool.observeTabResetVersion(tabId).collectAsState(initial = 0)
    var recoveryUrl by remember(tabId) { mutableStateOf<String?>(null) }
    var longPressedImageUrl by remember { mutableStateOf<String?>(null) }
    var pendingPermissionRequest by remember { mutableStateOf<PermissionRequest?>(null) }
    val pendingOriginPrompts = remember { mutableStateListOf<PermissionRequest>() }
    val redirectCountByOrigin = remember { ConcurrentHashMap<String, Int>() }

    DisposableEffect(browserViewModel) {
        val listener: (String, Int) -> Unit = { host, count ->
            mainHandler.post {
                browserViewModel.processIntent(BrowserIntent.UpdateBlockedCount(host, count))
            }
        }
        AdBlocker.onBlockedCountChanged = listener
        onDispose {
            if (AdBlocker.onBlockedCountChanged === listener) {
                AdBlocker.onBlockedCountChanged = null
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val pendingReq = pendingPermissionRequest
        pendingPermissionRequest = null
        val anySensorGranted = (permissions[Manifest.permission.CAMERA] == true) ||
            (permissions[Manifest.permission.RECORD_AUDIO] == true)
        if (anySensorGranted) {
            revokeOsSensorPermissionsOnKill(context)
        }
        if (pendingReq != null) {
            val allGranted = permissions.isNotEmpty() && permissions.entries.all { it.value }
            if (allGranted) {
                if (!pendingOriginPrompts.contains(pendingReq)) {
                    AndroidContextHolder.isSensorConsentFlowActive = true
                    pendingOriginPrompts.add(pendingReq)
                }
            } else {
                AndroidContextHolder.isSensorConsentFlowActive = pendingOriginPrompts.isNotEmpty()
                try { pendingReq.deny() } catch (_: Exception) {}
            }
        } else {
            AndroidContextHolder.isSensorConsentFlowActive = pendingOriginPrompts.isNotEmpty()
        }
    }

    val handlePermissionRequest: (PermissionRequest) -> Unit = { request ->
        val sensorResources = request.resources.filter {
            it == PermissionRequest.RESOURCE_VIDEO_CAPTURE ||
                it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
        }.toTypedArray()

        if (sensorResources.isEmpty()) {
            try { request.deny() } catch (_: Exception) {}
        } else {
            val originStr = request.origin.toString()
            if (SessionPermissionManager.hasAllResources(tabId, originStr, sensorResources)) {
                try { request.grant(sensorResources) } catch (_: Exception) {}
            } else {
                val requiredOsPermissions = mutableListOf<String>()
                for (res in sensorResources) {
                    if (res == PermissionRequest.RESOURCE_VIDEO_CAPTURE &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
                    ) {
                        requiredOsPermissions.add(Manifest.permission.CAMERA)
                    } else if (res == PermissionRequest.RESOURCE_AUDIO_CAPTURE &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
                    ) {
                        requiredOsPermissions.add(Manifest.permission.RECORD_AUDIO)
                    }
                }

                if (requiredOsPermissions.isNotEmpty()) {
                    pendingPermissionRequest?.takeIf { it != request }?.let { prev ->
                        try { prev.deny() } catch (_: Exception) {}
                    }
                    pendingPermissionRequest = request
                    AndroidContextHolder.isSensorConsentFlowActive = true
                    permissionLauncher.launch(requiredOsPermissions.toTypedArray())
                } else if (!pendingOriginPrompts.contains(request)) {
                    AndroidContextHolder.isSensorConsentFlowActive = true
                    pendingOriginPrompts.add(request)
                }
            }
        }
    }

    val handlePermissionRequestCanceled: (PermissionRequest) -> Unit = { request ->
        if (pendingPermissionRequest == request) pendingPermissionRequest = null
        pendingOriginPrompts.remove(request)
        AndroidContextHolder.isSensorConsentFlowActive =
            pendingPermissionRequest != null || pendingOriginPrompts.isNotEmpty()
    }

    key(tabId, renderGeneration, poolResetVersion) {
    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { ctx ->
            AdBlocker.globalShieldEnabled = browserState.isAdBlockEnabled
            AdBlocker.globalSiteExceptions = browserState.siteExceptions
            AdBlocker.globalSiteShieldOverrides = browserState.siteShieldOverrides
            AdBlocker.ensureServiceWorkerHooked()

            AndroidTabWebViewPool.getOrCreate(tabId, ctx) { c ->
                PeachNativeWebView(c).apply {
                    onPermissionRequestHandler = handlePermissionRequest
                    onPermissionRequestCanceledHandler = handlePermissionRequestCanceled
                    isBackgroundPlayActive = browserState.isBackgroundPlayEnabled
                    isShieldEnabled = browserState.isAdBlockEnabled
                    isFarblingEnabled = browserState.isFarblingEnabled
                    isTrackingProtectionEnabled = browserState.isTrackingProtectionEnabled
                    isDeAmpEnabled = browserState.isDeAmpEnabled
                    isPrivateMode = browserState.isPrivateMode
                    siteShieldOverrides = browserState.siteShieldOverrides
                    siteExceptions = browserState.siteExceptions
                    appliedReloadTrigger = browserState.shouldReloadTrigger
                    isNestedScrollingEnabled = true

                    onImageLongPressHandler = { imgUrl -> longPressedImageUrl = imgUrl }
                    setOnLongClickListener { v ->
                        val wv = v as? WebView ?: return@setOnLongClickListener false
                        val hit = wv.hitTestResult
                        if (hit.type == WebView.HitTestResult.IMAGE_TYPE ||
                            hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
                        ) {
                            val extraUrl = hit.extra
                            if (!extraUrl.isNullOrBlank()) {
                                onImageLongPressHandler?.invoke(extraUrl)
                                return@setOnLongClickListener true
                            }
                        }
                        false
                    }
                    setDownloadListener { downloadUrl, userAgent, contentDisposition, mimetype, _ ->
                        val currentCtx = (context as? MutableContextWrapper)?.baseContext ?: context
                        enqueuePeachDownload(currentCtx, downloadUrl, userAgent, contentDisposition, mimetype, browserViewModel)
                    }

                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        cacheMode = WebSettings.LOAD_DEFAULT
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        setSupportMultipleWindows(true)
                        javaScriptCanOpenWindowsAutomatically = true
                        allowFileAccess = false
                        allowContentAccess = true
                        mediaPlaybackRequiresUserGesture = false
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        setSupportZoom(true)
                        builtInZoomControls = true
                        displayZoomControls = false
                        textZoom = 100
                        layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
                        val defaultUa = userAgentString ?: ""
                        userAgentString = defaultUa
                            .replace("; wv)", ")")
                            .replace("; wv;", ";")
                            .replace("; wv", "")
                            .replace(Regex("Version/\\d+\\.\\d+\\s?"), "")
                            .trim()
                    }

                    if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                        try {
                            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
                        } catch (_: Exception) {}
                    }

                    try {
                        CookieManager.getInstance().setAcceptCookie(true)
                    } catch (_: Exception) {}

                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            if (request == null) return null
                            val reqUri = request.url ?: return super.shouldInterceptRequest(view, request)
                            val reqHost = (reqUri.host ?: "").lowercase()
                            val nativeView = view as? PeachNativeWebView

                            if (request.isForMainFrame) {
                                val normalizedMain = UrlSanitizer.extractHost(reqHost)
                                if (normalizedMain.isNotBlank()) {
                                    nativeView?.currentMainFrameHost = normalizedMain
                                    AdBlocker.currentMainFrameHost = normalizedMain
                                }
                                return super.shouldInterceptRequest(view, request)
                            }

                            if (reqHost.isBlank()) return super.shouldInterceptRequest(view, request)

                            val refererHeader = request.requestHeaders?.get("Referer")
                                ?: request.requestHeaders?.get("referer")
                                ?: ""
                            val pageOriginHost = UrlSanitizer.extractHost(refererHeader)
                            val effectiveOriginHost = pageOriginHost.ifBlank {
                                nativeView?.currentMainFrameHost ?: ""
                            }

                            if (nativeView?.isSiteException(reqHost) == true ||
                                (effectiveOriginHost.isNotBlank() && nativeView?.isSiteException(effectiveOriginHost) == true) ||
                                UrlSanitizer.isAuthOrOAuthUrl(reqUri.toString())
                            ) {
                                return super.shouldInterceptRequest(view, request)
                            }

                            val shieldActive = if (effectiveOriginHost.isNotBlank()) {
                                nativeView?.isShieldActiveForHost(effectiveOriginHost) ?: true
                            } else {
                                nativeView?.isShieldActiveForHost(reqHost) ?: true
                            }

                            if (shieldActive && AdBlocker.isAdRequest(reqUri)) {
                                AdBlocker.recordBlocked(effectiveOriginHost.ifBlank { reqHost })
                                return AdBlocker.createEmptyResponse()
                            }

                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun onPageStarted(view: WebView?, pageUrl: String?, favicon: Bitmap?) {
                            super.onPageStarted(view, pageUrl, favicon)
                            AndroidTabWebViewPool.stopTabMediaStreams(tabId)
                            SessionPermissionManager.clearTabPermissions(tabId)
                            pendingOriginPrompts.forEach { req ->
                                try { req.deny() } catch (_: Exception) {}
                            }
                            pendingOriginPrompts.clear()
                            AndroidContextHolder.isSensorConsentFlowActive = pendingPermissionRequest != null
                            val canBack = if (view is PeachNativeWebView) view.canGoBackSmartly() else (view?.canGoBack() == true)
                            controller?.isLoading = true
                            controller?.canGoBack = canBack
                            controller?.canGoForward = view?.canGoForward() == true
                            if (pageUrl != null) {
                                lastLoadedUrl = pageUrl
                                controller?.currentUrl = pageUrl
                                browserViewModel.processIntent(BrowserIntent.UrlChanged(pageUrl))
                            }
                            browserViewModel.processIntent(
                                BrowserIntent.UpdateTabNavState(
                                    tabId = tabId,
                                    canGoBack = canBack,
                                    canGoForward = view?.canGoForward() == true,
                                    url = pageUrl ?: "",
                                    title = view?.title ?: ""
                                )
                            )
                            val currentHost = UrlSanitizer.extractHost(pageUrl ?: "")
                            hasPlayingMedia = false
                            if (tabId == browserViewModel.state.value.mediaTabId) {
                                browserViewModel.processIntent(BrowserIntent.UpdateMediaMetadata("", "", "", false, tabId))
                            }
                            if (currentHost.isNotBlank()) {
                                currentMainFrameHost = currentHost
                                AdBlocker.currentMainFrameHost = currentHost
                            }
                            applyShieldSettings(this@apply, currentHost)

                            val isException = isSiteException(currentHost)
                            val isShieldActive = isShieldActiveForHost(currentHost)
                            val isFarblingActive = isFarblingActiveForHost(currentHost)
                            val isBgActive = isBackgroundPlayActive

                            view?.evaluateJavascript(
                                "window.__PEACH_CONFIG__ = { shieldActive: $isShieldActive, farblingActive: $isFarblingActive, bgPlayActive: $isBgActive, isSiteException: $isException };",
                                null
                            )

                            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                                view?.evaluateJavascript(MEDIA_STREAM_TRACKER_SCRIPT, null)
                                if (isShieldActive && shieldScript.isNotBlank()) {
                                    view?.evaluateJavascript(shieldScript, null)
                                }
                                if (isFarblingActive && farblingScript.isNotBlank()) {
                                    view?.evaluateJavascript("window.__PEACH_SESSION_SALT__ = $sessionEntropySalt;\n" + farblingScript, null)
                                }
                                if (isBgActive && backgroundScript.isNotBlank()) {
                                    view?.evaluateJavascript(backgroundScript, null)
                                }
                                if (mediaDetectorScript.isNotBlank()) {
                                    view?.evaluateJavascript(mediaDetectorScript, null)
                                }
                            }
                        }

                        override fun onPageFinished(view: WebView?, pageUrl: String?) {
                            super.onPageFinished(view, pageUrl)
                            try {
                                CookieManager.getInstance().flush()
                            } catch (_: Exception) {}

                            val pageHost = UrlSanitizer.extractHost(pageUrl ?: "")
                            if (pageHost.isNotBlank()) {
                                redirectCountByOrigin.remove(pageHost)
                            }

                            val canBack = if (view is PeachNativeWebView) view.canGoBackSmartly() else (view?.canGoBack() == true)
                            controller?.isLoading = false
                            controller?.canGoBack = canBack
                            controller?.canGoForward = view?.canGoForward() == true
                            val pageTitle = view?.title ?: ""
                            if (pageUrl != null) {
                                lastLoadedUrl = pageUrl
                                controller?.currentUrl = pageUrl
                                controller?.currentTitle = pageTitle
                                browserViewModel.processIntent(BrowserIntent.PageLoaded(pageUrl, pageTitle))
                            }
                            browserViewModel.processIntent(
                                BrowserIntent.UpdateTabNavState(
                                    tabId = tabId,
                                    canGoBack = canBack,
                                    canGoForward = view?.canGoForward() == true,
                                    url = pageUrl ?: "",
                                    title = pageTitle
                                )
                            )
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            super.onReceivedError(view, request, error)
                            if (request?.isForMainFrame == true) {
                                controller?.isLoading = false
                                val failingUrl = request.url?.toString() ?: ""
                                val errorDescription = error?.description?.toString() ?: "Unable to connect to the server."
                                val errorCode = error?.errorCode ?: -1
                                if (errorCode == ERROR_UNKNOWN || errorCode == -1) return
                                val errorHtml = buildErrorHtml(errorDescription, failingUrl)
                                view?.loadDataWithBaseURL(failingUrl, errorHtml, "text/html", "UTF-8", failingUrl)
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onReceivedError(
                            view: WebView?,
                            errorCode: Int,
                            description: String?,
                            failingUrl: String?
                        ) {
                            super.onReceivedError(view, errorCode, description, failingUrl)
                            if (failingUrl == view?.url || failingUrl == lastLoadedUrl) {
                                controller?.isLoading = false
                                if (errorCode == ERROR_UNKNOWN || errorCode == -1) return
                                val desc = description ?: "Unable to connect to the server."
                                val targetUrl = failingUrl ?: ""
                                val errorHtml = buildErrorHtml(desc, targetUrl)
                                view?.loadDataWithBaseURL(targetUrl, errorHtml, "text/html", "UTF-8", targetUrl)
                            }
                        }

                        override fun onReceivedHttpError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            errorResponse: WebResourceResponse?
                        ) {
                            super.onReceivedHttpError(view, request, errorResponse)
                            if (request?.isForMainFrame == true) controller?.isLoading = false
                        }

                        override fun onReceivedSslError(
                            view: WebView?,
                            handler: SslErrorHandler?,
                            error: SslError?
                        ) {
                            controller?.isLoading = false
                            super.onReceivedSslError(view, handler, error)
                        }

                        override fun onRenderProcessGone(
                            view: WebView?,
                            detail: RenderProcessGoneDetail?
                        ): Boolean {
                            val failedUrl = (view as? PeachNativeWebView)?.lastSyncedBackUrl
                                ?.takeIf { it.isNotBlank() }
                                ?: lastLoadedUrl
                                ?: url
                            if (AndroidTabWebViewPool.get(tabId) != null) {
                                AndroidTabWebViewPool.remove(tabId)
                            } else if (view != null) {
                                try {
                                    (view.parent as? ViewGroup)?.removeView(view)
                                    view.destroy()
                                } catch (_: Exception) {}
                            }
                            if (tabId == browserViewModel.state.value.activeTabId) {
                                recoveryUrl = failedUrl
                                renderGeneration += 1
                            }
                            return true
                        }

                        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                            super.doUpdateVisitedHistory(view, url, isReload)
                            val canBack = if (view is PeachNativeWebView) view.canGoBackSmartly() else (view?.canGoBack() == true)
                            controller?.canGoBack = canBack
                            controller?.canGoForward = view?.canGoForward() == true
                            if (!url.isNullOrBlank()) {
                                controller?.currentUrl = url
                                browserViewModel.processIntent(
                                    BrowserIntent.UpdateTabNavState(
                                        tabId = tabId,
                                        canGoBack = canBack,
                                        canGoForward = view?.canGoForward() == true,
                                        url = url,
                                        title = view?.title ?: ""
                                    )
                                )
                            }
                        }

                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val reqUrl = request?.url?.toString() ?: return false
                            if (!request.isForMainFrame) return false
                            return handleUrlLoading(view, reqUrl, isRedirect = request.isRedirect)
                        }

                        @Deprecated("Deprecated in Java")
                        override fun shouldOverrideUrlLoading(view: WebView?, reqUrl: String?): Boolean {
                            if (reqUrl.isNullOrBlank()) return false
                            return handleUrlLoading(view, reqUrl, isRedirect = false)
                        }

                        private fun handleUrlLoading(view: WebView?, reqUrl: String, isRedirect: Boolean): Boolean {
                            if (reqUrl.startsWith("http://", ignoreCase = true) ||
                                reqUrl.startsWith("https://", ignoreCase = true)
                            ) {
                                if (isRedirect || UrlSanitizer.isAuthOrOAuthUrl(reqUrl)) {
                                    return false
                                }
                                val host = UrlSanitizer.extractHost(reqUrl)
                                if (host.isBlank() || !isShieldActiveForHost(host)) {
                                    return false
                                }
                                val redirectCount = redirectCountByOrigin.getOrDefault(host, 0)
                                if (redirectCount >= 2) return false

                                var targetUrl = reqUrl
                                if (isDeAmpEnabled) targetUrl = UrlSanitizer.deAmp(targetUrl)
                                if (isTrackingProtectionEnabled) targetUrl = UrlSanitizer.stripTrackingParams(targetUrl)
                                if (targetUrl != reqUrl && !UrlSanitizer.isAuthOrOAuthUrl(targetUrl)) {
                                    redirectCountByOrigin[host] = redirectCount + 1
                                    val newHost = UrlSanitizer.extractHost(targetUrl)
                                    if (newHost.isNotBlank()) {
                                        currentMainFrameHost = newHost
                                        AdBlocker.currentMainFrameHost = newHost
                                    }
                                    val headers = privacyHeadersForHost(newHost.ifBlank { host })
                                    view?.post {
                                        if (headers.isNotEmpty()) view.loadUrl(targetUrl, headers)
                                        else view.loadUrl(targetUrl)
                                    }
                                    return true
                                }
                                return false
                            } else if (UrlSanitizer.isUnsafeScheme(reqUrl)) {
                                return true
                            } else if (reqUrl.startsWith("file://", ignoreCase = true) ||
                                reqUrl.startsWith("content://", ignoreCase = true) ||
                                reqUrl.startsWith("about:", ignoreCase = true) ||
                                reqUrl.startsWith("blob:", ignoreCase = true)
                            ) {
                                return false
                            }
                            val targetCtx = view?.context ?: return true
                            safeStartExternalIntent(targetCtx, reqUrl, view)
                            return true
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            super.onProgressChanged(view, newProgress)
                            controller?.progress = newProgress / 100f
                        }

                        override fun onReceivedTitle(view: WebView?, title: String?) {
                            super.onReceivedTitle(view, title)
                            if (title != null) controller?.currentTitle = title
                        }

                        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                            if (view == null) return
                            val act = context.findActivity() ?: return
                            val decorView = act.window.decorView as? ViewGroup ?: return

                            if (customView != null) hideCustomViewIfShowing()

                            customView = view
                            customViewCallback = callback
                            originalOrientation = act.requestedOrientation

                            val container = FrameLayout(act).apply {
                                setBackgroundColor(android.graphics.Color.BLACK)
                                addView(
                                    view,
                                    FrameLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                )
                            }
                            customViewContainer = container
                            decorView.addView(
                                container,
                                ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            )

                            val windowInsetsController = WindowCompat.getInsetsController(act.window, decorView)
                            windowInsetsController.systemBarsBehavior =
                                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                            windowInsetsController.hide(WindowInsetsCompat.Type.systemBars())

                            act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            onFullscreenChanged?.invoke(true)
                        }

                        override fun onHideCustomView() {
                            hideCustomViewIfShowing()
                        }

                        override fun onPermissionRequest(request: PermissionRequest?) {
                            if (request == null) return
                            val handler = onPermissionRequestHandler
                            if (handler != null) handler(request) else request.deny()
                        }

                        override fun onPermissionRequestCanceled(request: PermissionRequest?) {
                            if (request != null) {
                                onPermissionRequestCanceledHandler?.invoke(request)
                                SessionPermissionManager.revokeSitePermissions(tabId, request.origin.toString())
                            }
                        }

                        override fun onCreateWindow(
                            view: WebView?,
                            isDialog: Boolean,
                            isUserGesture: Boolean,
                            resultMsg: Message?
                        ): Boolean {
                            if (resultMsg == null || view == null || !isUserGesture) return false
                            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                            val act = view.context.findActivity() ?: return false
                            if (act.isFinishing || act.isDestroyed) return false

                            (view as? PeachNativeWebView)?.dismissOAuthPopupIfShowing()

                            val popupWebView = WebView(act).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    setSupportMultipleWindows(false)
                                    javaScriptCanOpenWindowsAutomatically = true
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                    userAgentString = view.settings.userAgentString
                                    try {
                                        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                                            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(this, emptySet())
                                        }
                                    } catch (_: Exception) {}
                                }
                                try {
                                    val cm = CookieManager.getInstance()
                                    cm.setAcceptCookie(true)
                                    // OAuth/SSO popups require third-party cookies for cross-origin login handshakes.
                                    cm.setAcceptThirdPartyCookies(this, true)
                                } catch (_: Exception) {}
                            }

                            val rootLayout = LinearLayout(act).apply {
                                orientation = LinearLayout.VERTICAL
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            }

                            val headerBar = LinearLayout(act).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setBackgroundColor(android.graphics.Color.parseColor("#F5F3F9"))
                                val padH = (16 * act.resources.displayMetrics.density).toInt()
                                val padV = (10 * act.resources.displayMetrics.density).toInt()
                                setPadding(padH, padV, padH, padV)
                            }

                            val titleView = TextView(act).apply {
                                text = "Sign In"
                                textSize = 14f
                                typeface = android.graphics.Typeface.DEFAULT_BOLD
                                setTextColor(android.graphics.Color.parseColor("#1E1E2E"))
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            }

                            val hostView = TextView(act).apply {
                                text = "Loading..."
                                textSize = 11f
                                setTextColor(android.graphics.Color.parseColor("#6B6B76"))
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            }

                            val titleContainer = LinearLayout(act).apply {
                                orientation = LinearLayout.VERTICAL
                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                                addView(titleView)
                                addView(hostView)
                            }

                            val closeBtn = TextView(act).apply {
                                text = "✕"
                                textSize = 18f
                                setTextColor(android.graphics.Color.parseColor("#6C4AB6"))
                                val pad = (6 * act.resources.displayMetrics.density).toInt()
                                setPadding(pad, 0, pad, 0)
                                setOnClickListener {
                                    (view as? PeachNativeWebView)?.dismissOAuthPopupIfShowing()
                                }
                            }

                            headerBar.addView(titleContainer)
                            headerBar.addView(closeBtn)
                            rootLayout.addView(
                                headerBar,
                                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                            )
                            rootLayout.addView(
                                popupWebView,
                                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                            )

                            val dialog = Dialog(act, android.R.style.Theme_DeviceDefault_Light_NoActionBar).apply {
                                setContentView(rootLayout)
                                setCancelable(true)
                                window?.let { w ->
                                    WindowCompat.setDecorFitsSystemWindows(w, true)
                                }
                                setOnDismissListener {
                                    try { CookieManager.getInstance().flush() } catch (_: Exception) {}
                                    try {
                                        popupWebView.stopLoading()
                                        popupWebView.destroy()
                                    } catch (_: Exception) {}
                                    (view as? PeachNativeWebView)?.currentOAuthDialog = null
                                    (view as? PeachNativeWebView)?.currentOAuthWebView = null
                                }
                            }

                            (view as? PeachNativeWebView)?.currentOAuthDialog = dialog
                            (view as? PeachNativeWebView)?.currentOAuthWebView = popupWebView

                            popupWebView.webChromeClient = object : WebChromeClient() {
                                override fun onReceivedTitle(view: WebView?, title: String?) {
                                    super.onReceivedTitle(view, title)
                                    if (!title.isNullOrBlank()) titleView.text = title
                                }

                                override fun onCloseWindow(window: WebView?) {
                                    try { CookieManager.getInstance().flush() } catch (_: Exception) {}
                                    (view as? PeachNativeWebView)?.dismissOAuthPopupIfShowing()
                                }
                            }

                            popupWebView.webViewClient = object : WebViewClient() {
                                override fun onPageStarted(v: WebView?, url: String?, favicon: Bitmap?) {
                                    super.onPageStarted(v, url, favicon)
                                    if (url != null) {
                                        val host = UrlSanitizer.extractHost(url)
                                        val schemeIcon = if (url.startsWith("https://", ignoreCase = true)) "🔒 " else "⚠️ "
                                        hostView.text = "$schemeIcon$host"
                                    }
                                }

                                override fun onPageFinished(v: WebView?, url: String?) {
                                    super.onPageFinished(v, url)
                                    if (url != null) {
                                        val host = UrlSanitizer.extractHost(url)
                                        val schemeIcon = if (url.startsWith("https://", ignoreCase = true)) "🔒 " else "⚠️ "
                                        hostView.text = "$schemeIcon$host"
                                    }
                                    try { CookieManager.getInstance().flush() } catch (_: Exception) {}
                                }

                                override fun onRenderProcessGone(
                                    v: WebView?,
                                    detail: RenderProcessGoneDetail?
                                ): Boolean {
                                    (view as? PeachNativeWebView)?.dismissOAuthPopupIfShowing()
                                    return true
                                }

                                override fun shouldOverrideUrlLoading(v: WebView?, request: WebResourceRequest?): Boolean {
                                    val u = request?.url?.toString() ?: ""
                                    val lower = u.trim().lowercase()
                                    if (lower.startsWith("file:") ||
                                        lower.startsWith("content:") ||
                                        UrlSanitizer.isUnsafeScheme(u)
                                    ) {
                                        return true
                                    }
                                    if (lower.startsWith("http://") ||
                                        lower.startsWith("https://") ||
                                        lower.startsWith("about:") ||
                                        lower.startsWith("blob:")
                                    ) {
                                        return false
                                    }
                                    val targetCtx = v?.context ?: return true
                                    safeStartExternalIntent(targetCtx, u, v)
                                    return true
                                }
                            }

                            try {
                                dialog.show()
                            } catch (_: Exception) {
                                (view as? PeachNativeWebView)?.dismissOAuthPopupIfShowing()
                                return false
                            }
                            transport.webView = popupWebView
                            resultMsg.sendToTarget()
                            return true
                        }

                        override fun onCloseWindow(window: WebView?) {
                            super.onCloseWindow(window)
                            dismissOAuthPopupIfShowing()
                        }
                    }

                    val nativeWebView = this
                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onMediaStateChanged(isPlaying: Boolean) {
                                mainHandler.post {
                                    if (AndroidTabWebViewPool.get(tabId) !== nativeWebView) return@post
                                    nativeWebView.hasPlayingMedia = isPlaying
                                    browserViewModel.processIntent(BrowserIntent.SetAudioPlaying(isPlaying, tabId))
                                }
                            }

                            @JavascriptInterface
                            fun onMediaMetadataUpdated(title: String, artist: String, artworkUrl: String, isPlaying: Boolean) {
                                mainHandler.post {
                                    if (AndroidTabWebViewPool.get(tabId) !== nativeWebView) return@post
                                    browserViewModel.processIntent(
                                        BrowserIntent.UpdateMediaMetadata(title, artist, artworkUrl, isPlaying, tabId)
                                    )
                                }
                            }

                            @JavascriptInterface
                            fun isShieldActive(host: String): Boolean {
                                val pageHost = UrlSanitizer.extractHost(nativeWebView.currentMainFrameHost)
                                val cleanHost = UrlSanitizer.extractHost(host)
                                val queryHost = if (cleanHost.isBlank() || pageHost.isBlank() || cleanHost == pageHost || cleanHost.endsWith(".$pageHost")) cleanHost else pageHost
                                return nativeWebView.isShieldActiveForHost(queryHost)
                            }

                            @JavascriptInterface
                            fun isFarblingActive(host: String): Boolean {
                                val pageHost = UrlSanitizer.extractHost(nativeWebView.currentMainFrameHost)
                                val cleanHost = UrlSanitizer.extractHost(host)
                                val queryHost = if (cleanHost.isBlank() || pageHost.isBlank() || cleanHost == pageHost || cleanHost.endsWith(".$pageHost")) cleanHost else pageHost
                                return nativeWebView.isFarblingActiveForHost(queryHost)
                            }

                            @JavascriptInterface
                            fun isSiteException(host: String): Boolean {
                                val pageHost = UrlSanitizer.extractHost(nativeWebView.currentMainFrameHost)
                                val cleanHost = UrlSanitizer.extractHost(host)
                                if (pageHost.isBlank() || (cleanHost != pageHost && !cleanHost.endsWith(".$pageHost"))) {
                                    return false
                                }
                                return nativeWebView.isSiteException(cleanHost)
                            }

                            @JavascriptInterface
                            fun isBackgroundPlayActive(): Boolean = nativeWebView.isBackgroundPlayActive
                        },
                        "PeachNativeBridge"
                    )

                    onFullscreenChanged = { isFullscreen -> controller?.isCustomViewShowing = isFullscreen }
                    controller?.hideCustomViewAction = { hideCustomViewIfShowing() }
                    controller?.pauseMediaAction = { AndroidTabWebViewPool.pauseAllMedia() }
                    controller?.resumeMediaAction = { browserViewModel.state.value.mediaTabId?.let { AndroidTabWebViewPool.resumeActiveMedia(it) } }
                    controller?.goBackAction = {
                        if (!goBackSmartly()) {
                            controller.canGoBack = false
                            browserViewModel.processIntent(BrowserIntent.GoHome)
                        }
                    }
                    controller?.goForwardAction = { if (canGoForward()) goForward() }
                    controller?.reloadAction = { reload() }
                    controller?.stopLoadingAction = { stopLoading() }
                    controller?.loadUrlAction = { newUrl ->
                        lastLoadedUrl = newUrl
                        val targetHost = UrlSanitizer.extractHost(newUrl)
                        if (targetHost.isNotBlank()) {
                            currentMainFrameHost = targetHost
                            AdBlocker.currentMainFrameHost = targetHost
                        }
                        applyShieldSettings(this, targetHost)
                        val headers = privacyHeadersForHost(targetHost)
                        if (headers.isNotEmpty()) loadUrl(newUrl, headers) else loadUrl(newUrl)
                    }

                    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                        try {
                            WebViewCompat.addDocumentStartJavaScript(this, MEDIA_STREAM_TRACKER_SCRIPT, setOf("*"))
                            if (shieldScript.isNotBlank()) {
                                WebViewCompat.addDocumentStartJavaScript(this, shieldScript, setOf("*"))
                            }
                            if (farblingScript.isNotBlank()) {
                                WebViewCompat.addDocumentStartJavaScript(this, "window.__PEACH_SESSION_SALT__ = $sessionEntropySalt;\n" + farblingScript, setOf("*"))
                            }
                            if (backgroundScript.isNotBlank()) {
                                WebViewCompat.addDocumentStartJavaScript(this, backgroundScript, setOf("*"))
                            }
                            if (mediaDetectorScript.isNotBlank()) {
                                WebViewCompat.addDocumentStartJavaScript(this, mediaDetectorScript, setOf("*"))
                            }
                        } catch (_: Exception) {}
                    }

                    val startUrl = recoveryUrl?.takeIf { it.isNotBlank() }
                        ?: AndroidTabWebViewPool.consumeResetRecoveryUrl(tabId)?.takeIf { it.isNotBlank() }
                        ?: url
                    if (startUrl.isNotBlank()) {
                        recoveryUrl = null
                        lastLoadedUrl = startUrl
                        val initialHost = UrlSanitizer.extractHost(startUrl)
                        if (initialHost.isNotBlank()) {
                            currentMainFrameHost = initialHost
                            AdBlocker.currentMainFrameHost = initialHost
                        }
                        applyShieldSettings(this, initialHost)
                        val headers = privacyHeadersForHost(initialHost)
                        if (headers.isNotEmpty()) loadUrl(startUrl, headers) else loadUrl(startUrl)
                    }
                }
            }
        },
        update = { webView ->
            webView.onImageLongPressHandler = { imgUrl -> longPressedImageUrl = imgUrl }
            webView.onPermissionRequestHandler = handlePermissionRequest
            webView.onPermissionRequestCanceledHandler = handlePermissionRequestCanceled
            webView.onFullscreenChanged = { isFullscreen -> controller?.isCustomViewShowing = isFullscreen }
            controller?.hideCustomViewAction = { webView.hideCustomViewIfShowing() }
            controller?.pauseMediaAction = { AndroidTabWebViewPool.pauseAllMedia() }
            controller?.resumeMediaAction = { browserViewModel.state.value.mediaTabId?.let { AndroidTabWebViewPool.resumeActiveMedia(it) } }

            AdBlocker.globalShieldEnabled = browserState.isAdBlockEnabled
            AdBlocker.globalSiteExceptions = browserState.siteExceptions
            AdBlocker.globalSiteShieldOverrides = browserState.siteShieldOverrides

            webView.isBackgroundPlayActive = browserState.isBackgroundPlayEnabled
            webView.isShieldEnabled = browserState.isAdBlockEnabled
            webView.isFarblingEnabled = browserState.isFarblingEnabled
            webView.isTrackingProtectionEnabled = browserState.isTrackingProtectionEnabled
            webView.isDeAmpEnabled = browserState.isDeAmpEnabled
            webView.isPrivateMode = browserState.isPrivateMode
            webView.siteShieldOverrides = browserState.siteShieldOverrides
            webView.siteExceptions = browserState.siteExceptions

            val currentHost = webView.currentMainFrameHost
            applyShieldSettings(webView, currentHost)

            if (webView.appliedReloadTrigger != browserState.shouldReloadTrigger) {
                webView.appliedReloadTrigger = browserState.shouldReloadTrigger
                val isException = webView.isSiteException(currentHost)
                val isShieldActive = webView.isShieldActiveForHost(currentHost)
                val isFarblingActive = webView.isFarblingActiveForHost(currentHost)
                val isBgActive = webView.isBackgroundPlayActive
                webView.evaluateJavascript(
                    "window.__PEACH_CONFIG__ = { shieldActive: $isShieldActive, farblingActive: $isFarblingActive, bgPlayActive: $isBgActive, isSiteException: $isException };",
                    null
                )
                val targetReloadUrl = browserState.currentUrl
                if (!webView.url.isNullOrBlank()) {
                    webView.reload()
                } else if (targetReloadUrl.isNotBlank()) {
                    val headers = webView.privacyHeadersForHost(currentHost)
                    if (headers.isNotEmpty()) webView.loadUrl(targetReloadUrl, headers)
                    else webView.loadUrl(targetReloadUrl)
                }
            }

            val syncedUrl = webView.url ?: ""
            if (syncedUrl != webView.lastSyncedBackUrl) {
                webView.lastSyncedBackUrl = syncedUrl
                controller?.canGoBack = webView.canGoBackSmartly()
                controller?.canGoForward = webView.canGoForward()
            } else {
                controller?.canGoBack = webView.cachedCanGoBackSmartly
            }

            controller?.goBackAction = {
                if (!webView.goBackSmartly()) {
                    controller.canGoBack = false
                    browserViewModel.processIntent(BrowserIntent.GoHome)
                }
            }
            controller?.goForwardAction = { if (webView.canGoForward()) webView.goForward() }
            controller?.reloadAction = { webView.reload() }
            controller?.stopLoadingAction = { webView.stopLoading() }
            controller?.loadUrlAction = { newUrl ->
                lastLoadedUrl = newUrl
                val targetHost = UrlSanitizer.extractHost(newUrl)
                if (targetHost.isNotBlank()) {
                    webView.currentMainFrameHost = targetHost
                    AdBlocker.currentMainFrameHost = targetHost
                }
                applyShieldSettings(webView, targetHost)
                val headers = webView.privacyHeadersForHost(targetHost)
                if (headers.isNotEmpty()) webView.loadUrl(newUrl, headers) else webView.loadUrl(newUrl)
            }
        }
    )
    }

    val activeImageUrl = longPressedImageUrl
    if (!activeImageUrl.isNullOrBlank()) {
        @OptIn(ExperimentalMaterial3Api::class)
        ModalBottomSheet(
            onDismissRequest = { longPressedImageUrl = null },
            containerColor = PeachColors.Surface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Text(
                    text = "Image",
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = PeachColors.Ink
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = activeImageUrl,
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 12.sp,
                    color = PeachColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = PeachColors.Border)

                ImageActionRow("📥", "Download image") {
                    val ua = AndroidTabWebViewPool.get(tabId)?.settings?.userAgentString
                    enqueuePeachDownload(context, activeImageUrl, ua, null, "image/*", browserViewModel)
                    longPressedImageUrl = null
                }
                ImageActionRow("🌐", "Open in new tab") {
                    browserViewModel.processIntent(BrowserIntent.AddTab(activeImageUrl))
                    longPressedImageUrl = null
                }
                ImageActionRow("📋", "Copy image link") {
                    try {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Image URL", activeImageUrl))
                        Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
                    } catch (_: Exception) {}
                    longPressedImageUrl = null
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    val activeOriginPrompt = pendingOriginPrompts.firstOrNull()
    if (activeOriginPrompt != null) {
        val req = activeOriginPrompt
        val origin = req.origin.toString()
        val host = UrlSanitizer.extractHost(origin).ifBlank { origin }
        val sensorResources = req.resources.filter {
            it == PermissionRequest.RESOURCE_VIDEO_CAPTURE ||
                it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
        }.toTypedArray()
        val hasCam = sensorResources.any { it == PermissionRequest.RESOURCE_VIDEO_CAPTURE }
        val hasMic = sensorResources.any { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }
        val sensorNames = when {
            hasCam && hasMic -> "camera and microphone"
            hasCam -> "camera"
            hasMic -> "microphone"
            else -> "sensors"
        }

        AlertDialog(
            onDismissRequest = {
                try { req.deny() } catch (_: Exception) {}
                pendingOriginPrompts.remove(req)
                AndroidContextHolder.isSensorConsentFlowActive =
                    pendingPermissionRequest != null || pendingOriginPrompts.isNotEmpty()
            },
            title = {
                Text(
                    text = "Allow $sensorNames?",
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 16.sp,
                    color = PeachColors.Ink
                )
            },
            text = {
                Text(
                    text = "$host is requesting access for this session only. Access is revoked when you leave the site or close the app.",
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 14.sp,
                    color = PeachColors.Muted
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (sensorResources.isNotEmpty()) {
                            SessionPermissionManager.grantResources(tabId, origin, sensorResources)
                            try { req.grant(sensorResources) } catch (_: Exception) {}
                        } else {
                            try { req.deny() } catch (_: Exception) {}
                        }
                        pendingOriginPrompts.remove(req)
                        AndroidContextHolder.isSensorConsentFlowActive =
                            pendingPermissionRequest != null || pendingOriginPrompts.isNotEmpty()
                        if (!AndroidContextHolder.isSensorConsentFlowActive && sensorResources.isNotEmpty()) {
                            requestPostNotificationsLazilyIfNeeded(activity)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = PeachColors.Accent)
                ) {
                    Text("Allow for session", fontFamily = FontFamily.SansSerif)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        try { req.deny() } catch (_: Exception) {}
                        pendingOriginPrompts.remove(req)
                        AndroidContextHolder.isSensorConsentFlowActive =
                            pendingPermissionRequest != null || pendingOriginPrompts.isNotEmpty()
                    }
                ) {
                    Text("Block", fontFamily = FontFamily.SansSerif, color = PeachColors.Accent)
                }
            }
        )
    }

    val clearOnExitEnabled by rememberUpdatedState(browserState.isClearSessionOnExitEnabled || browserState.isPrivateMode)
    DisposableEffect(lifecycleOwner, tabId) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY && activity?.isFinishing == true) {
                SessionPermissionManager.clearAllPermissions()
                if (clearOnExitEnabled) clearBrowserSession()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            AndroidTabWebViewPool.get(tabId)?.hideCustomViewIfShowing()
            AndroidTabWebViewPool.get(tabId)?.dismissOAuthPopupIfShowing()
            try { pendingPermissionRequest?.deny() } catch (_: Exception) {}
            pendingOriginPrompts.forEach { req ->
                try { req.deny() } catch (_: Exception) {}
            }
            pendingOriginPrompts.clear()
            pendingPermissionRequest = null
            AndroidContextHolder.isSensorConsentFlowActive = false
            if (activity?.isFinishing == true) {
                SessionPermissionManager.clearAllPermissions()
                if (clearOnExitEnabled) clearBrowserSession()
            }
        }
    }
}

@Composable
private fun ImageActionRow(icon: String, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(icon, fontSize = 18.sp)
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = label,
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Medium,
            fontSize = 15.sp,
            color = PeachColors.Ink
        )
    }
}
