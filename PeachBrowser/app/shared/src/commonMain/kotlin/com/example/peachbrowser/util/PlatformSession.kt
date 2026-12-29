package com.example.peachbrowser.util

expect fun clearBrowserSession()
expect fun exitBrowserApp()
expect fun stopPlatformMediaService()
expect fun shredSiteData(host: String)
expect fun clearLoginProfiles(host: String?)
expect fun supportsLoginProfiles(): Boolean
