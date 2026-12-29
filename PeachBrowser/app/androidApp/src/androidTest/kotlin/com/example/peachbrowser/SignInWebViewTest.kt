package com.example.peachbrowser

import android.net.Uri
import android.graphics.Bitmap
import android.os.SystemClock
import android.provider.MediaStore
import android.view.MotionEvent
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient.FileChooserParams
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewCompat
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.mvi.LoginLifetime
import com.example.peachbrowser.webview.SiteProfiles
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

/** Serve an HTTPS history entry in-process while preserving Peach's navigation callbacks. */
internal fun WebView.loadTestDocument(url: String, html: String): WebViewClient {
    val client = webViewClient
    webViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(v: WebView?, request: WebResourceRequest?) =
            WebResourceResponse("text/html", "UTF-8", html.byteInputStream())
        override fun onPageStarted(v: WebView?, address: String?, icon: Bitmap?) =
            client.onPageStarted(v, address, icon)
        override fun onPageFinished(v: WebView?, address: String?) = client.onPageFinished(v, address)
        override fun doUpdateVisitedHistory(v: WebView?, address: String?, reload: Boolean) =
            client.doUpdateVisitedHistory(v, address, reload)
    }
    loadUrl(url)
    return client
}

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

    private fun loadPage(view: WebView, url: String, title: String) {
        val client = ui { view.loadTestDocument(url, "<title>$title</title>") }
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
    fun authenticatedFileStaysInTheOriginatingSession() {
        withTab { vm, _, view ->
            loadPage(view, "https://receipts.invalid/", "Invoice")
            val client = ui { view.webViewClient }
            ui {
                view.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(v: WebView?, request: WebResourceRequest?) =
                        WebResourceResponse("application/pdf", null, 200, "OK",
                            mapOf("Content-Disposition" to "attachment; filename=receipt.pdf"),
                            "receipt".byteInputStream())
                }
            }
            eval(view, """
                document.cookie = 'receipt=1; Path=/; Secure';
                const requestFile = window.fetch;
                window.fetch = function(url, opts) {
                    window.checked = url.origin === location.origin && opts.mode === 'same-origin'
                        && opts.credentials === 'same-origin' && opts.redirect === 'error';
                    return requestFile.call(window, url, opts);
                };
                const download = document.createElement('a');
                download.href = '/receipt.pdf?token=sensitive';
                download.download = 'receipt.pdf';
                document.body.appendChild(download);
                download.click();
            """.trimIndent())
            await("Missing receipt confirmation") { ui { view.downloadDialog?.isShowing == true } }
            ui {
                (view.downloadDialog as android.app.AlertDialog)
                    .getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            }
            await("Missing authenticated receipt") { vm.state.value.sessionDownloads.isNotEmpty() }
            val item = vm.state.value.sessionDownloads.first()
            val uri = Uri.parse(item.localUri!!)
            val resolver = instrumentation.targetContext.contentResolver
            try {
                assertEquals("https://receipts.invalid", item.url)
                assertEquals("true", eval(view, "window.checked"))
                assertEquals("receipt", resolver.openInputStream(uri)!!.bufferedReader().use { it.readText() })
            } finally {
                ui { view.webViewClient = client }
                resolver.delete(uri, null, null)
            }
        }
    }

    private fun checkChooserCancellation(beforeResult: (BrowserViewModel, PeachNativeWebView) -> Unit) {
        withTab { vm, _, view ->
            val responses = LinkedBlockingQueue<String>()
            val picker = instrumentation.addMonitor(
                android.content.IntentFilter(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(android.content.Intent.CATEGORY_OPENABLE)
                    addDataType("*/*")
                }, android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED, null), true
            )
            try {
                val params = object : FileChooserParams() {
                    override fun getMode() = MODE_OPEN_MULTIPLE
                    override fun getAcceptTypes() = arrayOf("image/*", ".pdf")
                    override fun isCaptureEnabled() = false
                    override fun getTitle(): CharSequence? = null
                    override fun getFilenameHint(): String? = null
                    override fun createIntent() = android.content.Intent()
                }
                ui {
                    assertTrue(view.webChromeClient!!.onShowFileChooser(view,
                        { responses.offer(if (it == null) "cancel" else "selected") }, params))
                    beforeResult(vm, view)
                }
                assertEquals("cancel", responses.poll(5, TimeUnit.SECONDS))
                assertEquals(1, picker.hits)
                instrumentation.waitForIdleSync()
                assertTrue(responses.isEmpty())
            } finally {
                instrumentation.removeMonitor(picker)
            }
        }
    }

    @Test
    fun chooserCancelsOnceWhenTheSystemPickerCloses() = checkChooserCancellation { _, _ -> }

    @Test
    fun chooserCancelsOnceWhenSwitchingTabs() = checkChooserCancellation { vm, _ ->
        vm.processIntent(BrowserIntent.AddTab("about:blank"))
    }

    @Test
    fun chooserCancelsOnceWhenNavigating() = checkChooserCancellation { _, view ->
        view.webViewClient.onPageStarted(view, "https://next.invalid/", null)
    }

    @Test
    fun selectedDocumentReachesOnlyTheRequestingPage() {
        withTab { _, _, view ->
            loadPage(view, "https://upload.invalid/", "Upload")
            val resolver = instrumentation.targetContext.contentResolver
            val name = "peach-${SystemClock.elapsedRealtime()}.txt"
            val file = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                android.content.ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                }))
            try {
                resolver.openOutputStream(file)!!.use { it.write("Peach fixture".toByteArray()) }
                eval(view, """
                    const input = document.createElement('input');
                    input.type = 'file';
                    input.accept = 'text/plain';
                    input.style = 'position:fixed;inset:0;width:100vw;height:100vh';
                    input.onchange = async () => window.selected = await input.files[0].text();
                    document.body.appendChild(input);
                    input.getBoundingClientRect().width;
                """.trimIndent())
                tapButton(view)
                val automation = instrumentation.uiAutomation
                await("The system picker did not show $name") {
                    val node = automation.rootInActiveWindow?.findAccessibilityNodeInfosByText(name)
                        ?.firstOrNull { it.text?.toString() == name } ?: return@await false
                    generateSequence(node) { it.parent }.firstOrNull { it.isClickable }
                        ?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true
                }
                await("The web page did not receive the selected document") {
                    eval(view, "window.selected") == "\"Peach fixture\""
                }
            } finally {
                resolver.delete(file, null, null)
            }
        }
    }

    @Test
    fun navigationRemovesUnfinishedPageDownload() {
        withTab { vm, _, view ->
            loadPage(view, "https://document.invalid/", "Document")
            val resolver = instrumentation.targetContext.contentResolver
            // Some WebViews omit the blob's suggested name. Track the actual MediaStore row.
            fun files() = resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.IS_PENDING),
                android.os.Bundle().apply {
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                }, null
            )!!.use { rows -> buildMap { while (rows.moveToNext()) put(rows.getLong(0), rows.getInt(1)) } }
            val existing = files().keys
            eval(view, """
                window.fetch = () => new Promise(() => {});
                const a = document.createElement('a');
                a.href = URL.createObjectURL(new Blob(['%PDF-1.4'], {type:'application/pdf'}));
                a.download = 'pending.pdf';
                document.body.appendChild(a);
                a.click();
            """.trimIndent())
            await("Missing download prompt") { ui { view.downloadDialog?.isShowing == true } }
            ui {
                (view.downloadDialog as android.app.AlertDialog)
                    .getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            }
            await("Missing pending file") { (files() - existing).values.singleOrNull() == 1 }
            loadPage(view, "https://document.invalid/next", "Next")
            await("A partial file survived navigation") { (files() - existing).isEmpty() }
            assertTrue(vm.state.value.sessionDownloads.isEmpty())
        }
    }

    @Test
    fun generatedPdfIsConfirmedAndSavedWithoutStoringItsBlobUrl() {
        withTab { vm, _, view ->
            loadPage(view, "https://document.invalid/", "Receipt")
            val payload = "%PDF-1.4\n" + "x".repeat(250000)
            eval(view, """
                const a = document.createElement('a');
                a.href = URL.createObjectURL(new Blob(['%PDF-1.4\n' + 'x'.repeat(250000)], {type:'application/pdf'}));
                a.download = 'example.pdf';
                document.body.appendChild(a);
                a.click();
                URL.revokeObjectURL(a.href);
            """.trimIndent())
            await("Generated file did not request confirmation") { ui { view.downloadDialog?.isShowing == true } }
            assertTrue(vm.state.value.sessionDownloads.isEmpty())
            ui {
                (view.downloadDialog as android.app.AlertDialog)
                    .getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            }
            await("Generated file did not save") { vm.state.value.sessionDownloads.isNotEmpty() }
            val item = vm.state.value.sessionDownloads.first()
            val uri = Uri.parse(item.localUri!!)
            val resolver = instrumentation.targetContext.contentResolver
            try {
                assertEquals("https://document.invalid", item.url)
                assertTrue(item.isCompleted)
                assertEquals(payload, resolver.openInputStream(uri)!!.bufferedReader().use { it.readText() })
            } finally {
                resolver.delete(uri, null, null)
            }
        }
    }

    @Test
    fun desktopModeAndTextZoomFollowTheActiveTab() {
        withTab { vm, _, view ->
            val mobile = ui { view.settings.userAgentString }
            ui {
                vm.processIntent(BrowserIntent.SetTextZoom(135))
                vm.processIntent(BrowserIntent.SetDesktopSite(true))
            }
            await("Missing desktop settings") {
                ui { view.settings.userAgentString.contains("X11") && view.settings.textZoom == 135 }
            }
            ui {
                vm.processIntent(BrowserIntent.SetDesktopSite(false))
                vm.processIntent(BrowserIntent.SetTextZoom(100))
            }
            await("Mobile settings not restored") {
                ui { view.settings.userAgentString == mobile && view.settings.textZoom == 100 }
            }
        }
    }

    @Test
    fun isolatedCookieAndStorageLifetimes() {
        org.junit.Assume.assumeTrue(ui { SiteProfiles.supported })
        withTab { vm, _, _ ->
            val host = "peach-storage.invalid"
            val address = "https://$host/"
            fun send(intent: BrowserIntent) = ui { vm.processIntent(intent) }
            fun open(): PeachNativeWebView {
                send(BrowserIntent.AddTab(address))
                val tab = vm.state.value.activeTabId
                await("Site did not attach") { ui { AndroidTabWebViewPool.get(tab)?.isShown == true } }
                val view = ui { AndroidTabWebViewPool.get(tab)!! }
                loadPage(view, address, "Profile")
                return view
            }
            fun write(view: WebView) {
                assertEquals("true", eval(view, """document.cookie="peach=1; Secure; Path=/; Max-Age=600";
                    localStorage.setItem("peach", "yes"); document.cookie.includes("peach=1")"""))
            }
            fun saved(view: WebView, expected: Boolean) {
                assertEquals(expected.toString(), eval(view, "document.cookie.includes('peach=1')"))
                assertEquals(expected.toString(), eval(view, "localStorage.getItem('peach') === 'yes'"))
            }
            try {
                send(BrowserIntent.SetLoginLifetime(host, LoginLifetime.TAB))
                write(open())
                saved(open(), false)
                send(BrowserIntent.CloseCurrentTab)
                send(BrowserIntent.CloseCurrentTab)
                saved(open(), false)
                send(BrowserIntent.SetLoginLifetime(host, LoginLifetime.BROWSER))
                write(open())
                saved(open(), true)
                ui { vm.resetToCleanSession() }
                saved(open(), false)
                send(BrowserIntent.SetLoginLifetime(host, LoginLifetime.MANUAL))
                write(open())
                ui { vm.resetToCleanSession() }
                saved(open(), true)
                send(BrowserIntent.TogglePrivateMode(true))
                saved(open(), false)
                send(BrowserIntent.TogglePrivateMode(false))
                saved(open(), true)
                send(BrowserIntent.ShredSiteData(host))
                saved(open(), false)
            } finally {
                send(BrowserIntent.TogglePrivateMode(false))
                send(BrowserIntent.SetLoginLifetime(host, null))
                ui { vm.resetToCleanSession() }
            }
        }
    }

    @Test
    fun reopeningOverHomeRetiresTheReplacedTabsCookies() {
        org.junit.Assume.assumeTrue(ui { SiteProfiles.supported })
        ActivityScenario.launch(MainActivity::class.java).use {
            val vm = GlobalContext.get().get<BrowserViewModel>()
            val host = "peach-replaced.invalid"
            val address = "https://$host/"
            fun send(intent: BrowserIntent) = ui { vm.processIntent(intent) }
            try {
                send(BrowserIntent.ResetToCleanSession)
                send(BrowserIntent.AddTab("https://article.invalid/"))
                send(BrowserIntent.CloseCurrentTab)
                send(BrowserIntent.SetLoginLifetime(host, LoginLifetime.TAB))
                send(BrowserIntent.LoadUrl(address))
                val tab = vm.state.value.activeTabId
                await("Tab did not attach") { ui { AndroidTabWebViewPool.get(tab)?.isShown == true } }
                val view = ui { AndroidTabWebViewPool.get(tab)!! }
                loadPage(view, address, "Temporary login")
                val cookies = ui { WebViewCompat.getProfile(view).cookieManager }
                assertEquals("true", eval(view, """document.cookie="temporary=1; Secure; Path=/";
                    document.cookie.includes("temporary=1")"""))
                send(BrowserIntent.GoHome)
                assertTrue(ui { cookies.getCookie(address).orEmpty().contains("temporary=1") })
                send(BrowserIntent.ReopenClosedTab)
                assertEquals("https://article.invalid/", vm.state.value.currentUrl)
                await("Replaced tab still has a login") {
                    ui { cookies.getCookie(address).isNullOrEmpty() }
                }
            } finally {
                send(BrowserIntent.SetLoginLifetime(host, null))
                send(BrowserIntent.ResetToCleanSession)
            }
        }
    }

    @Test
    fun rememberedLoginSurvivesRelaunch() {
        org.junit.Assume.assumeTrue(ui { SiteProfiles.supported })
        // Running this test twice with -e peachRestart seed and then verify also exercises cold startup.
        val phase = InstrumentationRegistry.getArguments().getString("peachRestart")
        val host = "peach-relaunch.invalid"
        val url = "https://$host/"
        fun visit(seed: Boolean) = withTab { vm, _, _ ->
            if (seed) ui { vm.processIntent(BrowserIntent.SetLoginLifetime(host, LoginLifetime.MANUAL)) }
            assertEquals(LoginLifetime.MANUAL, vm.state.value.loginLifetimes[host])
            ui { vm.processIntent(BrowserIntent.AddTab(url)) }
            val tab = vm.state.value.activeTabId
            await("Relaunch tab did not attach") { ui { AndroidTabWebViewPool.get(tab)?.isShown == true } }
            val view = ui { AndroidTabWebViewPool.get(tab)!! }
            loadPage(view, url, "Relaunch")
            if (seed) eval(view, """
                document.cookie = 'relaunch=yes; Secure; Max-Age=600; Path=/';
                localStorage.setItem('relaunch', 'yes');
            """.trimIndent())
            assertEquals("true", eval(view, "document.cookie.includes('relaunch=yes')"))
            assertEquals("\"yes\"", eval(view, "localStorage.getItem('relaunch')"))
        }
        try {
            if (phase != "verify") visit(true)
            if (phase != "seed") visit(false)
        } finally {
            if (phase != "seed") ui {
                GlobalContext.get().get<BrowserViewModel>().processIntent(BrowserIntent.SetLoginLifetime(host, null))
            }
        }
    }

    @Test
    @Suppress("DEPRECATION")
    fun sameTabCrossesProfileBoundariesWithoutSharingDomainCookies() {
        org.junit.Assume.assumeTrue(ui { SiteProfiles.supported })
        withTab { vm, tab, initial ->
            val host = "profile.invalid"
            var current = initial
            fun follow(url: String) {
                val previous = current
                assertTrue(ui { previous.webViewClient.shouldOverrideUrlLoading(previous, url) })
                await("Tab did not switch profiles for $url") {
                    ui { AndroidTabWebViewPool.get(tab)?.let { it !== previous && it.isShown } == true }
                }
                current = ui { AndroidTabWebViewPool.get(tab)!! }
                loadPage(current, url, "Profile boundary")
                assertEquals(tab, vm.state.value.activeTabId)
            }
            try {
                ui { vm.processIntent(BrowserIntent.SetLoginLifetime(host, LoginLifetime.TAB)) }
                follow("https://$host/")
                assertEquals("true", eval(current,
                    """document.cookie='isolated=1; Domain=$host; Secure; Path=/'; document.cookie.includes('isolated=1')"""))
                follow("https://www.$host/")
                assertEquals("false", eval(current, "document.cookie.includes('isolated=1')"))
                follow("https://$host/return")
                assertEquals("true", eval(current, "document.cookie.includes('isolated=1')"))
            } finally {
                ui { vm.processIntent(BrowserIntent.SetLoginLifetime(host, null)) }
            }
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
