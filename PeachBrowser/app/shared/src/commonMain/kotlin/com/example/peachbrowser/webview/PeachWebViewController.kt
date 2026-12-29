package com.example.peachbrowser.webview

import androidx.compose.runtime.*
import com.example.peachbrowser.util.UrlSanitizer

class PageFinder(
    val search: (String, (Int, Int) -> Unit) -> Unit,
    val next: (Boolean) -> Unit,
    val clear: () -> Unit
)

@Stable
class PeachWebViewController {
    var printPage by mutableStateOf<(() -> Unit)?>(null)
    var pageFinder by mutableStateOf<PageFinder?>(null)
    var goBackAction: (() -> Unit)? = null
    var goForwardAction: (() -> Unit)? = null
    var reloadAction: (() -> Unit)? = null
    var stopLoadingAction: (() -> Unit)? = null
    var loadUrlAction: ((String) -> Unit)? = null
    var hideCustomViewAction: (() -> Unit)? = null
    var pauseMediaAction: (() -> Unit)? = null
    var resumeMediaAction: (() -> Unit)? = null

    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var currentUrl by mutableStateOf("")
    var currentTitle by mutableStateOf("")
    var isLoading by mutableStateOf(false)
    var progress by mutableFloatStateOf(0f)
    var pageContent by mutableStateOf("")
    var isCustomViewShowing by mutableStateOf(false)

    fun pauseMedia() {
        pauseMediaAction?.invoke()
    }

    fun resumeMedia() {
        resumeMediaAction?.invoke()
    }

    fun goBack() {
        goBackAction?.invoke()
    }

    fun goForward() {
        goForwardAction?.invoke()
    }

    fun reload() {
        reloadAction?.invoke()
    }

    fun stopLoading() {
        stopLoadingAction?.invoke()
    }

    fun hideCustomView() {
        hideCustomViewAction?.invoke()
    }

    fun loadUrl(url: String) {
        val trimmed = url.trim()
        if (trimmed.isBlank() || UrlSanitizer.isUnsafeScheme(trimmed)) return
        val target = if (UrlSanitizer.hasExplicitSafeScheme(trimmed)) trimmed else "https://$trimmed"
        if (UrlSanitizer.isWebUrl(target) || target == "about:blank") loadUrlAction?.invoke(target)
    }

    fun reset() {
        printPage = null
        pageFinder = null
        goBackAction = null
        goForwardAction = null
        reloadAction = null
        stopLoadingAction = null
        loadUrlAction = null
        hideCustomViewAction = null
        pauseMediaAction = null
        resumeMediaAction = null
        currentUrl = ""
        currentTitle = ""
        canGoBack = false
        canGoForward = false
        isLoading = false
        progress = 0f
        pageContent = ""
        isCustomViewShowing = false
    }
}

@Composable
fun rememberPeachWebViewController(): PeachWebViewController {
    return remember { PeachWebViewController() }
}
