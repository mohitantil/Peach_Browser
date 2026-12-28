package com.example.peachbrowser

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import com.example.peachbrowser.presentation.mvi.SiteShieldConfig
import com.example.peachbrowser.util.AndroidContextHolder
import com.example.peachbrowser.util.clearWebViewFilesPreInit
import com.example.peachbrowser.util.revokeOsSensorPermissionsOnKill
import com.example.peachbrowser.webview.AdBlocker
import com.example.peachbrowser.webview.PeachNativeWebView
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.io.File
import java.nio.file.Path

@DisplayName("Android Play Store Readiness, Shield Enforcement & Session Cleanup JUnit 5 Suite")
class AndroidPlayStoreComplianceJUnit5Test {

    private fun createTempBackedContext(
        rootDir: File,
        permissionGrantResult: Int = PackageManager.PERMISSION_DENIED,
        throwOnRevoke: Boolean = false
    ): Context {
        val dataDir = File(rootDir, "data").apply { mkdirs() }
        val cacheDir = File(rootDir, "cache").apply { mkdirs() }
        val webviewDir = File(rootDir, "app_webview_private").apply { mkdirs() }

        return object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getPackageName(): String = "com.example.peachbrowser"
            override fun getDataDir(): File = dataDir
            override fun getCacheDir(): File = cacheDir
            override fun getDir(name: String, mode: Int): File {
                return if (name == "webview") webviewDir else File(dataDir, "app_$name").apply { mkdirs() }
            }

            override fun checkPermission(permission: String, pid: Int, uid: Int): Int {
                return permissionGrantResult
            }

            override fun revokeSelfPermissionsOnKill(permissions: MutableCollection<String>) {
                if (throwOnRevoke) throw SecurityException("Simulated security exception")
            }
        }
    }

    private fun findRepoRoot(): File {
        return generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "app/androidApp/src/main/AndroidManifest.xml").isFile }
            ?: error("Could not locate PeachBrowser repo root from ${System.getProperty("user.dir")}")
    }

    @Test
    fun grantedDocumentUsesProviderOnlyForMissingMimeType() {
        assertEquals("text/plain", previewMimeType(null) { "text/plain; charset=utf-8" })
        assertEquals("text/html", previewMimeType("") { "application/xhtml+xml" })
        assertEquals(null, previewMimeType(null) { "application/octet-stream" })
        assertEquals(null, previewMimeType("application/zip") { error("Explicit type must win") })
        assertEquals("text/html", previewMimeType("text/html") { error("Unnecessary provider call") })
    }

    @Nested
    @DisplayName("AdBlocker Per-Site & ServiceWorker Override Resolution")
    inner class AdBlockerOverrideTests {

        @BeforeEach
        @AfterEach
        fun resetAdBlockerState() {
            AdBlocker.globalShieldEnabled = true
            AdBlocker.globalSiteExceptions = emptySet()
            AdBlocker.globalSiteShieldOverrides = emptyMap()
            AdBlocker.onBlockedCountChanged = null
            AdBlocker.resetAllCounts()
        }

        @Test
        fun longestMatchingOverrideWinsOverParentDomainAndSubdomainMatchingWorks() {
            AdBlocker.globalShieldEnabled = true
            AdBlocker.globalSiteShieldOverrides = mapOf(
                "example.com" to SiteShieldConfig(shieldsUp = false, blockTrackersAndAds = false),
                "shop.example.com" to SiteShieldConfig(shieldsUp = true, blockTrackersAndAds = true),
                "checkout.shop.example.com" to SiteShieldConfig(shieldsUp = true, blockTrackersAndAds = false)
            )

            assertFalse(AdBlocker.isShieldActiveForHost("example.com"))
            assertFalse(AdBlocker.isShieldActiveForHost("blog.example.com"))
            assertTrue(AdBlocker.isShieldActiveForHost("shop.example.com"))
            assertTrue(AdBlocker.isShieldActiveForHost("cdn.shop.example.com"))
            assertFalse(AdBlocker.isShieldActiveForHost("checkout.shop.example.com"))
            assertFalse(AdBlocker.isShieldActiveForHost("pay.checkout.shop.example.com"))
        }

        @Test
        fun globalShieldOffWithExplicitPerSiteOverrideOnAndOff() {
            AdBlocker.globalShieldEnabled = false
            AdBlocker.globalSiteShieldOverrides = mapOf(
                "strict.example" to SiteShieldConfig(shieldsUp = true, blockTrackersAndAds = true),
                "paused.example" to SiteShieldConfig(shieldsUp = false, blockTrackersAndAds = false)
            )

            // Unconfigured site respects globalShieldEnabled = false
            assertFalse(AdBlocker.isShieldActiveForHost("unconfigured.example"))
            // Explicit per-site override ON enables filtering even when global is OFF
            assertTrue(AdBlocker.isShieldActiveForHost("strict.example"))
            assertTrue(AdBlocker.isShieldActiveForHost("sub.strict.example"))
            // Explicit per-site override OFF stays OFF
            assertFalse(AdBlocker.isShieldActiveForHost("paused.example"))
        }

        @Test
        fun serviceWorkerCannotBorrowAnUnrelatedTabsException() {
            AdBlocker.globalShieldEnabled = false
            assertFalse(AdBlocker.isShieldActiveForHost(""))
            AdBlocker.globalSiteShieldOverrides = mapOf(
                "strict.example" to SiteShieldConfig(shieldsUp = true, blockTrackersAndAds = true)
            )

            // Unattributed worker requests must respect active protection.
            assertTrue(AdBlocker.isShieldActiveForHost(""))

            // Site exception overrides even an explicit shieldsUp override
            AdBlocker.globalSiteExceptions = setOf("strict.example")
            assertFalse(AdBlocker.isShieldActiveForHost("strict.example"))
            assertTrue(AdBlocker.isShieldActiveForHost(""))
        }

        @ParameterizedTest
        @CsvSource(
            "doubleclick.net, true",
            "pagead2.googlesyndication.com, true",
            "sub.doubleclick.net, true",
            "Sub.DoubleClick.NET., true",
            "notdoubleclick.net, false",
            "doubleclick.net.example.org, false",
            "gstatic.com, false",
            "accounts.google.com, false",
            "example.com, false"
        )
        fun adHostsAndEssentialDomainsAreClassifiedAccurately(host: String, expectedAdHost: Boolean) {
            val isAd = AdBlocker.isDomainMatching(host, AdBlocker.AD_HOSTS) &&
                !AdBlocker.isDomainMatching(host, AdBlocker.ESSENTIAL_DOMAINS)
            assertEquals(expectedAdHost, isAd)
        }

        @Test
        fun blockedCountersTrackAndResetPerHost() {
            AdBlocker.recordBlocked("https://www.news.example/page")
            AdBlocker.recordBlocked("news.example")
            assertEquals(2, AdBlocker.getBlockedCount("news.example"))

            AdBlocker.resetHostCount("www.news.example")
            assertEquals(0, AdBlocker.getBlockedCount("news.example"))
        }
    }

    @Nested
    @DisplayName("PeachNativeWebView Farbling, Shield & Cookie Policy Enforcement")
    inner class PeachNativeWebViewShieldTests {

        @Test
        fun farblingRespectsGlobalShieldToggleAndPerSiteOverrides(@TempDir tempDir: Path) {
            val webView = PeachNativeWebView(createTempBackedContext(tempDir.toFile()))

            // Global shield ON + farbling ON -> enabled
            webView.isShieldEnabled = true
            webView.isFarblingEnabled = true
            assertTrue(webView.isFarblingActiveForHost("site.example"))

            // Global shield OFF + farbling ON -> disabled when no per-site override
            webView.isShieldEnabled = false
            assertFalse(webView.isFarblingActiveForHost("site.example"))

            // Global shield OFF + explicit per-site override ON with blockFingerprinting = true -> enabled
            webView.siteShieldOverrides = mapOf(
                "strict.example" to SiteShieldConfig(
                    shieldsUp = true,
                    blockTrackersAndAds = true,
                    blockFingerprinting = true,
                    blockCookies = true
                ),
                "no-farble.example" to SiteShieldConfig(
                    shieldsUp = true,
                    blockTrackersAndAds = true,
                    blockFingerprinting = false,
                    blockCookies = true
                )
            )
            assertTrue(webView.isFarblingActiveForHost("https://sub.strict.example/test"))
            assertFalse(webView.isFarblingActiveForHost("no-farble.example"))

            // Global shield ON + farbling OFF + no override -> disabled
            webView.siteShieldOverrides = emptyMap()
            webView.isShieldEnabled = true
            webView.isFarblingEnabled = false
            assertFalse(webView.isFarblingActiveForHost("site.example"))

            // A compatibility exception does not imply third-party cookie permission.
            webView.isFarblingEnabled = true
            webView.siteShieldOverrides = mapOf(
                "strict.example" to SiteShieldConfig(
                    shieldsUp = true,
                    blockTrackersAndAds = true,
                    blockScripts = true,
                    blockFingerprinting = true,
                    blockCookies = true
                ),
                "paused.example" to SiteShieldConfig(
                    shieldsUp = false,
                    blockScripts = true
                )
            )
            assertTrue(webView.isScriptBlockedForHost("strict.example"))
            assertFalse(webView.isScriptBlockedForHost("paused.example"))
            assertFalse(webView.isScriptBlockedForHost("unconfigured.example"))

            webView.siteExceptions = setOf("sso.example", "strict.example")
            assertFalse(webView.isFarblingActiveForHost("login.sso.example"))
            assertFalse(webView.isShieldActiveForHost("login.sso.example"))
            assertFalse(webView.isScriptBlockedForHost("sub.strict.example"))
            assertFalse(webView.isThirdPartyCookieAllowedForHost("login.sso.example"))
            assertFalse(webView.isThirdPartyCookieAllowedForHost("strict.example"))
            assertTrue(webView.privacyHeadersForHost("login.sso.example").isEmpty())
        }

        @Test
        fun previousHostDoesNotGrantTheNextPageItsCookieOrTrackerException(@TempDir tempDir: Path) {
            val view = PeachNativeWebView(createTempBackedContext(tempDir.toFile()))
            view.currentMainFrameHost = "trusted.example"
            view.siteExceptions = setOf("trusted.example")
            view.siteShieldOverrides = mapOf("trusted.example" to SiteShieldConfig(blockCookies = false))
            assertTrue(view.isThirdPartyCookieAllowedForHost("trusted.example"))
            for (host in listOf("trusted.example.invalid", "accounts.google.com", "ssc.gov.in", "rrbapply.gov.in", "nta.ac.in")) {
                assertFalse(view.isThirdPartyCookieAllowedForHost(host))
                assertTrue(view.isShieldActiveForHost(host))
            }
            view.isPrivateMode = true
            assertFalse(view.isThirdPartyCookieAllowedForHost("trusted.example"))
        }

        @Test
        fun thirdPartyCookiesAndPrivacyHeadersFollowShieldAndPrivateMode(@TempDir tempDir: Path) {
            val webView = PeachNativeWebView(createTempBackedContext(tempDir.toFile()))
            webView.isShieldEnabled = true
            webView.isPrivateMode = false
            webView.isTrackingProtectionEnabled = true

            assertFalse(webView.isThirdPartyCookieAllowedForHost("news.example"))
            assertEquals(mapOf("DNT" to "1", "Sec-GPC" to "1"), webView.privacyHeadersForHost("news.example"))

            // Global shield OFF in normal mode -> 3P cookies allowed, no DNT/GPC headers
            webView.isShieldEnabled = false
            assertTrue(webView.isThirdPartyCookieAllowedForHost("news.example"))
            assertTrue(webView.privacyHeadersForHost("news.example").isEmpty())

            // Global shield OFF in private mode -> 3P cookies still blocked
            webView.isPrivateMode = true
            webView.siteExceptions = setOf("login.example")
            assertFalse(webView.isThirdPartyCookieAllowedForHost("login.example"))
            assertFalse(webView.isThirdPartyCookieAllowedForHost("news.example"))
        }
    }

    @Nested
    @DisplayName("Pre-Init WebView Profile & Cache Cleanup")
    inner class PreInitSessionWipeTests {

        @Test
        fun clearWebViewFilesPreInitDeletesAllChromiumProfileAndCacheTrees(@TempDir tempDir: Path) {
            val root = tempDir.toFile()
            val context = createTempBackedContext(root)
            val dataDir = context.dataDir
            val cacheDir = context.cacheDir
            val privateWebviewDir = context.getDir("webview", Context.MODE_PRIVATE)

            val residualFiles = listOf(
                File(dataDir, "app_webview/Cookies"),
                File(dataDir, "app_webview/Default/Local Storage/leveldb/000005.ldb"),
                File(dataDir, "app_webview/Default/Service Worker/CacheStorage/index.txt"),
                File(privateWebviewDir, "Cookies"),
                File(cacheDir, "WebView/Default/HTTP Cache/Cache_Data/data_0"),
                File(cacheDir, "org.chromium.android_webview/index"),
                File(cacheDir, "Code Cache/js/script_hash")
            )
            residualFiles.forEach { file ->
                file.parentFile?.mkdirs()
                file.writeText("stale-session-artifact")
                assertTrue(file.exists())
            }

            // Unrelated app database/cache file outside WebView trees must stay intact
            val unrelatedDb = File(dataDir, "databases/peach.db").apply {
                parentFile?.mkdirs()
                writeText("bookmarks-data")
            }

            AdBlocker.recordBlocked("tracker.example")
            assertEquals(1, AdBlocker.getBlockedCount("tracker.example"))

            clearWebViewFilesPreInit(context)

            assertFalse(File(dataDir, "app_webview").exists())
            assertFalse(privateWebviewDir.exists())
            assertFalse(File(cacheDir, "WebView").exists())
            assertFalse(File(cacheDir, "org.chromium.android_webview").exists())
            assertFalse(File(cacheDir, "Code Cache").exists())
            assertEquals(0, AdBlocker.getBlockedCount("tracker.example"))
            assertTrue(unrelatedDb.exists())

            // Re-running on missing/empty directories must be a safe no-op
            assertDoesNotThrow { clearWebViewFilesPreInit(context) }
        }
    }

    @Nested
    @DisplayName("Manifest, Adaptive Monochrome Icon, Privacy Policy & Repo Hygiene")
    inner class ManifestAndPlayStoreComplianceTests {

        @Test
        fun androidManifestSatisfiesPlayStoreSecurityAndLifecycleRequirements() {
            val repoRoot = findRepoRoot()
            val manifest = File(repoRoot, "app/androidApp/src/main/AndroidManifest.xml").readText()

            assertTrue(manifest.contains("""android:allowBackup="false""""))
            assertTrue(manifest.contains("""android:enableOnBackInvokedCallback="true""""))
            assertTrue(manifest.contains("""android:foregroundServiceType="mediaPlayback""""))
            assertTrue(manifest.contains("""android:dataExtractionRules="@xml/data_extraction_rules""""))
            assertTrue(manifest.contains("""android:fullBackupContent="@xml/backup_rules""""))
            assertFalse(manifest.contains("""android:usesCleartextTraffic="true""""))

            // Camera and mic features must be optional so non-camera devices aren't excluded on Play Store
            assertTrue(manifest.contains("""android:name="android.hardware.camera" android:required="false""""))
            assertTrue(manifest.contains("""android:name="android.hardware.microphone" android:required="false""""))
        }

        @Test
        fun adaptiveLauncherIconsUseDedicatedTransparentMonochromeVector() {
            val repoRoot = findRepoRoot()
            val icLauncher = File(repoRoot, "app/androidApp/src/main/res/mipmap-anydpi-v26/ic_launcher.xml").readText()
            val icLauncherRound = File(repoRoot, "app/androidApp/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml").readText()
            val monochromeDrawable = File(repoRoot, "app/androidApp/src/main/res/drawable/ic_launcher_monochrome.xml")

            assertTrue(icLauncher.contains("""<monochrome android:drawable="@drawable/ic_launcher_monochrome""""))
            assertTrue(icLauncherRound.contains("""<monochrome android:drawable="@drawable/ic_launcher_monochrome""""))
            assertTrue(monochromeDrawable.isFile)
            val vectorXml = monochromeDrawable.readText()
            assertTrue(vectorXml.contains("<vector"))
            // Transparent silhouette should not paint a full-bleed background rect
            assertFalse(vectorXml.contains("M0,0"))
        }

        @Test
        fun privacyPolicyAndAndroidSourcesHaveZeroAiUiEntryPointsAndPeachPythonRemainsUntouched() {
            val repoRoot = findRepoRoot()

            val privacyPolicy = File(repoRoot, "PRIVACY_POLICY.md").readText()
            assertTrue(privacyPolicy.contains("revokeSelfPermissionsOnKill"))
            assertTrue(privacyPolicy.contains("API 33"))
            assertTrue(privacyPolicy.contains("SessionPermissionManager"))
            val settings = File(repoRoot, "app/shared/src/commonMain/kotlin/com/example/peachbrowser/ui/screens/settings/SettingsScreen.kt").readText()
            privacyPolicy.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("Updated ") }
                .forEach { assertTrue(settings.contains(it), "Missing disclosure in Settings: $it") }

            val androidMainDir = File(repoRoot, "app/androidApp/src/main/kotlin")
            val androidKtFiles = androidMainDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
            assertTrue(androidKtFiles.isNotEmpty())
            for (file in androidKtFiles) {
                val content = file.readText()
                assertFalse(content.contains("ChatDrawer"), "Unexpected ChatDrawer in ${file.name}")
                assertFalse(content.contains("AiSettings"), "Unexpected AiSettings in ${file.name}")
                assertFalse(content.contains("Ask AI"), "Unexpected 'Ask AI' in ${file.name}")
            }

            // Verify SettingsScreen exposes Privacy Policy & Data Safety summary and strings.xml has clean branding
            val settingsScreen = File(
                repoRoot,
                "app/shared/src/commonMain/kotlin/com/example/peachbrowser/ui/screens/settings/SettingsScreen.kt"
            ).readText()
            assertTrue(settingsScreen.contains("Privacy Policy & Data Safety"))
            assertTrue(settingsScreen.contains("revokeSelfPermissionsOnKill"))

            val stringsXml = File(repoRoot, "app/androidApp/src/main/res/values/strings.xml").readText()
            assertTrue(stringsXml.contains("Peach Browser"))
            assertFalse(stringsXml.contains("AI", ignoreCase = true))
            assertFalse(stringsXml.contains("Pikachu", ignoreCase = true))

            // Verify Peach-Python sibling workspace remains intact and untouched by KMP/Android code
            val peachPythonDir = listOfNotNull(
                File(repoRoot, "Peach-Python"),
                repoRoot.parentFile?.let { File(it, "Peach-Python") }
            ).firstOrNull { it.isDirectory }
                ?: error("Expected Peach-Python directory to exist untouched")
            assertTrue(peachPythonDir.isDirectory)
            val ktInPython = peachPythonDir.walkTopDown().any { it.isFile && it.extension == "kt" }
            assertFalse(ktInPython, "Peach-Python must remain untouched with no Kotlin files")
        }
    }

    @Nested
    @DisplayName("OS Sensor Permission Revocation Safety")
    inner class OsSensorRevocationSafetyTests {

        @BeforeEach
        @AfterEach
        fun clearHolder() {
            AndroidContextHolder.isSensorConsentFlowActive = false
            AndroidContextHolder.hasRequestedNotificationPermission = false
        }

        @Test
        fun revokeOsSensorPermissionsOnKillIsSafeAcrossDeniedGrantedAndExceptionContexts(@TempDir tempDir: Path) {
            val deniedCtx = createTempBackedContext(tempDir.toFile(), PackageManager.PERMISSION_DENIED)
            val grantedCtx = createTempBackedContext(tempDir.toFile(), PackageManager.PERMISSION_GRANTED)
            val throwingCtx = createTempBackedContext(tempDir.toFile(), PackageManager.PERMISSION_GRANTED, throwOnRevoke = true)

            assertDoesNotThrow { revokeOsSensorPermissionsOnKill(deniedCtx) }
            assertDoesNotThrow { revokeOsSensorPermissionsOnKill(grantedCtx) }
            assertDoesNotThrow { revokeOsSensorPermissionsOnKill(throwingCtx) }
        }
    }
}
