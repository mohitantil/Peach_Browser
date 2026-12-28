package com.example.peachbrowser

import com.example.peachbrowser.data.db.DriverFactory
import com.example.peachbrowser.db.PeachDatabase
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.mvi.BrowserState
import com.example.peachbrowser.presentation.mvi.DEFAULT_SITE_EXCEPTIONS
import com.example.peachbrowser.presentation.mvi.DownloadItem
import com.example.peachbrowser.presentation.mvi.MediaMetadataState
import com.example.peachbrowser.presentation.mvi.SiteShieldConfig
import com.example.peachbrowser.util.SearchEngine
import com.example.peachbrowser.util.SensorType
import com.example.peachbrowser.util.SessionPermissionManager
import com.example.peachbrowser.presentation.viewmodel.BrowserViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@DisplayName("Privacy Shield, Fresh Session & Ephemeral Sensor JUnit 5 Suite")
class PrivacyShieldAndSessionJUnit5Test {

    @Nested
    @DisplayName("BrowserViewModel Privacy Shield, Fresh Session & No-AI Invariants")
    inner class BrowserViewModelPrivacyAndSessionTests {

        private val activeScopes = mutableListOf<CoroutineScope>()

        private fun newScope(): CoroutineScope {
            val s = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            activeScopes.add(s)
            return s
        }

        private fun createViewModel(
            db: PeachDatabase = PeachDatabase(DriverFactory().createDriver())
        ): Pair<BrowserViewModel, PeachDatabase> {
            val vm = BrowserViewModel(
                database = db,
                dbDispatcher = Dispatchers.Unconfined,
                overrideScope = newScope()
            )
            return vm to db
        }

        @AfterEach
        fun tearDown() {
            activeScopes.forEach { it.cancel() }
            activeScopes.clear()
        }

        @Test
        fun clearSessionOnExitDefaultsToTrueAndPersistsToggleAcrossRestarts() {
            val (vm1, db) = createViewModel()
            assertTrue(vm1.state.value.isClearSessionOnExitEnabled)
            assertFalse(vm1.state.value.isPrivateMode)

            vm1.processIntent(BrowserIntent.ToggleClearSessionOnExit(false))
            assertFalse(vm1.state.value.isClearSessionOnExitEnabled)

            val (vm2, _) = createViewModel(db)
            assertFalse(vm2.state.value.isClearSessionOnExitEnabled)

            vm2.processIntent(BrowserIntent.ToggleClearSessionOnExit(true))
            val (vm3, _) = createViewModel(db)
            assertTrue(vm3.state.value.isClearSessionOnExitEnabled)
        }

        @Test
        fun globalAdBlockToggleUpdatesStateReloadTriggerAndUrlFilteringInDepth() {
            val (vm, db) = createViewModel()
            assertTrue(vm.state.value.isAdBlockEnabled)
            val triggerBefore = vm.state.value.shouldReloadTrigger

            vm.processIntent(BrowserIntent.ToggleAdBlock(false))
            assertFalse(vm.state.value.isAdBlockEnabled)
            assertEquals(triggerBefore + 1, vm.state.value.shouldReloadTrigger)

            // No-op toggle should not increment reload trigger again
            vm.processIntent(BrowserIntent.ToggleAdBlock(false))
            assertEquals(triggerBefore + 1, vm.state.value.shouldReloadTrigger)

            // With global shields OFF and no per-site override, tracking params are not stripped on LoadUrl
            vm.processIntent(BrowserIntent.LoadUrl("https://news.example/article?utm_source=feed&id=9"))
            assertEquals("https://news.example/article?utm_source=feed&id=9", vm.state.value.currentUrl)

            // Persists across restart
            val (vmRestarted, _) = createViewModel(db)
            assertFalse(vmRestarted.state.value.isAdBlockEnabled)

            // Re-enabling global shield restores stripping
            vmRestarted.processIntent(BrowserIntent.ToggleAdBlock(true))
            assertTrue(vmRestarted.state.value.isAdBlockEnabled)
            vmRestarted.processIntent(BrowserIntent.LoadUrl("https://news.example/article?utm_source=feed&id=9"))
            assertEquals("https://news.example/article?id=9", vmRestarted.state.value.currentUrl)
        }

        @Test
        fun perSiteOverridesResolveLongestMatchAndCleanUpProperly() {
            val (vm, db) = createViewModel()
            vm.processIntent(
                BrowserIntent.ToggleSiteShield(
                    "example.com",
                    SiteShieldConfig(shieldsUp = false, blockTrackersAndAds = false, blockCookies = false)
                )
            )
            vm.processIntent(
                BrowserIntent.ToggleSiteShield(
                    "secure.example.com",
                    SiteShieldConfig(shieldsUp = true, blockTrackersAndAds = true, blockCookies = true)
                )
            )

            // Subdomain override takes precedence over parent domain override
            vm.processIntent(BrowserIntent.LoadUrl("https://api.secure.example.com/v1?fbclid=track123&ok=1"))
            assertEquals("https://api.secure.example.com/v1?ok=1", vm.state.value.currentUrl)

            // Unmatched sibling subdomain falls back to parent disabled override
            vm.processIntent(BrowserIntent.LoadUrl("https://blog.example.com/post?fbclid=track123&ok=1"))
            assertEquals("https://blog.example.com/post?fbclid=track123&ok=1", vm.state.value.currentUrl)

            // Clear parent override restores global default (ON)
            vm.processIntent(BrowserIntent.ClearSiteShieldOverride("https://www.example.com/"))
            assertFalse(vm.state.value.siteShieldOverrides.containsKey("example.com"))
            assertTrue(vm.state.value.siteShieldOverrides.containsKey("secure.example.com"))

            val (reloaded, _) = createViewModel(db)
            assertFalse(reloaded.state.value.siteShieldOverrides.containsKey("example.com"))
            assertTrue(reloaded.state.value.siteShieldOverrides.containsKey("secure.example.com"))
        }

        @Test
        fun enableSiteShieldsForcesOverrideWhenGlobalPrivacyShieldIsOffEvenIfTrackingProtectionRemainsOn() {
            val (vm, _) = createViewModel()
            vm.processIntent(BrowserIntent.ToggleAdBlock(false))
            assertFalse(vm.state.value.isAdBlockEnabled)
            assertTrue(vm.state.value.isTrackingProtectionEnabled)
            vm.processIntent(BrowserIntent.AddSiteException("accounts.google.com"))
            assertTrue(vm.state.value.siteExceptions.contains("accounts.google.com"))

            vm.processIntent(BrowserIntent.EnableSiteShields("accounts.google.com"))

            assertFalse(vm.state.value.siteExceptions.contains("accounts.google.com"))
            val override = vm.state.value.siteShieldOverrides["accounts.google.com"]
            assertTrue(
                override != null && override.shieldsUp && override.blockTrackersAndAds,
                "Expected EnableSiteShields to create an active per-site override when global Privacy Shield (isAdBlockEnabled) is false, even while isTrackingProtectionEnabled is true; got override=$override"
            )
        }

        @Test
        fun portalPreferencePersistsAndCallbackSecretsStayOutOfHistory() {
            val (vm, db) = createViewModel()
            vm.processIntent(BrowserIntent.TogglePortalLookup(false))
            vm.processIntent(BrowserIntent.ToggleClearSessionOnExit(false))
            for (path in listOf("CandidateLogin.aspx", "signup", "verifyotp", "home#access_token=a", "finish?SAMLResponse=a")) {
                vm.processIntent(BrowserIntent.PageLoaded("https://example.org/$path", "Private"))
            }
            val (again, _) = createViewModel(db)
            assertFalse(again.state.value.isPortalLookupEnabled)
            assertTrue(again.state.value.history.isEmpty())
            assertTrue(db.historyQueries.getAllHistory().executeAsList().isEmpty())
        }

        @Test
        fun opaqueSignInContinuationUpdatesTheTabWithoutSavingAVisit() {
            val (vm, db) = createViewModel()
            val step = "https://portal.example/finish?si=opaque"
            for (clearOnExit in listOf(true, false)) {
                vm.processIntent(BrowserIntent.ToggleClearSessionOnExit(clearOnExit))
                vm.processIntent(BrowserIntent.PageLoaded(step, "Return", isSignInContinuation = true))
                assertEquals(step, vm.state.value.currentUrl)
                assertTrue(vm.state.value.history.isEmpty())
                assertTrue(db.historyQueries.getAllHistory().executeAsList().isEmpty())
            }
            val next = "https://portal.example/news"
            vm.processIntent(BrowserIntent.PageLoaded(next, "News"))
            assertEquals(listOf(next), db.historyQueries.getAllHistory().executeAsList().map { it.url })
        }

        @Test
        fun migrateOldProviderExemptionsOnceAndRetainExplicitChoices() {
            val (_, db) = createViewModel()
            db.settingsQueries.setSetting("site_exceptions", "accounts.google.com,custom.example,okta.com")
            val (vm, _) = createViewModel(db)
            assertEquals(setOf("custom.example"), vm.state.value.siteExceptions)
            vm.processIntent(BrowserIntent.AddSiteException("okta.com"))
            val (again, _) = createViewModel(db)
            assertEquals(setOf("custom.example", "okta.com"), again.state.value.siteExceptions)
            again.processIntent(BrowserIntent.ResetDefaultSiteExceptions)
            assertTrue(createViewModel(db).first.state.value.siteExceptions.isEmpty())
        }

        @Test
        fun enableAndResetSiteExceptionsWorkAtomically() {
            val (vm, _) = createViewModel()
            vm.processIntent(BrowserIntent.AddSiteException("https://custom.login.example/auth"))
            assertTrue(vm.state.value.siteExceptions.contains("custom.login.example"))

            vm.processIntent(BrowserIntent.RemoveSiteException("accounts.google.com"))
            assertFalse(vm.state.value.siteExceptions.contains("accounts.google.com"))

            vm.processIntent(BrowserIntent.ResetDefaultSiteExceptions)
            assertEquals(DEFAULT_SITE_EXCEPTIONS, vm.state.value.siteExceptions)
        }

        @Test
        fun resetToCleanSessionWipesEphemeralTabsAndSessionStateWhileKeepingPreferences() {
            val (vm, db) = createViewModel()
            vm.processIntent(BrowserIntent.SetSearchEngine("Brave"))
            vm.processIntent(BrowserIntent.ToggleAdBlock(false))
            vm.processIntent(BrowserIntent.SaveBookmark("https://saved.example", "Saved"))

            vm.processIntent(BrowserIntent.AddTab("https://site1.example"))
            val oldTabId = vm.state.value.activeTabId
            vm.processIntent(BrowserIntent.AddTab("https://site2.example"))
            vm.processIntent(BrowserIntent.PageLoaded("https://site2.example", "Site Two"))
            vm.processIntent(BrowserIntent.UpdatePageContent("Some DOM text"))
            vm.processIntent(BrowserIntent.SetAudioPlaying(true))
            vm.processIntent(BrowserIntent.UpdateBlockedCount("site2.example", 12))
            vm.processIntent(
                BrowserIntent.AddDownload(
                    DownloadItem(id = 99L, fileName = "doc.pdf", url = "https://site2.example/doc.pdf")
                )
            )

            vm.processIntent(BrowserIntent.ResetToCleanSession)
            val after = vm.state.value
            assertEquals(1, after.tabs.size)
            assertNotEquals(oldTabId, after.activeTabId)
            assertEquals(listOf(after.activeTabId), after.tabBackStack)
            assertEquals("", after.currentUrl)
            assertEquals("New Tab", after.activePageTitle)
            assertEquals("", after.activePageContent)
            assertFalse(after.isAudioPlaying)
            assertEquals(MediaMetadataState(), after.mediaMetadata)
            assertTrue(after.blockedCountsByHost.isEmpty())
            assertTrue(after.sessionDownloads.isEmpty())

            // Persistent user settings and bookmarks remain intact across session reset
            assertEquals("Brave", after.searchEngine)
            assertFalse(after.isAdBlockEnabled)
            assertEquals(1, after.bookmarks.size)
            assertEquals(1, db.bookmarksQueries.getAllBookmarks().executeAsList().size)
        }

        @ParameterizedTest
        @EnumSource(SearchEngine::class)
        fun allSearchEnginesHaveCleanNonAiDescriptionsAndBraveIsPreserved(engine: SearchEngine) {
            val descLower = engine.description.lowercase()
            assertFalse(descLower.contains("intelligent"), "${engine.name} description should not contain 'intelligent'")
            assertFalse(descLower.contains("copilot"), "${engine.name} description should not contain 'copilot'")
            assertFalse(Regex("""\bai\b""").containsMatchIn(descLower), "${engine.name} description should not advertise AI")

            val resolved = SearchEngine.fromName(engine.id)
            assertEquals(engine, resolved)
            assertTrue(engine.buildSearchUrl("peach privacy").startsWith("https://"))
        }

        @ParameterizedTest
        @CsvSource(
            "Brave, https://search.brave.com/search?q=privacy+test",
            "Brave Search, https://search.brave.com/search?q=privacy+test",
            "Bing, https://www.bing.com/search?q=privacy+test"
        )
        fun braveAndBingSearchEnginesResolveCleanly(inputName: String, expectedUrl: String) {
            val engine = SearchEngine.fromName(inputName)
            assertEquals(expectedUrl, engine.buildSearchUrl("privacy test"))
            if (inputName.contains("Brave")) {
                assertEquals(SearchEngine.BRAVE, engine)
                assertEquals("Brave Search", engine.displayName)
            } else {
                assertEquals(SearchEngine.BING, engine)
                assertEquals("Web search by Microsoft", engine.description)
            }
        }

        @Test
        fun removedAiClassesAndRoutesDoNotExistOnClasspathOrInUiSources() {
            val removedAiClasses = listOf(
                "com.example.peachbrowser.ui.ChatDrawerKt",
                "com.example.peachbrowser.presentation.viewmodel.ChatViewModel",
                "com.example.peachbrowser.ui.screens.aisettings.AiSettingsScreenKt",
                "com.example.peachbrowser.data.remote.LlmApiService",
                "com.example.peachbrowser.AiSettingsRoute"
            )
            for (fqcn in removedAiClasses) {
                assertThrows(ClassNotFoundException::class.java) {
                    Class.forName(fqcn)
                }
            }

            val defaults = BrowserState()
            assertTrue(defaults.isClearSessionOnExitEnabled)
            assertTrue(defaults.isAdBlockEnabled)
            assertTrue(defaults.isTrackingProtectionEnabled)
            assertTrue(defaults.isFarblingEnabled)
            assertTrue(defaults.isDeAmpEnabled)

            // Verify no "Ask AI" or ChatDrawer references in commonMain UI files
            val repoRoot = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, "app/shared/src/commonMain").isDirectory }
            if (repoRoot != null) {
                val commonMainDir = File(repoRoot, "app/shared/src/commonMain")
                val ktFiles = commonMainDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
                assertTrue(ktFiles.isNotEmpty())
                for (ktFile in ktFiles) {
                    val text = ktFile.readText()
                    assertFalse(text.contains("Ask AI"), "Found 'Ask AI' in ${ktFile.name}")
                    assertFalse(text.contains("ChatDrawer"), "Found 'ChatDrawer' in ${ktFile.name}")
                    assertFalse(text.contains("ChatViewModel"), "Found 'ChatViewModel' in ${ktFile.name}")
                    assertFalse(text.contains("AiSettingsRoute"), "Found 'AiSettingsRoute' in ${ktFile.name}")
                }
            }
        }
    }

    @Nested
    @DisplayName("SessionPermissionManager Multi-Tab Isolation, Notification Aggregation & Concurrency")
    inner class SessionPermissionManagerTests {

        private var originalCallback: ((String, String, Set<SensorType>) -> Unit)? = null

        @BeforeEach
        fun setUp() {
            originalCallback = SessionPermissionManager.onSensorActiveChanged
            SessionPermissionManager.clearAllPermissions()
        }

        @AfterEach
        fun tearDown() {
            SessionPermissionManager.onSensorActiveChanged = originalCallback
            SessionPermissionManager.clearAllPermissions()
        }

        @Test
        fun multiTabAndMultiOriginGrantsAreStrictlyIsolated() {
            val tabA = "tab_A"
            val tabB = "tab_B"
            val meetOrigin = "https://meet.example"
            val portOrigin = "https://meet.example:8443"

            SessionPermissionManager.grantResources(
                tabA,
                meetOrigin,
                arrayOf("android.webkit.resource.VIDEO_CAPTURE", "android.webkit.resource.AUDIO_CAPTURE")
            )

            assertTrue(SessionPermissionManager.hasPermission(tabA, meetOrigin, SensorType.CAMERA))
            assertTrue(SessionPermissionManager.hasPermission(tabA, meetOrigin, SensorType.MICROPHONE))

            // Different port is a distinct web origin
            assertFalse(SessionPermissionManager.hasPermission(tabA, portOrigin, SensorType.CAMERA))
            assertFalse(SessionPermissionManager.hasOrigin(tabA, portOrigin))

            // Different tab with same origin does not inherit permission
            assertFalse(SessionPermissionManager.hasPermission(tabB, meetOrigin, SensorType.CAMERA))
            assertFalse(SessionPermissionManager.hasPermission(tabB, meetOrigin, SensorType.MICROPHONE))
            assertFalse(
                SessionPermissionManager.hasAllResources(
                    tabB,
                    meetOrigin,
                    arrayOf("android.webkit.resource.VIDEO_CAPTURE")
                )
            )
        }

        @Test
        fun nonSensorWebKitResourcesDoNotExposeActiveSensorsAndEmptyResourcesNeverMatch() {
            val tabId = "tab_midi"
            val origin = "https://synth.example"

            assertFalse(SessionPermissionManager.hasAllResources(tabId, origin, emptyArray()))

            SessionPermissionManager.grantResources(tabId, origin, arrayOf("android.webkit.resource.MIDI_SYSEX"))
            assertTrue(SessionPermissionManager.hasOrigin(tabId, origin))
            assertTrue(SessionPermissionManager.hasAllResources(tabId, origin, arrayOf("android.webkit.resource.MIDI_SYSEX")))
            assertFalse(SessionPermissionManager.hasAnyActiveSensors())
            assertTrue(SessionPermissionManager.getActiveOrigins().isEmpty())
            assertEquals(setOf(tabId), SessionPermissionManager.getActiveTabIds())
        }

        @Test
        fun multiTabNotificationAggregationKeepsNotificationAliveUntilLastSensorTabRevoked() {
            val events = mutableListOf<String>()
            val baseCallback = originalCallback
            SessionPermissionManager.onSensorActiveChanged = { tabId, origin, sensors ->
                // Simulate exact decision made by SessionPermissionManager's default init callback
                if (sensors.isNotEmpty()) {
                    events.add("POST:$origin:${sensors.sortedBy { it.name }}")
                } else {
                    val remaining = SessionPermissionManager.getActiveOrigins().lastOrNull()
                    if (remaining != null) {
                        events.add("REPOST:${remaining.first}:${remaining.second.sortedBy { it.name }}")
                    } else {
                        events.add("CANCEL:$tabId:$origin")
                    }
                }
                baseCallback?.invoke(tabId, origin, sensors)
            }

            SessionPermissionManager.grantPermission("tab_1", "https://cam.example", SensorType.CAMERA)
            SessionPermissionManager.grantPermission("tab_2", "https://mic.example", SensorType.MICROPHONE)

            assertTrue(SessionPermissionManager.hasAnyActiveSensors())
            assertEquals(setOf("tab_1", "tab_2"), SessionPermissionManager.getActiveTabIds())
            assertEquals(2, SessionPermissionManager.getActiveOrigins().size)

            // Revoke tab_1 while tab_2 is still active -> must REPOST tab_2, NOT cancel!
            SessionPermissionManager.clearTabPermissions("tab_1")
            assertTrue(SessionPermissionManager.hasAnyActiveSensors())
            assertEquals(setOf("tab_2"), SessionPermissionManager.getActiveTabIds())
            assertTrue(events.last().startsWith("REPOST:https://mic.example:[MICROPHONE]"))
            assertFalse(events.any { it.startsWith("CANCEL:") })

            // Revoke last active tab -> must CANCEL!
            SessionPermissionManager.clearTabPermissions("tab_2")
            assertFalse(SessionPermissionManager.hasAnyActiveSensors())
            assertTrue(SessionPermissionManager.getActiveTabIds().isEmpty())
            assertTrue(SessionPermissionManager.getActiveOrigins().isEmpty())
            assertEquals("CANCEL:tab_2:https://mic.example", events.last())
        }

        @Test
        fun revokeSitePermissionsOnlyAffectsTargetedOriginOnTab() {
            val tabId = "tab_multi_origin"
            SessionPermissionManager.grantPermission(tabId, "https://one.example", SensorType.CAMERA)
            SessionPermissionManager.grantPermission(tabId, "https://two.example", SensorType.MICROPHONE)

            SessionPermissionManager.revokeSitePermissions(tabId, "https://one.example")
            assertFalse(SessionPermissionManager.hasPermission(tabId, "https://one.example", SensorType.CAMERA))
            assertTrue(SessionPermissionManager.hasPermission(tabId, "https://two.example", SensorType.MICROPHONE))
            assertTrue(SessionPermissionManager.hasAnyActiveSensors())

            // Revoking non-existent origin or blank origin is safe
            SessionPermissionManager.revokeSitePermissions(tabId, "")
            SessionPermissionManager.revokeSitePermissions("nonexistent_tab", "https://missing.example")
            assertTrue(SessionPermissionManager.hasPermission(tabId, "https://two.example", SensorType.MICROPHONE))
        }

        @ParameterizedTest
        @ValueSource(strings = ["", "   ", "https://localhost:3000", "https://sub.meet.example:8443"])
        fun edgeCaseOriginsDoNotThrow(origin: String) {
            val tabId = "tab_edge"
            SessionPermissionManager.grantResources(
                tabId,
                origin,
                arrayOf("android.webkit.resource.AUDIO_CAPTURE")
            )
            assertTrue(SessionPermissionManager.hasPermission(tabId, origin, SensorType.MICROPHONE))
            SessionPermissionManager.clearTabPermissions(tabId)
            assertFalse(SessionPermissionManager.hasPermission(tabId, origin, SensorType.MICROPHONE))
        }

        @Test
        fun concurrentMultiThreadStressTestHasZeroCorruptionOrExceptions() {
            val threadCount = 8
            val iterations = 150
            val pool = Executors.newFixedThreadPool(threadCount)
            val startLatch = CountDownLatch(1)
            val doneLatch = CountDownLatch(threadCount)
            val errors = ConcurrentLinkedQueue<Throwable>()

            for (t in 0 until threadCount) {
                pool.submit {
                    try {
                        startLatch.await()
                        val tabId = "tab_thread_$t"
                        val origin = "https://site$t.example"
                        for (i in 0 until iterations) {
                            SessionPermissionManager.grantResources(
                                tabId,
                                origin,
                                arrayOf(
                                    "android.webkit.resource.AUDIO_CAPTURE",
                                    "android.webkit.resource.VIDEO_CAPTURE"
                                )
                            )
                            SessionPermissionManager.hasPermission(tabId, origin, SensorType.CAMERA)
                            SessionPermissionManager.hasAllResources(
                                tabId,
                                origin,
                                arrayOf("android.webkit.resource.AUDIO_CAPTURE")
                            )
                            SessionPermissionManager.getActiveOrigins()
                            SessionPermissionManager.getActiveTabIds()
                            if (i % 3 == 0) {
                                SessionPermissionManager.revokeSitePermissions(tabId, origin)
                            } else if (i % 5 == 0) {
                                SessionPermissionManager.clearTabPermissions(tabId)
                            }
                        }
                    } catch (e: Throwable) {
                        errors.add(e)
                    } finally {
                        doneLatch.countDown()
                    }
                }
            }

            startLatch.countDown()
            assertTrue(doneLatch.await(20, TimeUnit.SECONDS), "Concurrent test timed out")
            pool.shutdownNow()
            assertTrue(errors.isEmpty(), "Expected zero concurrency errors, found: ${errors.map { it.stackTraceToString() }}")

            SessionPermissionManager.clearAllPermissions()
            assertFalse(SessionPermissionManager.hasAnyActiveSensors())
            assertTrue(SessionPermissionManager.getActiveTabIds().isEmpty())
            assertTrue(SessionPermissionManager.getActiveOrigins().isEmpty())
        }
    }
}
