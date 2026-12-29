package com.example.peachbrowser.webview

import android.Manifest
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.WebViewFeature
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.viewmodel.BrowserViewModel
import com.example.peachbrowser.ui.theme.PeachColors
import com.example.peachbrowser.util.AndroidContextHolder
import com.example.peachbrowser.util.ExamPortalWarning
import com.example.peachbrowser.util.SessionPermissionManager
import com.example.peachbrowser.util.UrlSanitizer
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
    val mediaChannel = remember(context) { loadAssetScript(context, "media_channel.js") }
    val privacyScripts = remember(context) {
        listOf(shieldScript, "window.__PEACH_SESSION_SALT__ = $sessionEntropySalt;", farblingScript).joinToString("\n;\n")
    }
    val documentScript = remember(context) {
        listOf(
            MEDIA_STREAM_TRACKER_SCRIPT, mediaChannel, privacyScripts, HOLD_DOWNLOADS,
            backgroundScript, mediaDetectorScript
        ).joinToString("\n;\n")
    }

    val poolResetVersion by AndroidTabWebViewPool.observeTabResetVersion(tabId).collectAsState(initial = 0)
    var pressedTarget by remember(tabId) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var pendingPermissionRequest by remember(tabId) { mutableStateOf<PermissionRequest?>(null) }
    // Android can deliver a result after the requesting page has navigated away.
    // Keep the launcher busy until that result arrives, even if the request was cancelled.
    var awaitingPermissionResult by remember(tabId) { mutableStateOf(false) }
    val pendingOriginPrompts = remember(tabId) { mutableStateListOf<PermissionRequest>() }

    fun updateConsentState() {
        AndroidContextHolder.isSensorConsentFlowActive =
            pendingPermissionRequest != null || pendingOriginPrompts.isNotEmpty()
    }

    fun blockPrompt(request: PermissionRequest) {
        if (pendingOriginPrompts.remove(request)) runCatching { request.deny() }
        updateConsentState()
    }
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

    fun isCurrentOrigin(request: PermissionRequest): Boolean {
        val webView = AndroidTabWebViewPool.get(tabId) ?: return false
        if (!webView.isAttachedToWindow || browserViewModel.state.value.activeTabId != tabId) return false
        val page = Uri.parse(webView.url ?: return false)
        val origin = request.origin
        fun Uri.httpsPort() = if (port == -1) 443 else port
        return page.scheme == "https" && origin.scheme == "https" && !page.host.isNullOrBlank() &&
            page.host.equals(origin.host, ignoreCase = true) && page.httpsPort() == origin.httpsPort()
    }

    fun sensorResourcesFor(request: PermissionRequest) = request.resources.filter {
        it == PermissionRequest.RESOURCE_VIDEO_CAPTURE || it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
    }.toTypedArray()

    fun missingPermissions(resources: Array<String>) = resources.map {
        if (it == PermissionRequest.RESOURCE_VIDEO_CAPTURE) Manifest.permission.CAMERA
        else Manifest.permission.RECORD_AUDIO
    }.distinct().filter {
        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
    }

    fun finishSensorRequest(request: PermissionRequest) {
        val resources = sensorResourcesFor(request)
        if (!isCurrentOrigin(request) || resources.isEmpty() || missingPermissions(resources).isNotEmpty() ||
            !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        ) {
            runCatching { request.deny() }
            return
        }
        if (runCatching { request.grant(resources) }.isSuccess) {
            SessionPermissionManager.grantResources(tabId, request.origin.toString(), resources)
            requestPostNotificationsLazilyIfNeeded(activity)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val request = pendingPermissionRequest
        pendingPermissionRequest = null
        awaitingPermissionResult = false
        updateConsentState()
        if (permissions.values.any { it }) revokeOsSensorPermissionsOnKill(context)
        if (request != null) {
            if (permissions.isNotEmpty() && permissions.values.all { it }) finishSensorRequest(request)
            else runCatching { request.deny() }
        }
    }

    val handlePermissionRequest: (PermissionRequest) -> Unit = { request ->
        val resources = sensorResourcesFor(request)
        when {
            resources.isEmpty() || !isCurrentOrigin(request) ||
                !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
                (AppBackgroundTracker.isBackgrounded && !awaitingPermissionResult) -> {
                runCatching { request.deny() }
            }
            request === pendingPermissionRequest || request in pendingOriginPrompts -> Unit
            !awaitingPermissionResult && pendingOriginPrompts.isEmpty() &&
                SessionPermissionManager.hasAllResources(tabId, request.origin.toString(), resources) &&
                missingPermissions(resources).isEmpty() -> finishSensorRequest(request)
            else -> {
                pendingOriginPrompts.add(request)
                updateConsentState()
            }
        }
    }

    fun cancelSensorRequests() {
        val waiting = pendingOriginPrompts.toList() + listOfNotNull(pendingPermissionRequest)
        pendingOriginPrompts.clear()
        pendingPermissionRequest = null
        updateConsentState()
        waiting.forEach { req -> runCatching { req.deny() } }
    }

    val handlePermissionRequestCanceled: (PermissionRequest) -> Unit = { request ->
        if (pendingPermissionRequest === request) pendingPermissionRequest = null
        pendingOriginPrompts.remove(request)
        updateConsentState()
    }

    val pageFiles = remember(tabId) { PageFiles() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (browserViewModel.state.value.activeTabId != tabId) pageFiles.cancel()
        pageFiles.receive(context, it)
    }
    val profile = SiteProfiles.resolve(tabId, url, browserState)
    key(tabId, poolResetVersion, profile) {
    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { ctx ->
            AdBlocker.globalShieldEnabled = browserState.isAdBlockEnabled
            AdBlocker.globalSiteExceptions = browserState.siteExceptions
            AdBlocker.globalSiteShieldOverrides = browserState.siteShieldOverrides
            AdBlocker.ensureServiceWorkerHooked()

            AndroidTabWebViewPool.get(tabId)?.let {
                if (it.profileName != profile) AndroidTabWebViewPool.remove(tabId)
            }
            AndroidTabWebViewPool.getOrCreate(tabId, ctx) { c ->
                PeachNativeWebView(c, profile).apply {
                    cancelPendingSensors = ::cancelSensorRequests
                    onPermissionRequestHandler = handlePermissionRequest
                    onPermissionRequestCanceledHandler = handlePermissionRequestCanceled
                    isBackgroundPlayActive = browserState.isBackgroundPlayEnabled
                    updatePrivacy(browserState)
                    appliedReloadTrigger = browserState.shouldReloadTrigger
                    isNestedScrollingEnabled = true

                    onLongPressTarget = { target, image -> pressedTarget = target to image }
                    setOnLongClickListener { v ->
                        val wv = v as? WebView ?: return@setOnLongClickListener false
                        val hit = wv.hitTestResult
                        val image = hit.type == WebView.HitTestResult.IMAGE_TYPE ||
                            hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
                        if (!image && hit.type != WebView.HitTestResult.SRC_ANCHOR_TYPE) return@setOnLongClickListener false
                        val target = hit.extra ?: return@setOnLongClickListener false
                        if (!UrlSanitizer.isWebUrl(target) && !(image && target.startsWith("data:image/"))) {
                            return@setOnLongClickListener false
                        }
                        onLongPressTarget?.invoke(target, image)
                        true
                    }
                    setDownloadListener { downloadUrl, userAgent, contentDisposition, mimetype, _ ->
                        val host = this.context.findActivity() ?: return@setDownloadListener
                        if (downloadDialog != null || host.isFinishing || host.isDestroyed ||
                            !isAttachedToWindow || AppBackgroundTracker.isBackgrounded ||
                            browserViewModel.state.value.activeTabId != tabId
                        ) return@setDownloadListener
                        val page = this.url
                        val sameOrigin = sameDownloadOrigin(page, downloadUrl)
                        val blob = downloadUrl.startsWith("blob:")
                        val source = when {
                            blob && sameOrigin -> UrlSanitizer.extractRawHost(page.orEmpty())
                            downloadUrl.startsWith("data:image/") ||
                                downloadUrl.substringBefore(',').substringBefore(';').equals("data:application/pdf", true) -> "this page"
                            downloadUrl.startsWith("https://", true) && UrlSanitizer.isWebUrl(downloadUrl) ->
                                UrlSanitizer.extractRawHost(downloadUrl)
                            else -> {
                                Toast.makeText(host, "Unsupported or insecure download", Toast.LENGTH_SHORT).show()
                                return@setDownloadListener
                            }
                        }
                        downloadDialog = android.app.AlertDialog.Builder(host)
                            .setTitle("Save to Downloads?")
                            .setMessage("Files from $source remain on this device after you close private browsing.")
                            .setPositiveButton("Download") { _, _ ->
                                if (isAttachedToWindow && this.url == page && browserViewModel.state.value.activeTabId == tabId) {
                                    if (blob || (sameOrigin && !cookies.getCookie(downloadUrl).isNullOrEmpty())) {
                                        savePageFile(downloadUrl, contentDisposition, mimetype, browserViewModel)
                                    } else {
                                        enqueuePeachDownload(host, downloadUrl, userAgent, contentDisposition, mimetype, browserViewModel)
                                    }
                                }
                            }
                            .setNegativeButton("Cancel", null)
                            .setOnDismissListener { downloadDialog = null }
                            .create().also { prompt ->
                                prompt.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                                prompt.show()
                            }
                    }

                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        cacheMode = WebSettings.LOAD_DEFAULT
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        setSupportMultipleWindows(true)
                        javaScriptCanOpenWindowsAutomatically = false
                        allowFileAccess = false
                        allowContentAccess = false
                        setSafeBrowsingEnabled(true)
                        mediaPlaybackRequiresUserGesture = true
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        setSupportZoom(true)
                        builtInZoomControls = true
                        displayZoomControls = false
                        textZoom = browserState.textZoom
                        layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
                    }
                    applyDisplay(browserState, initial = true)

                    if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                        try {
                            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
                        } catch (_: Exception) {}
                    }

                    // Clients live as long as the pooled view. The current composition may
                    // supply a different controller after a tab switch or activity recreation.
                    fun activeController() = boundController?.takeIf {
                        tabId == browserViewModel.state.value.activeTabId && AndroidTabWebViewPool.get(tabId) === this
                    }

                    fun publishNavigation(address: String?, pageTitle: String?) {
                        if (AndroidTabWebViewPool.get(tabId) !== this) return
                        val back = canGoBackSmartly()
                        val forward = canGoForward()
                        if (!address.isNullOrBlank()) lastLoadedUrl = address
                        browserViewModel.processIntent(
                            BrowserIntent.UpdateTabNavState(tabId, back, forward, address.orEmpty(), pageTitle.orEmpty(), signInJourney.isSignInContinuation)
                        )
                        activeController()?.let { current ->
                            current.canGoBack = back
                            current.canGoForward = forward
                            if (!address.isNullOrBlank()) current.currentUrl = address
                            if (pageTitle != null) current.currentTitle = pageTitle
                        }
                    }

                    if (WebViewFeature.isFeatureSupported(WebViewFeature.NAVIGATION_LISTENER)) {
                        WebViewCompat.addNavigationListener(this, object : NavigationListener {
                            override fun onNavigationCompleted(navigation: Navigation) {
                                if (navigation.didCommit() && navigation.isSameDocument &&
                                    navigation.url == this@apply.url) {
                                    publishNavigation(navigation.url, title)
                                }
                            }
                        })
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?, request: WebResourceRequest?
                        ): WebResourceResponse? = filterResource(request)

                        override fun onPageStarted(view: WebView?, pageUrl: String?, favicon: Bitmap?) {
                            super.onPageStarted(view, pageUrl, favicon)
                            if (AndroidTabWebViewPool.get(tabId) !== view) return
                            recovery = null
                            onDocumentStart(pageUrl.orEmpty(), documentScript)
                            userInteracted = false
                            AndroidTabWebViewPool.stopTabMediaStreams(tabId)
                            SessionPermissionManager.clearTabPermissions(tabId)
                            pageDownload?.cancel()
                            this@apply.pageFiles?.cancel()
                            downloadDialog?.dismiss()
                            cancelPendingSensors?.invoke()
                            publishNavigation(pageUrl, "")
                            activeController()?.apply {
                                progress = 0f
                                isLoading = true
                            }
                            hasPlayingMedia = false
                            if (tabId == browserViewModel.state.value.mediaTabId) {
                                browserViewModel.processIntent(BrowserIntent.UpdateMediaMetadata("", "", "", false, tabId))
                            }
                        }

                        override fun onPageFinished(view: WebView?, pageUrl: String?) {
                            super.onPageFinished(view, pageUrl)
                            if (AndroidTabWebViewPool.get(tabId) !== view) return
                            rememberBackHistory(pageUrl)
                            val pageHost = UrlSanitizer.extractHost(pageUrl.orEmpty())
                            redirectCountByOrigin.remove(pageHost)
                            val pageTitle = view?.title.orEmpty()
                            publishNavigation(pageUrl, pageTitle)
                            activeController()?.isLoading = false
                            // PageLoaded records history and operates on the active tab only.
                            if (pageUrl != null && tabId == browserViewModel.state.value.activeTabId) {
                                browserViewModel.processIntent(
                                    BrowserIntent.PageLoaded(pageUrl, pageTitle, signInJourney.isSignInContinuation)
                                )
                            }
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            super.onReceivedError(view, request, error)
                            if (request?.isForMainFrame == true) {
                                activeController()?.isLoading = false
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
                                activeController()?.isLoading = false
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
                            if (request?.isForMainFrame == true) activeController()?.isLoading = false
                        }

                        override fun onReceivedSslError(
                            view: WebView?,
                            handler: SslErrorHandler?,
                            error: SslError?
                        ) {
                            activeController()?.isLoading = false
                            handler?.cancel()
                        }

                        override fun onRenderProcessGone(
                            view: WebView?,
                            detail: RenderProcessGoneDetail?
                        ): Boolean {
                            if (AndroidTabWebViewPool.get(tabId) === view) {
                                AndroidTabWebViewPool.rendererLost(tabId)
                            }
                            return true
                        }

                        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                            super.doUpdateVisitedHistory(view, url, isReload)
                            publishNavigation(url, view?.title)
                        }

                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val reqUrl = request?.url?.toString() ?: return false
                            if (request.url.scheme?.lowercase() in setOf("file", "content")) return true
                            if (!request.isForMainFrame) return false
                            return handleUrlLoading(view, reqUrl, request.isRedirect, request.hasGesture())
                        }

                        @Deprecated("Deprecated in Java")
                        override fun shouldOverrideUrlLoading(view: WebView?, reqUrl: String?): Boolean {
                            if (reqUrl.isNullOrBlank()) return false
                            return handleUrlLoading(view, reqUrl, isRedirect = false)
                        }

                        private fun handleUrlLoading(view: WebView?, reqUrl: String, isRedirect: Boolean, gesture: Boolean = false): Boolean {
                            if (reqUrl.startsWith("http://", ignoreCase = true) ||
                                reqUrl.startsWith("https://", ignoreCase = true)
                            ) {
                                if (!UrlSanitizer.isWebUrl(reqUrl)) return true
                                val upgrade = reqUrl.startsWith("http://", true)
                                if (upgrade && isRedirect) return true
                                val httpsUrl = if (upgrade) "https://" + reqUrl.substringAfter("://") else reqUrl
                                val host = UrlSanitizer.extractHost(httpsUrl)
                                val preserve = signInJourney.preserveNavigation(httpsUrl, gesture, isRedirect)
                                val redirects = redirectCountByOrigin.getOrDefault(host, 0)
                                val filter = !preserve && blocksTrackers(host) && redirects < 2
                                val target = UrlSanitizer.navigationTarget(
                                    httpsUrl, filter && isDeAmpEnabled, filter && isTrackingProtectionEnabled
                                ) ?: return true
                                if (SiteProfiles.resolve(tabId, target, browserViewModel.state.value) != profileName) {
                                    browserViewModel.processIntent(BrowserIntent.UpdateTabNavState(
                                        tabId, false, false, target, "", preserve
                                    ))
                                    return true
                                }
                                restrictBeforeNavigation(target)
                                if (target == reqUrl) return false
                                if (target != httpsUrl) redirectCountByOrigin[host] = redirects + 1
                                val headers = privacyHeadersForHost(UrlSanitizer.extractHost(target))
                                mainHandler.post {
                                    if (view != null && AndroidTabWebViewPool.get(tabId) === view) {
                                        if (headers.isEmpty()) view.loadUrl(target) else view.loadUrl(target, headers)
                                    }
                                }
                                return true
                            } else if (UrlSanitizer.isUnsafeScheme(reqUrl) && !reqUrl.startsWith("intent:", true)) {
                                return true
                            } else if (reqUrl.equals("about:blank", ignoreCase = true) ||
                                reqUrl.startsWith("blob:", ignoreCase = true)
                            ) {
                                return false
                            }
                            if (!gesture || isRedirect || tabId != browserViewModel.state.value.activeTabId) return true
                            val targetCtx = view?.context ?: return true
                            safeStartExternalIntent(targetCtx, reqUrl, view)
                            return true
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onShowFileChooser(
                            webView: WebView, callback: android.webkit.ValueCallback<Array<Uri>>,
                            params: FileChooserParams
                        ): Boolean {
                            val launch = launchPicker
                            val files = this@apply.pageFiles
                            if (launch == null || files == null || activeController() == null ||
                                !isAttachedToWindow || AppBackgroundTracker.isBackgrounded) return false
                            files.open(params, callback, launch)
                            return true
                        }

                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            super.onProgressChanged(view, newProgress)
                            activeController()?.progress = newProgress / 100f
                        }

                        override fun onReceivedTitle(view: WebView?, title: String?) {
                            super.onReceivedTitle(view, title)
                            if (!title.isNullOrBlank()) publishNavigation(null, title)
                        }

                        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                            if (view == null) return
                            val act = this@apply.context.findActivity() ?: return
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

                            val popupWebView = PeachNativeWebView(act, profileName).apply {
                                updatePrivacy(browserViewModel.state.value)
                                isBackgroundPlayActive = false
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    setSafeBrowsingEnabled(true)
                                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    setSupportMultipleWindows(false)
                                    javaScriptCanOpenWindowsAutomatically = false
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                    userAgentString = view.settings.userAgentString
                                    try {
                                        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                                            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(this, emptySet())
                                        }
                                    } catch (_: Exception) {}
                                }
                                // Share first-party session state through WebView's native popup transport.
                                applyDocumentPolicy("")
                                installScripts(privacyScripts)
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
                                text = "New window"
                                textSize = 14f
                                typeface = android.graphics.Typeface.DEFAULT_BOLD
                                setTextColor(android.graphics.Color.parseColor("#1E1E2E"))
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            }

                            val hostView = TextView(act).apply {
                                text = "Loading..."
                                textSize = 13f
                                setTextColor(android.graphics.Color.parseColor("#484555"))
                                maxLines = 2
                                ellipsize = android.text.TextUtils.TruncateAt.START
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
                            val warning = TextView(act).apply {
                                visibility = View.GONE
                                textSize = 14f
                                setTextColor(android.graphics.Color.parseColor("#762B0E"))
                                setBackgroundColor(android.graphics.Color.parseColor("#FFE9DA"))
                                setPadding(24, 16, 24, 16)
                            }
                            rootLayout.addView(warning)
                            rootLayout.addView(
                                popupWebView,
                                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                            )

                            val dialog = Dialog(act, android.R.style.Theme_DeviceDefault_Light_NoActionBar).apply {
                                setContentView(rootLayout)
                                setCancelable(true)
                                window?.let { w ->
                                    if (browserViewModel.state.value.isPrivateMode) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                                    WindowCompat.setDecorFitsSystemWindows(w, true)
                                }
                                setOnDismissListener {
                                    rootLayout.removeView(popupWebView)
                                    try {
                                        popupWebView.stopLoading()
                                        popupWebView.destroy()
                                    } catch (_: Exception) {}
                                    if (view is PeachNativeWebView && view.currentOAuthWebView === popupWebView) {
                                        view.currentOAuthDialog = null
                                        view.currentOAuthWebView = null
                                    }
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
                                    if (view is PeachNativeWebView && view.currentOAuthWebView === window) {
                                        view.dismissOAuthPopupIfShowing()
                                    }
                                }
                            }

                            popupWebView.webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    v: WebView?, request: WebResourceRequest?
                                ): WebResourceResponse? = popupWebView.filterResource(request)

                                override fun onPageStarted(v: WebView?, url: String?, favicon: Bitmap?) {
                                    super.onPageStarted(v, url, favicon)
                                    val target = url.orEmpty()
                                    popupWebView.onDocumentStart(target, privacyScripts)
                                    hostView.text = if (UrlSanitizer.isWebUrl(target)) {
                                        Uri.parse(target).authority
                                    } else "New window"
                                    val notice = ExamPortalWarning.assess(target)?.message
                                    warning.text = notice
                                    warning.visibility = if (notice == null) View.GONE else View.VISIBLE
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
                                        (UrlSanitizer.isUnsafeScheme(u) && !lower.startsWith("intent:"))
                                    ) {
                                        return true
                                    }
                                    if (lower.startsWith("http://")) return true
                                    if (lower.startsWith("https://")) {
                                        if (!UrlSanitizer.isWebUrl(u)) return true
                                        if (request?.isForMainFrame == true) popupWebView.restrictBeforeNavigation(u)
                                        return false
                                    }
                                    if (lower.startsWith("about:") || lower.startsWith("blob:")) return false
                                    if (request == null || !request.isForMainFrame || !request.hasGesture() || request.isRedirect) return true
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

                    listenForPlayback(tabId, browserViewModel)

                    installScripts(documentScript)

                    val startUrl = browserViewModel.state.value.tabs.firstOrNull { it.id == tabId }?.url ?: url
                    if (UrlSanitizer.isWebUrl(startUrl) || startUrl == "about:blank") {
                        lastLoadedUrl = startUrl
                        val initialHost = UrlSanitizer.extractHost(startUrl)
                        applyDocumentPolicy(initialHost)
                        if (!AndroidTabWebViewPool.restoreHistory(tabId, startUrl, this)) {
                            val headers = privacyHeadersForHost(initialHost)
                            if (headers.isNotEmpty()) loadUrl(startUrl, headers) else loadUrl(startUrl)
                        }
                    }
                }
            }
        },
        update = { webView ->
            if (browserViewModel.state.value.activeTabId != tabId) return@AndroidView
            if (controller != null && (webView.boundController !== controller || controller.pageFinder !== webView.pageFinder)) {
                webView.boundController = controller
                controller.pageFinder = webView.pageFinder
                controller.currentUrl = webView.url?.takeIf { it.isNotBlank() } ?: url
                controller.currentTitle = webView.title.orEmpty()
                controller.progress = webView.progress / 100f
                controller.isLoading = webView.progress < 100
                controller.canGoForward = webView.canGoForward()
            }
            webView.onLongPressTarget = { target, image -> pressedTarget = target to image }
            webView.pageFiles = pageFiles
            webView.launchPicker = { picker.launch(it) }
            controller?.printPage = activity?.let { owner -> { webView.printDocument(owner) } }
            webView.applyDisplay(browserState)
            webView.cancelPendingSensors = ::cancelSensorRequests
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
            webView.updatePrivacy(browserState)
            val currentHost = webView.currentMainFrameHost
            webView.applyDocumentPolicy(currentHost)

            if (webView.appliedReloadTrigger != browserState.shouldReloadTrigger) {
                webView.appliedReloadTrigger = browserState.shouldReloadTrigger
                webView.installScripts(documentScript)
                val targetReloadUrl = browserState.currentUrl
                if (!webView.url.isNullOrBlank()) {
                    webView.reload()
                } else if (UrlSanitizer.isWebUrl(targetReloadUrl)) {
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
            controller?.stopLoadingAction = { webView.stopLoading(); controller.isLoading = false }
            controller?.loadUrlAction = load@{ newUrl ->
                if (AndroidTabWebViewPool.get(tabId) !== webView || browserViewModel.state.value.activeTabId != tabId) {
                    return@load
                }
                if (SiteProfiles.resolve(tabId, newUrl, browserViewModel.state.value) != webView.profileName) return@load
                webView.lastLoadedUrl = newUrl
                val targetHost = UrlSanitizer.extractHost(newUrl)
                webView.signInJourney.reset()
                webView.restrictBeforeNavigation(newUrl)
                val headers = webView.privacyHeadersForHost(targetHost)
                if (headers.isNotEmpty()) webView.loadUrl(newUrl, headers) else webView.loadUrl(newUrl)
            }
        }
    )
    }

    pressedTarget?.let { (target, image) ->
        @OptIn(ExperimentalMaterial3Api::class)
        ModalBottomSheet(
            onDismissRequest = { pressedTarget = null },
            containerColor = PeachColors.Surface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Text(
                    text = if (image) "Image" else "Link",
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = PeachColors.Ink
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (target.startsWith("data:")) "Embedded image" else target.take(250),
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 12.sp,
                    color = PeachColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = PeachColors.Border)

                if (image) {
                    ImageActionRow("↓", "Save image to Downloads") {
                        val ua = AndroidTabWebViewPool.get(tabId)?.settings?.userAgentString
                        enqueuePeachDownload(context, target, ua, null, "image/*", browserViewModel)
                        pressedTarget = null
                    }
                }
                if (UrlSanitizer.isWebUrl(target)) {
                    ImageActionRow("+", "Open in new tab") {
                        controller?.reset()
                        browserViewModel.processIntent(BrowserIntent.AddTab(target))
                        pressedTarget = null
                    }
                    ImageActionRow("⧉", if (image) "Copy image link" else "Copy link") {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = ClipData.newPlainText("Link", target)
                        if (browserState.isPrivateMode) {
                            clip.description.extras = android.os.PersistableBundle().apply {
                                putBoolean("android.content.extra.IS_SENSITIVE", true)
                            }
                        }
                        clipboard.setPrimaryClip(clip)
                        Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
                        pressedTarget = null
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    val activeOriginPrompt = if (awaitingPermissionResult) null else pendingOriginPrompts.firstOrNull()
    if (activeOriginPrompt != null) key(activeOriginPrompt) {
        val req = activeOriginPrompt
        val origin = req.origin.toString()
        val host = origin.trimEnd('/')
        val sensorResources = sensorResourcesFor(req)
        val hasCam = sensorResources.any { it == PermissionRequest.RESOURCE_VIDEO_CAPTURE }
        val hasMic = sensorResources.any { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }
        val sensorNames = when {
            hasCam && hasMic -> "camera and microphone"
            hasCam -> "camera"
            hasMic -> "microphone"
            else -> "sensors"
        }

        AlertDialog(
            onDismissRequest = { blockPrompt(req) },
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
                        if (awaitingPermissionResult || pendingOriginPrompts.firstOrNull() !== req) return@Button
                        if (!isCurrentOrigin(req) || AppBackgroundTracker.isBackgrounded ||
                            !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                        ) {
                            blockPrompt(req)
                            return@Button
                        }
                        pendingOriginPrompts.removeAt(0)
                        val missing = missingPermissions(sensorResources)
                        if (missing.isEmpty()) {
                            updateConsentState()
                            finishSensorRequest(req)
                        } else {
                            pendingPermissionRequest = req
                            awaitingPermissionResult = true
                            updateConsentState()
                            runCatching { permissionLauncher.launch(missing.toTypedArray()) }.onFailure {
                                awaitingPermissionResult = false
                                pendingPermissionRequest = null
                                updateConsentState()
                                runCatching { req.deny() }
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = PeachColors.Accent)
                ) {
                    Text("Allow for session", fontFamily = FontFamily.SansSerif)
                }
            },
            dismissButton = {
                TextButton(onClick = { blockPrompt(req) }) {
                    Text("Block", fontFamily = FontFamily.SansSerif, color = PeachColors.Accent)
                }
            }
        )
    }

    // The Activity owns session cleanup. Tab disposal must not clear another tab's data.
    DisposableEffect(lifecycleOwner, tabId) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) cancelSensorRequests()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            pageFiles.cancel()
            controller?.printPage = null
            AndroidTabWebViewPool.get(tabId)?.hideCustomViewIfShowing()
            AndroidTabWebViewPool.get(tabId)?.dismissOAuthPopupIfShowing()
            cancelSensorRequests()
            AndroidTabWebViewPool.get(tabId)?.apply {
                pageDownload?.cancel()
                this.pageFiles = null
                launchPicker = null
                boundController = null
                onFullscreenChanged = null
                downloadDialog?.dismiss()
                onLongPressTarget = null
                onPermissionRequestHandler = null
                onPermissionRequestCanceledHandler = null
                cancelPendingSensors = null
            }
            if (tabId in SessionPermissionManager.getActiveTabIds()) {
                AndroidTabWebViewPool.reloadOrResetTabs(setOf(tabId))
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
