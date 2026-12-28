package com.example.peachbrowser

import android.net.Uri
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.viewmodel.BrowserViewModel
import com.example.peachbrowser.util.AndroidContextHolder
import com.example.peachbrowser.util.SessionPermissionManager
import com.example.peachbrowser.webview.AndroidTabWebViewPool
import com.example.peachbrowser.webview.PeachNativeWebView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Real Chromium, synthetic HTTPS documents. No external forms, accounts or challenge solving. */
@RunWith(AndroidJUnit4::class)
class SignInWebViewTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun <T> ui(block: () -> T): T {
        val task = FutureTask { block() }
        instrumentation.runOnMainSync(task)
        return task.get()
    }

    private fun await(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 30000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { description }
            SystemClock.sleep(100)
        }
    }

    private fun eval(view: WebView, script: String): String? {
        val result = LinkedBlockingQueue<String>()
        ui { view.evaluateJavascript(script) { result.offer(it ?: "null") } }
        return result.poll(5, TimeUnit.SECONDS)
    }

    private fun tapButton(view: WebView) = ui {
        val time = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, 64f, 64f, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    // Use a real HTTPS history entry, with all bytes served in-process. Delegate the
    // lifecycle callbacks to Peach so the test exercises the production tab state.
    private fun loadPage(view: WebView, url: String, title: String) {
        val client = ui { view.webViewClient }
        ui {
            view.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(v: WebView?, request: WebResourceRequest?) =
                    WebResourceResponse("text/html", "UTF-8", "<title>$title</title>".byteInputStream())
                override fun onPageStarted(v: WebView?, address: String?, icon: Bitmap?) =
                    client.onPageStarted(v, address, icon)
                override fun onPageFinished(v: WebView?, address: String?) = client.onPageFinished(v, address)
                override fun doUpdateVisitedHistory(v: WebView?, address: String?, reload: Boolean) =
                    client.doUpdateVisitedHistory(v, address, reload)
            }
            view.loadUrl(url)
        }
        await("Local test page did not load") { ui { view.title == title && view.progress == 100 } }
        ui {
            view.webViewClient = client
            assertEquals(url, view.url)
        }
    }

    private fun checkResourcePolicy(view: WebView) {
        val client = ui { view.webViewClient }
        fun status(address: String) = client.shouldInterceptRequest(view, object : WebResourceRequest {
            override fun getUrl(): Uri = Uri.parse(address)
            override fun getMethod() = "GET"
            override fun getRequestHeaders() = mutableMapOf<String, String>()
            override fun isForMainFrame() = false
            override fun isRedirect() = false
            override fun hasGesture() = false
        })?.statusCode
        assertEquals(204, status("https://doubleclick.net/callback?code=test&state=test"))
        assertEquals(null, status("https://challenges.cloudflare.com/turnstile/v0/api.js"))
        assertEquals(null, status("https://identity.example/api/verify-otp"))
    }

    private fun withTab(checks: (BrowserViewModel, String, PeachNativeWebView) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use {
            val vm = GlobalContext.get().get<BrowserViewModel>()
            ui { vm.processIntent(BrowserIntent.AddTab("about:blank")) }
            val tab = vm.state.value.activeTabId
            await("Browser tab did not attach") { ui { AndroidTabWebViewPool.get(tab)?.isShown == true } }
            checks(vm, tab, ui { AndroidTabWebViewPool.get(tab)!! })
        }
    }

    @Test
    fun backgroundRedirectBelongsToItsOwnTab() {
        withTab { vm, tab, view ->
            ui { vm.processIntent(BrowserIntent.AddTab("about:blank")) }
            val foreground = vm.state.value.activeTabId
            await("First tab did not detach") { ui { !view.isAttachedToWindow } }
            val target = "https://redirected.example/final"
            loadPage(view, target, "Redirected")
            await("Background navigation was lost") {
                vm.state.value.tabs.any { it.id == tab && it.url == target && it.title == "Redirected" }
            }
            assertEquals(foreground, vm.state.value.activeTabId)
            assertEquals("about:blank", vm.state.value.currentUrl)
            ui {
                view.webViewClient.doUpdateVisitedHistory(view, "$target#/details", false)
                assertEquals("$target#/details", vm.state.value.tabs.single { it.id == tab }.url)
                assertEquals("about:blank", vm.state.value.currentUrl)
                view.webViewClient.doUpdateVisitedHistory(view, target, false)
                vm.processIntent(BrowserIntent.SwitchTab(tab))
            }
            await("Pooled tab did not reattach") { ui { view.isAttachedToWindow } }
            assertTrue(ui { view.isShown })
            assertEquals(target, ui { view.url })
            assertEquals(target, vm.state.value.currentUrl)
            assertEquals("Redirected", vm.state.value.activePageTitle)
        }
    }

    @Test
    @Suppress("DEPRECATION")
    fun upgradedLinkIsFilteredBeforeLoading() {
        withTab { _, _, view ->
            val requests = LinkedBlockingQueue<String>()
            ui {
                val client = view.webViewClient
                view.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(v: WebView?, request: WebResourceRequest?): WebResourceResponse {
                        if (request?.isForMainFrame == true) requests.offer(request.url.toString())
                        return WebResourceResponse("text/html", "UTF-8", "<title>Local</title>".byteInputStream())
                    }
                }
                assertTrue(client.shouldOverrideUrlLoading(view, "http://example.org/article?utm_source=ad&fbclid=123&q=ok"))
            }
            assertEquals("https://example.org/article?q=ok", requests.poll(20, TimeUnit.SECONDS))
        }
    }

    private class SensorRequest(private val resource: String) : PermissionRequest() {
        var denied = false
        override fun getOrigin(): Uri = Uri.parse("https://meeting.example")
        override fun getResources() = arrayOf(resource)
        override fun grant(resources: Array<out String>) = error("Unexpected sensor grant")
        override fun deny() { denied = true }
    }

    @Test
    fun sensorPromptsQueueAndExplicitNavigationWinsAfterRevocation() {
        withTab { vm, tab, view ->
            val site = "https://meeting.example/room"
            loadPage(view, site, "Meeting")
            ui {
                val camera = SensorRequest(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                val microphone = SensorRequest(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                val chrome = checkNotNull(view.webChromeClient)
                chrome.onPermissionRequest(camera)
                chrome.onPermissionRequest(microphone)
                assertFalse(camera.denied)
                assertFalse(microphone.denied)
                chrome.onPermissionRequestCanceled(camera)
                assertTrue(AndroidContextHolder.isSensorConsentFlowActive)
                view.webViewClient.onPageStarted(view, site, null)
                assertTrue(microphone.denied)
                assertFalse(AndroidContextHolder.isSensorConsentFlowActive)
                SessionPermissionManager.grantResources(tab, camera.origin.toString(), camera.resources)
                vm.processIntent(BrowserIntent.AddTab(""))
            }
            await("Sensor tab survived disposal") { AndroidTabWebViewPool.get(tab) == null }
            assertFalse(tab in SessionPermissionManager.getActiveTabIds())
            ui {
                vm.processIntent(BrowserIntent.SwitchTab(tab))
                vm.processIntent(BrowserIntent.LoadUrl("about:blank"))
            }
            await("Old sensor URL replaced explicit navigation") {
                ui { AndroidTabWebViewPool.get(tab)?.url == "about:blank" && vm.state.value.currentUrl == "about:blank" }
            }
        }
    }

    @Test
    fun backReturnsToThePreviousRegistrationStep() {
        withTab { _, _, view ->
            // Serve a real navigation locally. loadDataWithBaseURL supplies a synthetic
            // history URL, so it cannot test WebView's fragment history reliably.
            val form = "https://portal.example/#/auth/create-account"
            val fixture = """
                <meta name="viewport" content="width=device-width">
                <body style="margin:0"><button style="width:100vw;height:100vh"
                    onclick="location.hash='/auth/verify-otp'">Next</button>
                <title>Register</title>
            """.trimIndent()
            val client = ui { view.webViewClient }
            ui {
                view.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(v: WebView?, request: WebResourceRequest?) =
                        WebResourceResponse("text/html", "UTF-8", fixture.byteInputStream())
                }
                view.loadUrl(form)
            }
            await("Registration did not load") { ui { view.title == "Register" && view.url == form } }
            ui { view.webViewClient = client }
            tapButton(view)
            await("OTP route did not load") { ui { view.url?.endsWith("#/auth/verify-otp") == true } }
            assertTrue(ui { view.canGoBackSmartly() && view.goBackSmartly() })
            await("Back skipped the account details") { eval(view, "location.hash") == "\"#/auth/create-account\"" }
        }
    }

    @Test
    fun loginPopupAndReturnUseFirstPartyStateUntilSessionReset() {
        withTab { vm, tab, view ->
            val site = "https://portal.example/login"
            val cookie = "peach_test=active"
            val fixture = """
                <meta name="viewport" content="width=device-width">
                <body style="margin:0"><button style="width:100vw;height:100vh"
                    onclick="window.open('about:blank','signin')">Continue</button>
                <script>document.cookie='$cookie; Secure; SameSite=Lax; Path=/';
                    sessionStorage.setItem('step', 'otp'); document.title='ready'</script>
            """.trimIndent()
            ui { view.loadDataWithBaseURL(site, fixture, "text/html", "UTF-8", site) }
            await("Test sign-in did not load") { ui { view.title == "ready" } }
            assertEquals("true", eval(view, "window.__PEACH_SHIELD_ACTIVE__ === true"))
            checkResourcePolicy(view)
            assertTrue(eval(view, "document.cookie")?.contains(cookie) == true)
            ui { assertFalse(CookieManager.getInstance().acceptThirdPartyCookies(view)) }
            tapButton(view)
            await("Gesture did not open a child window") { ui { view.currentOAuthWebView != null } }
            val popup = ui { view.currentOAuthWebView as PeachNativeWebView }
            val provider = "https://identity.example/authorize"
            ui {
                assertFalse(CookieManager.getInstance().acceptThirdPartyCookies(popup))
                popup.loadDataWithBaseURL(provider, "<title>Provider</title>", "text/html", "UTF-8", provider)
            }
            await("Provider page did not load") { ui { popup.title == "Provider" } }
            assertEquals("true", eval(popup, "window.__PEACH_SHIELD_ACTIVE__ === true"))
            checkResourcePolicy(popup)
            assertEquals("\"\"", eval(popup, "document.cookie"))
            ui {
                assertFalse(CookieManager.getInstance().acceptThirdPartyCookies(popup))
                val callback = "https://portal.example/callback?code=demo&state=demo"
                popup.loadDataWithBaseURL(callback, "<title>Return</title>", "text/html", "UTF-8", callback)
            }
            await("Return page did not load") { ui { popup.title == "Return" } }
            assertTrue(eval(popup, "document.cookie")?.contains(cookie) == true)
            eval(popup, "window.close()")
            await("Popup did not close") { ui { view.currentOAuthWebView == null } }
            assertEquals("\"otp\"", eval(view, "sessionStorage.getItem('step')"))
            ui { vm.processIntent(BrowserIntent.ResetToCleanSession) }
            await("Cookie survived reset") { ui { CookieManager.getInstance().getCookie(site).isNullOrEmpty() } }
            assertTrue(ui { AndroidTabWebViewPool.get(tab) == null })
        }
    }
}
