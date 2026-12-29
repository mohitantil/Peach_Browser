package com.example.peachbrowser.webview

expect fun releaseTabWebView(tabId: String, closing: Boolean = true)
expect fun clearAllTabWebViews()
