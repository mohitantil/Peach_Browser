package com.example.peachbrowser

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.mvi.BrowserTheme
import com.example.peachbrowser.presentation.mvi.LoginLifetime
import com.example.peachbrowser.presentation.viewmodel.BrowserViewModel
import com.example.peachbrowser.webview.AndroidTabWebViewPool
import com.example.peachbrowser.webview.SiteProfiles
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class BrowserControlsTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val vm get() = GlobalContext.get().get<BrowserViewModel>()
    private fun send(intent: BrowserIntent) = compose.runOnIdle { vm.processIntent(intent) }

    // Optional screenshots of the test fixtures for the PeachChecks visual review.
    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("peachScreens") != "true") return
        compose.waitForIdle()
        SystemClock.sleep(500)
        val runner = InstrumentationRegistry.getInstrumentation()
        val screen = checkNotNull(runner.uiAutomation.takeScreenshot())
        File(runner.targetContext.getExternalFilesDir("checks"), "peach-$name.png").outputStream().use {
            screen.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        screen.recycle()
    }

    private fun openFixture() {
        send(BrowserIntent.AddTab("about:blank"))
        val tab = vm.state.value.activeTabId
        compose.waitUntil(20_000) { AndroidTabWebViewPool.get(tab) != null }
        compose.runOnIdle {
            AndroidTabWebViewPool.get(tab)!!.loadTestDocument("https://preview.invalid/",
                """<meta name="viewport" content="width=device-width">
                   <meta name="color-scheme" content="light dark">
                   <title>Peach preview</title><h1>Peach preview</h1><p>Local test page</p>""")
        }
        compose.waitUntil(20_000) { vm.state.value.currentTab?.title == "Peach preview" }
    }

    private fun checkPageTheme(dark: Boolean) {
        val result = LinkedBlockingQueue<String>()
        compose.runOnIdle {
            AndroidTabWebViewPool.get(vm.state.value.activeTabId)!!.evaluateJavascript(
                "matchMedia('(prefers-color-scheme: dark)').matches"
            ) { result.offer(it) }
        }
        assertEquals(dark.toString(), result.poll(5, TimeUnit.SECONDS))
    }

    @Test
    fun localMatchesSwitchTabsAndOpenBookmarksFromBothFields() {
        val bookmark = "https://preview-bookmark.invalid/"
        try {
            send(BrowserIntent.SaveBookmark(bookmark, "Peach preview bookmark"))
            compose.waitUntil(10_000) { vm.state.value.bookmarks.any { it.url == bookmark } }
            openFixture()
            val tab = vm.state.value.activeTabId
            send(BrowserIntent.AddTab(""))
            compose.onNode(hasSetTextAction()).performClick().performTextReplacement("preview")
            compose.onNodeWithText("Switch tab").performScrollTo().assertIsDisplayed()
            capture("home-suggestions")
            compose.onNodeWithText("Switch tab").performClick()
            compose.runOnIdle { assertEquals(tab, vm.state.value.activeTabId) }
            compose.onNode(hasSetTextAction()).performClick().performTextReplacement("preview")
            compose.onNodeWithText("Bookmark").assertIsDisplayed()
            capture("address-suggestions")
            compose.onNodeWithText("Bookmark").performClick()
            compose.waitUntil(10_000) { vm.state.value.currentUrl == bookmark }
        } finally {
            vm.state.value.bookmarks.firstOrNull { it.url == bookmark }?.let {
                send(BrowserIntent.DeleteBookmark(it.id))
            }
        }
    }

    @Test
    fun browserLifetimeCanBePinnedEvenWhenExitClearingIsTheDefault() {
        org.junit.Assume.assumeTrue(compose.runOnIdle { SiteProfiles.supported })
        val host = "preview.invalid"
        val original = vm.state.value.loginLifetimes[host]
        val clearOnExit = vm.state.value.isClearSessionOnExitEnabled
        try {
            send(BrowserIntent.ToggleClearSessionOnExit(true))
            send(BrowserIntent.SetLoginLifetime(host, null))
            openFixture()
            compose.onNodeWithContentDescription("Site privacy").performClick()
            val default = compose.onNodeWithText("Browser default (clear on exit)")
            default.performScrollTo().assertIsSelected()
            val browser = compose.onNodeWithText(LoginLifetime.BROWSER.label)
            browser.performScrollTo().performClick()
            browser.assertIsSelected()
            compose.runOnIdle { assertEquals(LoginLifetime.BROWSER, vm.state.value.loginLifetimes[host]) }
            default.performScrollTo().performClick()
            default.assertIsSelected()
            compose.runOnIdle { assertEquals(null, vm.state.value.loginLifetimes[host]) }
        } finally {
            send(BrowserIntent.SetLoginLifetime(host, original))
            send(BrowserIntent.ToggleClearSessionOnExit(clearOnExit))
        }
    }

    @Test
    fun shieldOpensPrivacySettingsAndThemesApply() {
        val original = vm.state.value.theme
        try {
            openFixture()
            compose.onNodeWithContentDescription("Site privacy").performClick()
            compose.onNodeWithText("Block trackers").assertIsDisplayed()
            capture("shield")
            if (compose.runOnIdle { SiteProfiles.supported }) {
                compose.onNodeWithText("Until I manually clear it").performScrollTo().assertIsDisplayed()
            } else {
                compose.onNodeWithText("This WebView cannot isolate logins.", substring = true).performScrollTo().assertIsDisplayed()
            }
            compose.onNodeWithText("Privacy settings").performScrollTo()
            compose.onNodeWithText("Done").assertIsDisplayed()
            compose.onNodeWithText("preview.invalid").assertIsDisplayed()
            capture("logins")
            compose.onNodeWithText("Privacy settings").performClick()
            for (theme in BrowserTheme.entries) {
                compose.onNodeWithText(theme.label).performClick()
                compose.runOnIdle { assertEquals(theme, vm.state.value.theme) }
                capture(theme.name.lowercase())
            }
            compose.onNodeWithText("←").performClick()
            compose.onNodeWithContentDescription("Site privacy").assertIsDisplayed()
            capture("amoled-page")
            checkPageTheme(dark = true)
            compose.onNodeWithContentDescription("Site privacy").performClick()
            compose.onNodeWithText("Privacy settings").performScrollTo().performClick()
            compose.onNodeWithText("Light").performClick()
            compose.onNodeWithText("←").performClick()
            compose.onNodeWithContentDescription("Site privacy").assertIsDisplayed()
            checkPageTheme(dark = false)
        } finally {
            send(BrowserIntent.SetBrowserTheme(original))
        }
    }

    @Test
    fun desktopSiteAndPrintAreAvailableFromThePageMenu() {
        openFixture()
        compose.onNodeWithText("•••").performClick()
        compose.onNodeWithText("Desktop site").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(true, vm.state.value.currentTab?.desktopSite) }
        compose.onNodeWithText("•••").performClick()
        compose.onNodeWithText("Save page as PDF").performScrollTo().assertIsDisplayed()
        capture("desktop")
        compose.onNodeWithText("Desktop site").performClick()
        compose.runOnIdle { assertEquals(false, vm.state.value.currentTab?.desktopSite) }
    }
}
