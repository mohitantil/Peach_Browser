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
        AndroidTabWebViewPool.setAppBackgrounded(flag)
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
    private val tabResetVersions = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val resetRecoveryUrls = ConcurrentHashMap<String, String>()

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

    fun consumeResetRecoveryUrl(tabId: String): String? = resetRecoveryUrls.remove(tabId)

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

    fun reloadOrResetTabs(tabIds: Set<String>) {
        if (tabIds.isEmpty()) return
        for (tabId in tabIds) {
            val webView = pool[tabId]
            val currentUrl = webView?.url?.takeIf { it.isNotBlank() && it != "about:blank" }
                ?: webView?.lastSyncedBackUrl?.takeIf { it.isNotBlank() }
            remove(tabId)
            if (currentUrl != null) {
                resetRecoveryUrls[tabId] = currentUrl
            }
            tabResetVersions.update { map ->
                map + (tabId to ((map[tabId] ?: 0) + 1))
            }
        }
    }

    fun remove(tabId: String) {
        stopTabMediaStreams(tabId)
        com.example.peachbrowser.util.SessionPermissionManager.clearTabPermissions(tabId)
        resetRecoveryUrls.remove(tabId)
        val webView = pool.remove(tabId) ?: return
        val destroyAction = {
            try {
                webView.hideCustomViewIfShowing()
                webView.dismissOAuthPopupIfShowing()
                (webView.context as? MutableContextWrapper)?.baseContext = webView.context.applicationContext
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.stopLoading()
                webView.clearCache(true)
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
        stopActiveMediaStreams()
        com.example.peachbrowser.util.SessionPermissionManager.clearAllPermissions()
        val keys = pool.keys().toList()
        for (key in keys) {
            remove(key)
        }
    }

    fun setAppBackgrounded(flag: Boolean) {
        pool.values.forEach { webView ->
            try {
                webView.post {
                    webView.evaluateJavascript(
                        "window.__PEACH_APP_BACKGROUNDED__ = $flag;",
                        null
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun stopActiveMediaStreams() {
        val keys = pool.keys().toList()
        for (tabId in keys) {
            stopTabMediaStreams(tabId)
        }
    }

    fun dispatchMediaControl(action: String) {
        pool.values.forEach { webView ->
            try {
                webView.post {
                    webView.evaluateJavascript(
                        """
                        (function() {
                            if (typeof window.__PEACH_MEDIA_CONTROL__ === 'function') {
                                window.__PEACH_MEDIA_CONTROL__('$action');
                            }
                        })();
                        """.trimIndent(),
                        null
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun pauseAllMedia() {
        dispatchMediaControl("pause")
    }

    fun resumeActiveMedia() {
        dispatchMediaControl("play")
    }

    fun skipToNextMedia() {
        dispatchMediaControl("next")
    }

    fun skipToPreviousMedia() {
        dispatchMediaControl("previous")
    }

    fun duckAllMedia() {
        pool.values.forEach { webView ->
            try {
                webView.post {
                    webView.evaluateJavascript(
                        "if (typeof window.__PEACH_DUCK_MEDIA__ === 'function') window.__PEACH_DUCK_MEDIA__(true);",
                        null
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun unduckAllMedia() {
        pool.values.forEach { webView ->
            try {
                webView.post {
                    webView.evaluateJavascript(
                        "if (typeof window.__PEACH_DUCK_MEDIA__ === 'function') window.__PEACH_DUCK_MEDIA__(false);",
                        null
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }
}

actual fun releaseTabWebView(tabId: String) {
    AndroidTabWebViewPool.remove(tabId)
    com.example.peachbrowser.util.SessionPermissionManager.clearTabPermissions(tabId)
}

actual fun clearAllTabWebViews() {
    AndroidTabWebViewPool.clearAll()
    com.example.peachbrowser.util.SessionPermissionManager.clearAllPermissions()
}
