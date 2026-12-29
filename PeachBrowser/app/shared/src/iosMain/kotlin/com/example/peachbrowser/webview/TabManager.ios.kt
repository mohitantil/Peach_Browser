package com.example.peachbrowser.webview

import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.viewmodel.BrowserViewModel
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKWebView
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject

internal class MediaMessageHandler(
    private val id: String,
    private val browser: BrowserViewModel
) : NSObject(), WKScriptMessageHandlerProtocol {
    override fun userContentController(
        userContentController: WKUserContentController,
        didReceiveScriptMessage: WKScriptMessage
    ) {
        if (!didReceiveScriptMessage.frameInfo.mainFrame) return
        val body = didReceiveScriptMessage.body as? Map<*, *> ?: return
        val playing = when (val flag = body["isPlaying"]) {
            is Boolean -> flag
            is NSNumber -> flag.boolValue
            else -> return
        }
        val view = IosTabWebViewPool.get(id) ?: return
        if (view !== didReceiveScriptMessage.webView) return
        if (!playing && browser.state.value.mediaTabId != id) return
        browser.processIntent(BrowserIntent.SetAudioPlaying(playing, id))
        if (browser.state.value.isBackgroundPlayEnabled) {
            val event = if (playing) "PeachPlaybackStarted" else "PeachPlaybackPaused"
            NSNotificationCenter.defaultCenter.postNotificationName(event, null)
        }
    }
}

object IosTabWebViewPool {
    internal var sessionStore = WKWebsiteDataStore.nonPersistentDataStore()
        private set

    internal fun rotateSessionStore() {
        sessionStore = WKWebsiteDataStore.nonPersistentDataStore()
    }
    private val pool = mutableMapOf<String, WKWebView>()

    private var interrupted: String? = null
    internal var mediaOwner: (() -> String?)? = null

    fun beginInterruption() {
        if (interrupted != null) return
        val id = mediaOwner?.invoke() ?: return
        interrupted = id
        control(id, "interrupt")
    }

    fun endInterruption(shouldResume: Boolean) {
        val id = interrupted ?: return
        interrupted = null
        control(id, if (shouldResume && mediaOwner?.invoke() == id) "resume" else "cancel")
    }

    internal fun control(id: String, action: String) {
        pool[id]?.evaluateJavaScript("window.__PEACH_MEDIA_CONTROL__?.('$action')", null)
    }

    internal fun pauseAll() {
        interrupted = null
        pool.keys.forEach { control(it, "pause") }
        NSNotificationCenter.defaultCenter.postNotificationName("PeachPlaybackPaused", null)
    }

    fun getOrCreate(tabId: String, factory: () -> WKWebView): WKWebView {
        val existing = pool[tabId]
        if (existing != null) {
            existing.removeFromSuperview()
            return existing
        }
        val created = factory()
        pool[tabId] = created
        return created
    }

    fun get(tabId: String): WKWebView? = pool[tabId]

    fun remove(tabId: String) {
        val wk = pool.remove(tabId) ?: return
        try {
            if (interrupted == tabId) interrupted = null
            if (mediaOwner?.invoke() == tabId) {
                NSNotificationCenter.defaultCenter.postNotificationName("PeachPlaybackPaused", null)
            }
            wk.configuration.userContentController.removeScriptMessageHandlerForName("peachMedia")
            wk.evaluateJavaScript("window.__PEACH_MEDIA_CONTROL__?.('pause')", null)
            wk.stopLoading()
            wk.removeFromSuperview()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun clearAll() {
        val keys = pool.keys.toList()
        for (key in keys) {
            remove(key)
        }
    }
}

actual fun releaseTabWebView(tabId: String, closing: Boolean) {
    IosTabWebViewPool.remove(tabId)
}

actual fun clearAllTabWebViews() {
    IosTabWebViewPool.clearAll()
}
