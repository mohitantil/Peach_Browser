package com.example.peachbrowser.webview

import androidx.webkit.WebViewFeature
import com.example.peachbrowser.presentation.mvi.BrowserState
import com.example.peachbrowser.presentation.mvi.LoginLifetime
import kotlin.test.Test
import kotlin.test.assertNull

class SiteProfilesTest {
    @Test
    fun providersMissingIsolationOrDeletionKeepTheDefaultProfile() {
        val host = "profile.invalid"
        val providers = listOf(
            emptySet(),
            setOf(WebViewFeature.MULTI_PROFILE),
            setOf(WebViewFeature.DELETE_BROWSING_DATA)
        )
        for (features in providers) {
            for (lifetime in LoginLifetime.entries) {
                val state = BrowserState(loginLifetimes = mapOf(host to lifetime))
                assertNull(SiteProfiles.resolve("tab", "https://$host/", state, features::contains))
                assertNull(SiteProfiles.resolve("tab", "https://$host/",
                    state.copy(isPrivateMode = true), features::contains))
            }
        }
    }
}
