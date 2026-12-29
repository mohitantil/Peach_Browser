@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.example.peachbrowser.webview

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.interop.UIKitView
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.mvi.BrowserState
import kotlinx.serialization.json.JsonPrimitive
import com.example.peachbrowser.presentation.viewmodel.BrowserViewModel
import org.koin.compose.koinInject
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSBundle
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile
import platform.WebKit.WKAudiovisualMediaTypeNone
import platform.WebKit.WKUserContentController
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration

private val iosSessionEntropySalt = kotlin.random.Random.nextInt(10000, 999999)

private val playbackScripts by lazy {
    listOf("privacy_shield", "background_playback", "farbling", "media_detector").mapNotNull { name ->
        val path = NSBundle.mainBundle.pathForResource("$name.bundle", "js") ?: return@mapNotNull null
        NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null)
    }
}

// WKUserScripts run before Compose can evaluate JS. Resolve each new document's
// hostname at that point, including navigations inside the pooled WebView.
private fun WKUserContentController.installScripts(state: BrowserState) {
    val exceptions = state.siteExceptions.joinToString { JsonPrimitive(it).toString() }
    val overrides = state.siteShieldOverrides.entries.sortedByDescending { it.key.length }.joinToString { (host, rule) ->
        "[${JsonPrimitive(host)}, ${rule.shieldsUp && rule.blockAds}, ${rule.shieldsUp && rule.blockFingerprinting}]"
    }
    val settings = """
        window.__PEACH_SESSION_SALT__ = $iosSessionEntropySalt;
        window.__PEACH_CONFIG__ = (() => {
            const host = location.hostname.toLowerCase();
            const matches = domain => host === domain || host.endsWith('.' + domain);
            const exception = [$exceptions].some(matches);
            const rule = [$overrides].find(r => matches(r[0]));
            return {
                isSiteException: exception,
                shieldActive: !exception && (rule ? rule[1] : ${state.isAdBlockEnabled}),
                farblingActive: !exception && (rule ? rule[2] : ${state.isFarblingEnabled}),
                bgPlayActive: ${state.isBackgroundPlayEnabled}
            };
        })();
    """.trimIndent()
    removeAllUserScripts()
    for (script in listOf(settings) + playbackScripts) {
        addUserScript(WKUserScript(
            source = protectedDocumentScript(script),
            injectionTime = WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart,
            forMainFrameOnly = false
        ))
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
    var lastLoadedUrl by remember(tabId) { mutableStateOf<String?>(null) }
    var lastReloadTrigger by remember(tabId) { mutableStateOf(browserState.shouldReloadTrigger) }

    IosTabWebViewPool.mediaOwner = {
        browserViewModel.state.value.takeIf { it.isBackgroundPlayEnabled }?.mediaTabId
    }
    val wkWebView = remember(tabId) {
        IosTabWebViewPool.getOrCreate(tabId) {
            val config = WKWebViewConfiguration()
            val userContentController = WKUserContentController()
            userContentController.addScriptMessageHandler(MediaMessageHandler(tabId, browserViewModel), "peachMedia")

            // Share login state across tabs without writing session credentials to disk.
            config.websiteDataStore = IosTabWebViewPool.sessionStore

            userContentController.installScripts(browserState)
            config.userContentController = userContentController
            config.allowsInlineMediaPlayback = true
            config.mediaTypesRequiringUserActionForPlayback = WKAudiovisualMediaTypeNone

            WKWebView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0), configuration = config).apply {
                allowsBackForwardNavigationGestures = true
            }
        }
    }

    DisposableEffect(tabId) {
        onDispose {
            com.example.peachbrowser.util.SessionPermissionManager.clearTabPermissions(tabId)
        }
    }

    controller?.goBackAction = {
        if (wkWebView.canGoBack) {
            wkWebView.goBack()
        } else {
            controller?.canGoBack = false
            browserViewModel.processIntent(BrowserIntent.GoHome)
        }
    }
    controller?.goForwardAction = { if (wkWebView.canGoForward) wkWebView.goForward() }
    controller?.reloadAction = { wkWebView.reload() }
    controller?.stopLoadingAction = { wkWebView.stopLoading() }
    controller?.pauseMediaAction = { IosTabWebViewPool.pauseAll() }
    controller?.resumeMediaAction = {
        browserViewModel.state.value.mediaTabId?.let { IosTabWebViewPool.control(it, "play") }
    }
    controller?.loadUrlAction = { newUrl ->
        lastLoadedUrl = newUrl
        wkWebView.loadRequest(NSURLRequest(NSURL(string = newUrl)))
    }

    val agent = if (browserState.currentTab?.desktopSite == true)
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 Version/17.0 Safari/605.1.15"
    else null
    if (wkWebView.customUserAgent != agent) {
        wkWebView.customUserAgent = agent
        if (wkWebView.URL != null) wkWebView.reload()
    }

    if (url.isNotBlank() && lastLoadedUrl == null && wkWebView.URL == null) {
        lastLoadedUrl = url
        wkWebView.loadRequest(NSURLRequest(NSURL(string = url)))
    }

    UIKitView(
        factory = { wkWebView },
        modifier = modifier,
        update = { view ->
            view.pageZoom = browserState.textZoom / 100.0
            controller?.canGoBack = view.canGoBack
            controller?.canGoForward = view.canGoForward

            if (lastReloadTrigger != browserState.shouldReloadTrigger) {
                view.configuration.userContentController.installScripts(browserState)
                lastReloadTrigger = browserState.shouldReloadTrigger
                view.reload()
            }

            browserViewModel.processIntent(
                BrowserIntent.UpdateTabNavState(
                    tabId = tabId,
                    canGoBack = view.canGoBack,
                    canGoForward = view.canGoForward,
                    url = view.URL?.absoluteString ?: "",
                    title = view.title ?: ""
                )
            )
        }
    )
}
