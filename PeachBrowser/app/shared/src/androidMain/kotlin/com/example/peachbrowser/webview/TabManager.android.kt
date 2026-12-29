package com.example.peachbrowser.webview

import android.content.Context
import android.content.MutableContextWrapper
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

object AppBackgroundTracker {
    @Volatile
    var isBackgrounded: Boolean = false
        private set

    fun updateBackgroundState(flag: Boolean) {
        isBackgrounded = flag
    }

    fun revokeEphemeralSensors() {
        val sensorTabs = com.example.peachbrowser.util.SessionPermissionManager.getActiveTabIds()
        AndroidTabWebViewPool.stopActiveMediaStreams()
        com.example.peachbrowser.util.SessionPermissionManager.clearAllPermissions()
        if (sensorTabs.isNotEmpty()) {
            AndroidTabWebViewPool.reloadOrResetTabs(sensorTabs)
        }
    }
}

object AndroidTabWebViewPool {
    private val pool = ConcurrentHashMap<String, PeachNativeWebView>()
    private val recoveries = ConcurrentHashMap<String, Pair<String, android.os.Bundle>>()

    internal fun rendererLost(tabId: String) {
        val snapshot = pool[tabId]?.recovery
        reloadOrResetTabs(setOf(tabId))
        if (snapshot != null) recoveries[tabId] = snapshot
    }

    internal fun restoreHistory(tabId: String, url: String, view: PeachNativeWebView): Boolean {
        val (page, state) = recoveries.remove(tabId) ?: return false
        if (url != page || view.isPrivateMode || view.profileName != null) return false
        return runCatching { view.restoreState(state) != null }.getOrDefault(false)
    }
    private val tabResetVersions = MutableStateFlow<Map<String, Int>>(emptyMap())

    private val STOP_MEDIA_STREAMS_JS = """
        (function() {
            try {
                if (typeof window.__PEACH_STOP_MEDIA_STREAMS__ === 'function') {
                    window.__PEACH_STOP_MEDIA_STREAMS__();
                }
                document.querySelectorAll('video, audio').forEach(function(el) {
                    if (el.srcObject && typeof el.srcObject.getTracks === 'function') {
                        el.srcObject.getTracks().forEach(function(t) { t.stop(); });
                        el.srcObject = null;
                    }
                });
            } catch (_) {}
        })();
    """.trimIndent()

    fun observeTabResetVersion(tabId: String): Flow<Int> =
        tabResetVersions.map { it[tabId] ?: 0 }.distinctUntilChanged()

    fun getOrCreate(
        tabId: String,
        context: Context,
        factory: (Context) -> PeachNativeWebView
    ): PeachNativeWebView {
        val existing = pool[tabId]
        if (existing != null) {
            (existing.context as? MutableContextWrapper)?.baseContext = context
            (existing.parent as? ViewGroup)?.removeView(existing)
            existing.layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            return existing
        }
        val wrapper = MutableContextWrapper(context)
        val created = factory(wrapper).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        pool[tabId] = created
        return created
    }

    fun get(tabId: String): PeachNativeWebView? = pool[tabId]

    fun stopTabMediaStreams(tabId: String) {
        val webView = pool[tabId] ?: return
        val stopAction = {
            try {
                webView.evaluateJavascript(STOP_MEDIA_STREAMS_JS, null)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            stopAction()
        } else {
            try {
                webView.post(stopAction)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun resetProfiles(names: Set<String>) {
        reloadOrResetTabs(pool.filterValues { it.profileName in names }.keys)
    }

    fun resetSite(profile: String?, host: String) {
        recoveries.clear()
        reloadOrResetTabs(pool.filterValues {
            it.profileName == profile && it.currentMainFrameHost == host
        }.keys)
    }

    fun reloadOrResetTabs(tabIds: Set<String>) {
        if (tabIds.isEmpty()) return
        for (tabId in tabIds) {
            // The tab already tracks redirects and SPA navigation. Its current URL can
            // also be replaced by a bookmark while the WebView is unmounted.
            remove(tabId)
            tabResetVersions.update { map ->
                map + (tabId to ((map[tabId] ?: 0) + 1))
            }
        }
    }

    fun remove(tabId: String) {
        recoveries.remove(tabId)
        stopTabMediaStreams(tabId)
        com.example.peachbrowser.util.SessionPermissionManager.clearTabPermissions(tabId)
        val webView = pool.remove(tabId) ?: return
        val destroyAction = {
            try {
                webView.boundController = null
                webView.pageDownload?.cancel()
                webView.pageFiles?.cancel()
                webView.launchPicker = null
                webView.cancelPendingSensors?.invoke()
                webView.pageFinder.clear()
                webView.hideCustomViewIfShowing()
                webView.dismissOAuthPopupIfShowing()
                (webView.context as? MutableContextWrapper)?.baseContext = webView.context.applicationContext
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.stopLoading()
                webView.downloadDialog?.dismiss()
                webView.clearFormData()
                webView.clearHistory()
                webView.removeAllViews()
                webView.destroy()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            destroyAction()
        } else {
            Handler(Looper.getMainLooper()).post(destroyAction)
        }
    }

    fun clearAll() {
        recoveries.clear()
        stopActiveMediaStreams()
        com.example.peachbrowser.util.SessionPermissionManager.clearAllPermissions()
        val keys = pool.keys().toList()
        for (key in keys) {
            remove(key)
        }
        tabResetVersions.value = emptyMap()
    }

    fun stopActiveMediaStreams() {
        val keys = pool.keys().toList()
        for (tabId in keys) {
            stopTabMediaStreams(tabId)
        }
    }

    private val main = Handler(Looper.getMainLooper())

    // View.post queues work until reattachment on a detached tab. The main looper
    // can still run WebView commands on the pooled tab while another tab is visible.
    fun mediaControl(tabId: String, action: String, result: ((Boolean) -> Unit)? = null) {
        val view = pool[tabId]
        if (view == null) {
            result?.invoke(false)
            return
        }
        val command = Runnable {
            if (pool[tabId] === view) {
                view.evaluateJavascript("window.__PEACH_MEDIA_CONTROL__?.(${org.json.JSONObject.quote(action)})") {
                    result?.invoke(it == "true")
                }
            } else {
                result?.invoke(false)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) command.run() else main.post(command)
    }

    fun pauseAllMedia() = pool.keys.forEach { mediaControl(it, "pause") }

    fun resumeActiveMedia(tabId: String) = mediaControl(tabId, "play")
}

actual fun releaseTabWebView(tabId: String, closing: Boolean) {
    AndroidTabWebViewPool.remove(tabId)
    if (closing) SiteProfiles.closeTab(tabId)
    com.example.peachbrowser.util.SessionPermissionManager.clearTabPermissions(tabId)
}

actual fun clearAllTabWebViews() {
    AndroidTabWebViewPool.clearAll()
    com.example.peachbrowser.util.SessionPermissionManager.clearAllPermissions()
}
