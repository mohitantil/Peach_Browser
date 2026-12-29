package com.example.peachbrowser.presentation.viewmodel

import com.example.peachbrowser.data.db.DriverFactory
import com.example.peachbrowser.db.PeachDatabase
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.mvi.BrowserTheme
import com.example.peachbrowser.presentation.mvi.LoginLifetime
import com.example.peachbrowser.presentation.mvi.localSuggestions
import com.example.peachbrowser.presentation.mvi.BookmarkEntry
import com.example.peachbrowser.domain.model.Tab
import com.example.peachbrowser.presentation.mvi.DownloadItem
import com.example.peachbrowser.presentation.mvi.SiteShieldConfig
import com.example.peachbrowser.presentation.mvi.SleepTimerAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class BrowserViewModelTest {

    private val activeScopes = mutableListOf<CoroutineScope>()

    private fun newScope(): CoroutineScope {
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        activeScopes.add(s)
        return s
    }

    private fun createViewModel(db: PeachDatabase = PeachDatabase(DriverFactory().createDriver())): Pair<BrowserViewModel, PeachDatabase> {
        val vm = BrowserViewModel(
            database = db,
            dbDispatcher = Dispatchers.Unconfined,
            overrideScope = newScope()
        )
        return vm to db
    }

    @Test
    fun displayPreferencesPersistButClosedPagesDoNot() {
        val (vm, db) = createViewModel()
        vm.processIntent(BrowserIntent.SetBrowserTheme(BrowserTheme.AMOLED))
        vm.processIntent(BrowserIntent.SetTextZoom(230))
        vm.processIntent(BrowserIntent.LoadUrl("https://example.org/article"))
        val original = vm.state.value.activeTabId
        vm.processIntent(BrowserIntent.SetDesktopSite(true))
        vm.processIntent(BrowserIntent.CloseCurrentTab)
        assertTrue(vm.state.value.currentUrl.isEmpty())
        val restored = createViewModel(db).first.state.value
        assertEquals(BrowserTheme.AMOLED, restored.theme)
        assertEquals(200, restored.textZoom)
        assertTrue(restored.closedTabs.isEmpty())
        vm.processIntent(BrowserIntent.ReopenClosedTab)
        assertNotEquals(original, vm.state.value.activeTabId)
        assertTrue(vm.state.value.currentTab!!.desktopSite)
        assertEquals("https://example.org/article", vm.state.value.currentUrl)
        assertTrue(vm.state.value.closedTabs.isEmpty())
    }

    @Test
    fun privateAndVerificationPagesAreExcludedFromRecovery() {
        val (vm, _) = createViewModel()
        repeat(12) {
            vm.processIntent(BrowserIntent.AddTab("https://example.org/page$it"))
            vm.processIntent(BrowserIntent.CloseCurrentTab)
        }
        assertEquals(10, vm.state.value.closedTabs.size)
        vm.processIntent(BrowserIntent.AddTab("https://example.org/login"))
        vm.processIntent(BrowserIntent.CloseCurrentTab)
        vm.processIntent(BrowserIntent.ReopenClosedTab)
        assertEquals("https://example.org/page11", vm.state.value.currentUrl)
        vm.processIntent(BrowserIntent.TogglePrivateMode(true))
        vm.processIntent(BrowserIntent.AddTab("https://example.org/private"))
        vm.processIntent(BrowserIntent.CloseCurrentTab)
        assertTrue(vm.state.value.closedTabs.isEmpty())
    }

    @Test
    fun suggestionsPreferTabsAndNeverExposePrivateOrSignInPages() {
        val url = "https://example.org/read"
        val tabs = listOf(Tab("here", url = "https://example.org/home"), Tab("other", url = url),
            Tab("auth", url = "https://example.org/login"), Tab("redirect", url = "$url/2", signInContinuation = true))
        val bookmarks = listOf(BookmarkEntry(1L, url, "Example", 0L), BookmarkEntry(2L, "$url/3", "Other", 0L))
        assertEquals(listOf(BrowserIntent.SwitchTab("other"), BrowserIntent.LoadUrl("$url/3")),
            localSuggestions("Example", tabs, "here", bookmarks, false).map { it.action })
        assertTrue(localSuggestions("Example", tabs, "here", bookmarks, true).isEmpty())
        assertTrue(localSuggestions("", tabs, "here", bookmarks, false).isEmpty())
    }

    @Test
    fun independentShieldSettingsAndExactHostLifetimePersistAndClear() {
        val (vm, db) = createViewModel()
        val host = "www.example.org"
        vm.processIntent(BrowserIntent.SetLoginLifetime(host, LoginLifetime.MANUAL))
        vm.processIntent(BrowserIntent.ToggleSiteShield(host, SiteShieldConfig(blockTrackers = false)))
        val reopened = createViewModel(db).first
        assertEquals(mapOf(host to LoginLifetime.MANUAL), reopened.state.value.loginLifetimes)
        val override = reopened.state.value.siteShieldOverrides.getValue("example.org")
        assertTrue(override.blockAds)
        assertFalse(override.blockTrackers)
        reopened.processIntent(BrowserIntent.TogglePrivateMode(true))
        reopened.processIntent(BrowserIntent.SetLoginLifetime(host, LoginLifetime.TAB))
        assertEquals(LoginLifetime.MANUAL, reopened.state.value.loginLifetimes[host])
        reopened.processIntent(BrowserIntent.ClearAllBrowsingData)
        assertTrue(createViewModel(db).first.state.value.loginLifetimes.isEmpty())
    }

    @Test
    fun backgroundOwnerSurvivesUnrelatedTabsAndIgnoresLateEvents() {
        val (vm, _) = createViewModel()
        val player = vm.state.value.activeTabId
        vm.processIntent(BrowserIntent.UpdateMediaMetadata("Audio", "Artist", "", true, player))
        vm.processIntent(BrowserIntent.AddTab("https://example.org"))
        val reader = vm.state.value.activeTabId
        vm.processIntent(BrowserIntent.SetAudioPlaying(false, reader))
        vm.processIntent(BrowserIntent.GoHome)
        assertTrue(vm.state.value.isAudioPlaying)
        assertEquals(player, vm.state.value.mediaTabId)
        vm.processIntent(BrowserIntent.SetAudioPlaying(false, player))
        assertFalse(vm.state.value.isAudioPlaying)
        assertEquals(player, vm.state.value.mediaTabId)
        vm.processIntent(BrowserIntent.SetAudioPlaying(true, player))
        vm.processIntent(BrowserIntent.CloseTab(player))
        vm.processIntent(BrowserIntent.SetAudioPlaying(true, player))
        assertFalse(vm.state.value.isAudioPlaying)
        assertEquals(null, vm.state.value.mediaTabId)
    }

    @Test
    fun newMediaOwnerIgnoresOldMetadataAndLosesResumeOnNavigation() {
        val (vm, _) = createViewModel()
        val first = vm.state.value.activeTabId
        vm.processIntent(BrowserIntent.SetAudioPlaying(true, first))
        vm.processIntent(BrowserIntent.AddTab("https://www.jiosaavn.com"))
        val second = vm.state.value.activeTabId
        vm.processIntent(BrowserIntent.UpdateMediaMetadata("New", "Artist", "", true, second))
        vm.processIntent(BrowserIntent.UpdateMediaMetadata("Old", "", "", false, first))
        assertEquals("New", vm.state.value.mediaMetadata.title)
        assertEquals(second, vm.state.value.mediaTabId)
        vm.processIntent(BrowserIntent.UpdateMediaMetadata("", "", "", false, second))
        assertFalse(vm.state.value.isAudioPlaying)
        assertEquals(null, vm.state.value.mediaTabId)
    }

    @Test
    fun focusModePersistsIndependentlyOfBlocking() {
        val (vm, db) = createViewModel()
        val before = vm.state.value
        assertFalse(before.isFocusMode)
        vm.processIntent(BrowserIntent.ToggleFocusMode(true))
        assertEquals(before.copy(isFocusMode = true), vm.state.value)
        val restored = createViewModel(db).first
        assertTrue(restored.state.value.isFocusMode)
        assertTrue(restored.state.value.isAdBlockEnabled)
    }

    @Test
    fun playbackControlsFollowThePlayingTabAcrossNavigation() {
        val (vm, _) = createViewModel()
        val player = vm.state.value.activeTabId
        vm.processIntent(BrowserIntent.UpdateMediaMetadata("Track", "Artist", "", true, player))
        vm.processIntent(BrowserIntent.AddTab("example.org"))
        val reader = vm.state.value.activeTabId
        vm.processIntent(BrowserIntent.SetAudioPlaying(false, reader))
        vm.processIntent(BrowserIntent.GoHome)
        assertEquals(player, vm.state.value.mediaTabId)
        assertTrue(vm.state.value.isAudioPlaying)
        vm.processIntent(BrowserIntent.CloseTab(player))
        vm.processIntent(BrowserIntent.SetAudioPlaying(true, player))
        assertFalse(vm.state.value.isAudioPlaying)
        assertEquals(null, vm.state.value.mediaTabId)
    }

    @Test
    fun privateModeResetsTabsAndNeverPromotesPrivateRecords() {
        val (vm, db) = createViewModel()
        vm.processIntent(BrowserIntent.AddTab("https://ordinary.example"))
        vm.processIntent(BrowserIntent.TogglePrivateMode(true))
        assertEquals(1, vm.state.value.tabs.size)
        assertEquals("", vm.state.value.currentUrl)
        vm.processIntent(BrowserIntent.PageLoaded("https://secret.example", "Private"))
        vm.processIntent(BrowserIntent.AddDownload(DownloadItem(12L, "note.txt", "https://secret.example")))
        vm.processIntent(BrowserIntent.TogglePrivateMode(false))
        assertEquals("", vm.state.value.currentUrl)
        assertTrue(vm.state.value.sessionDownloads.isEmpty())
        assertTrue(vm.state.value.downloads.isEmpty())
        assertTrue(db.historyQueries.getAllHistory().executeAsList().isEmpty())
    }

    @AfterTest
    fun tearDown() {
        activeScopes.forEach { it.cancel() }
        activeScopes.clear()
    }

    @Test
    fun homeRestoresBookmarksNewestFirstAndReflectsChangesWithoutOpeningTheManager() {
        val db = PeachDatabase(DriverFactory().createDriver())
        db.bookmarksQueries.insertBookmark("https://one.example", "One", 20)
        db.bookmarksQueries.insertBookmark("https://two.example", "Two", 20)
        db.bookmarksQueries.insertBookmark("https://old.example", "Old", 10)

        val (vm, _) = createViewModel(db)
        assertEquals(listOf("Two", "One", "Old"), vm.state.value.bookmarks.map { it.title })
        vm.processIntent(BrowserIntent.SaveBookmark("https://old.example", "Updated"))
        assertEquals(listOf("Updated", "Two", "One"), vm.state.value.bookmarks.map { it.title })

        val newest = vm.state.value.bookmarks.first()
        vm.processIntent(BrowserIntent.LoadUrl(newest.url))
        assertEquals(newest.url, vm.state.value.currentUrl)
        vm.processIntent(BrowserIntent.GoHome)
        vm.processIntent(BrowserIntent.DeleteBookmark(newest.id))
        assertEquals(listOf("Two", "One"), vm.state.value.bookmarks.map { it.title })
        assertEquals(vm.state.value.bookmarks, createViewModel(db).first.state.value.bookmarks)
    }

    @Test
    fun testBookmarksDeduplicateRejectUnsafeAndToggle() {
        val (vm, _) = createViewModel()

        vm.processIntent(BrowserIntent.SaveBookmark("javascript:alert(1)", "Bad"))
        assertTrue(vm.state.value.bookmarks.isEmpty())

        vm.processIntent(BrowserIntent.SaveBookmark("example.com", "Example 1"))
        assertEquals(1, vm.state.value.bookmarks.size)
        assertEquals("https://example.com", vm.state.value.bookmarks.first().url)

        vm.processIntent(BrowserIntent.SaveBookmark("https://example.com", "Example Updated"))
        assertEquals(1, vm.state.value.bookmarks.size)
        assertEquals("Example Updated", vm.state.value.bookmarks.first().title)

        vm.processIntent(BrowserIntent.ToggleBookmark("https://example.com", "Example Updated"))
        assertTrue(vm.state.value.bookmarks.isEmpty())
    }

    @Test
    fun defaultSessionLeavesNoHistoryOrDownloadRecordsOnDisk() {
        val (vm, db) = createViewModel()
        vm.processIntent(BrowserIntent.PageLoaded("https://reader.example", "Read"))
        vm.processIntent(BrowserIntent.AddDownload(DownloadItem(5, "note.txt", "https://reader.example/note")))
        vm.processIntent(BrowserIntent.LoadHistory)
        assertEquals(1, vm.state.value.history.size)
        assertEquals(1, vm.state.value.sessionDownloads.size)
        assertTrue(db.historyQueries.getAllHistory().executeAsList().isEmpty())
        assertTrue(createViewModel(db).first.state.value.downloads.isEmpty())
        vm.resetToCleanSession()
        assertTrue(vm.state.value.history.isEmpty())
        assertTrue(vm.state.value.sessionDownloads.isEmpty())
        assertTrue(vm.state.value.currentUrl.isEmpty())
    }

    @Test
    fun expiredDownloadRecordsAreRemovedFromStorageOnStartup() {
        val (_, db) = createViewModel()
        val expired = DownloadItem(2, "expired.txt", "https://example.org/old", timestamp = 1)
        db.settingsQueries.setSetting("all_time_downloads",
            Json.encodeToString(listOf(expired)))
        val (reopened, _) = createViewModel(db)
        assertTrue(reopened.state.value.downloads.isEmpty())
        assertEquals("[]", db.settingsQueries.getSetting("all_time_downloads").executeAsOne())
    }

    @Test
    fun deletingATemporaryVisitAlsoDeletesTheSavedCopy() {
        val (vm, db) = createViewModel()
        val url = "https://reader.example/one"
        val other = "https://reader.example/two"
        vm.processIntent(BrowserIntent.ToggleClearSessionOnExit(false))
        vm.processIntent(BrowserIntent.PageLoaded(url, "Saved"))
        vm.processIntent(BrowserIntent.PageLoaded(other, "Keep"))
        vm.processIntent(BrowserIntent.ToggleClearSessionOnExit(true))
        vm.processIntent(BrowserIntent.PageLoaded(url, "Temporary"))
        val temporary = vm.state.value.history.single { it.url == url }
        assertTrue(temporary.id < 0)
        vm.processIntent(BrowserIntent.DeleteHistoryItem(temporary.id))
        vm.processIntent(BrowserIntent.LoadHistory)
        assertEquals(listOf(other), vm.state.value.history.map { it.url })
        assertEquals(listOf(other), createViewModel(db).first.state.value.history.map { it.url })
    }

    @Test
    fun failedDeviceDeletionRetainsBothDownloadRecords() {
        val (vm, db) = createViewModel()
        vm.processIntent(BrowserIntent.ToggleClearSessionOnExit(false))
        vm.processIntent(BrowserIntent.AddDownload(DownloadItem(41L, "f.txt", "https://a.example/f", isCompleted = true)))
        // The JVM has no device download manager, so the platform cannot confirm removal.
        vm.processIntent(BrowserIntent.RemoveDownloadItem(41L, deleteFromStorage = true))
        assertTrue(vm.state.value.downloadRemovalFailed)
        assertEquals(41L, vm.state.value.sessionDownloads.single().id)
        assertEquals(41L, createViewModel(db).first.state.value.downloads.single().id)
        vm.processIntent(BrowserIntent.DismissDownloadRemovalError)
        assertFalse(vm.state.value.downloadRemovalFailed)
        vm.processIntent(BrowserIntent.RemoveDownloadItem(41L))
        assertTrue(vm.state.value.sessionDownloads.isEmpty())
        assertTrue(createViewModel(db).first.state.value.downloads.isEmpty())
    }

    @Test
    fun closingOnTimerLeavesACleanLandingTabWhenTheProcessContinues() {
        val (vm, _) = createViewModel()
        vm.processIntent(BrowserIntent.AddTab("https://music.example/playing"))
        vm.processIntent(BrowserIntent.SetAudioPlaying(true))
        val oldTab = vm.state.value.activeTabId
        vm.processIntent(BrowserIntent.StartSleepTimer(5, SleepTimerAction.CLOSE_APP))
        var exitCalled = false
        vm.triggerSleepTimerExpiration(SleepTimerAction.CLOSE_APP) {
            exitCalled = true
            val state = vm.state.value
            assertNotEquals(oldTab, state.tabs.single().id)
            assertEquals("", state.currentUrl)
            assertFalse(state.sleepTimer.isActive)
            assertFalse(state.isAudioPlaying)
            assertEquals(null, state.mediaTabId)
        }
        assertTrue(exitCalled)
    }

    @Test
    fun testHistoryDeduplicatesAndRespectsPrivateMode() {
        val (vm, _) = createViewModel()
        vm.processIntent(BrowserIntent.ToggleClearSessionOnExit(false))

        vm.processIntent(BrowserIntent.PageLoaded("https://example.org", "Example"))
        vm.processIntent(BrowserIntent.PageLoaded("https://other.org", "Other"))
        vm.processIntent(BrowserIntent.PageLoaded("https://example.org", "Example Revisited"))
        assertEquals(2, vm.state.value.history.size)
        assertEquals("https://example.org", vm.state.value.history.first().url)
        assertEquals("Example Revisited", vm.state.value.history.first().title)

        vm.processIntent(BrowserIntent.TogglePrivateMode(true))
        vm.processIntent(BrowserIntent.PageLoaded("https://secret.org", "Secret"))
        assertEquals(2, vm.state.value.history.size)
        assertFalse(vm.state.value.history.any { it.url == "https://secret.org" })

        vm.processIntent(BrowserIntent.ClearHistory)
        assertTrue(vm.state.value.history.isEmpty())
    }

    @Test
    fun testTabIdsUniqueAndClearAllBrowsingDataResetsState() {
        val (vm, _) = createViewModel()

        vm.processIntent(BrowserIntent.AddTab("https://one.example"))
        val firstId = vm.state.value.activeTabId
        vm.processIntent(BrowserIntent.AddTab("https://two.example"))
        val secondId = vm.state.value.activeTabId
        assertNotEquals(firstId, secondId)

        vm.processIntent(
            BrowserIntent.ToggleSiteShield(
                "one.example",
                SiteShieldConfig(shieldsUp = false, blockCookies = false)
            )
        )
        vm.processIntent(BrowserIntent.UpdateBlockedCount("one.example", 7))
        vm.processIntent(BrowserIntent.SetAudioPlaying(true))
        vm.processIntent(BrowserIntent.PageLoaded("https://two.example", "Two"))

        vm.processIntent(BrowserIntent.ClearAllBrowsingData)
        val after = vm.state.value
        assertEquals(1, after.tabs.size)
        assertEquals("", after.currentUrl)
        assertEquals("New Tab", after.activePageTitle)
        assertFalse(after.isAudioPlaying)
        assertTrue(after.siteShieldOverrides.isEmpty())
        assertTrue(after.blockedCountsByHost.isEmpty())
        assertTrue(after.history.isEmpty())
    }

    @Test
    fun testQuickLinksPersistAcrossReload() {
        val (vm1, db) = createViewModel()
        vm1.processIntent(BrowserIntent.AddQuickLink("Docs", "kotlinlang.org"))
        assertTrue(vm1.state.value.quickLinks.any { it.url == "https://kotlinlang.org" })

        val (vm2, _) = createViewModel(db)
        assertTrue(vm2.state.value.quickLinks.any { it.url == "https://kotlinlang.org" })

        vm2.processIntent(BrowserIntent.RemoveQuickLink("https://kotlinlang.org"))
        val (vm3, _) = createViewModel(db)
        assertFalse(vm3.state.value.quickLinks.any { it.url == "https://kotlinlang.org" })
    }

    @Test
    fun testExtendSleepTimerPreservesSeconds() {
        val (vm, _) = createViewModel()
        vm.processIntent(BrowserIntent.StartSleepTimer(1, SleepTimerAction.PAUSE_PLAYBACK))
        val targetBefore = vm.state.value.sleepTimer.targetEndTimeMillis
        vm.processIntent(BrowserIntent.ExtendSleepTimer(5))
        val targetAfter = vm.state.value.sleepTimer.targetEndTimeMillis
        assertEquals(5L * 60L * 1000L, targetAfter - targetBefore)
        vm.processIntent(BrowserIntent.CancelSleepTimer)
        assertFalse(vm.state.value.sleepTimer.isActive)
    }

    @Test
    fun testPrivateModeDownloadNotPersistedToAllTime() {
        val (vm, _) = createViewModel()
        vm.processIntent(BrowserIntent.TogglePrivateMode(true))
        vm.processIntent(
            BrowserIntent.AddDownload(
                DownloadItem(id = 42L, fileName = "private.pdf", url = "https://example.com/private.pdf")
            )
        )
        assertEquals(1, vm.state.value.sessionDownloads.size)
        assertTrue(vm.state.value.downloads.isEmpty())
    }

    @Test
    fun testClearSiteShieldOverrideRestoresDefault() {
        val (vm, _) = createViewModel()
        vm.processIntent(
            BrowserIntent.ToggleSiteShield(
                "https://www.example.com/login",
                SiteShieldConfig(shieldsUp = false, blockCookies = false)
            )
        )
        assertTrue(vm.state.value.siteShieldOverrides.containsKey("example.com"))
        vm.processIntent(BrowserIntent.ClearSiteShieldOverride("example.com"))
        assertFalse(vm.state.value.siteShieldOverrides.containsKey("example.com"))
    }

    @Test
    fun subdomainCanEnableShieldsWithoutChangingItsParent() {
        val (vm, db) = createViewModel()
        val parent = "example.org"
        val child = "news.$parent"
        val disabled = SiteShieldConfig(shieldsUp = false)
        vm.processIntent(BrowserIntent.ToggleSiteShield(parent, disabled))
        vm.processIntent(BrowserIntent.EnableSiteShields(child))
        assertTrue(vm.state.value.siteShieldOverrides.getValue(child).shieldsUp)
        vm.processIntent(BrowserIntent.ToggleSiteShield(child, disabled))
        vm.processIntent(BrowserIntent.EnableSiteShields(child))
        val reopened = createViewModel(db).first
        assertTrue(reopened.state.value.siteShieldOverrides.getValue(child).shieldsUp)
        assertEquals(disabled, reopened.state.value.siteShieldOverrides.getValue(parent))
        reopened.processIntent(BrowserIntent.LoadUrl("https://$child/page?utm_source=feed"))
        assertEquals("https://$child/page", reopened.state.value.currentUrl)
        reopened.processIntent(BrowserIntent.LoadUrl("https://other.$parent/page?utm_source=feed"))
        assertEquals("https://other.$parent/page?utm_source=feed", reopened.state.value.currentUrl)
    }

    @Test
    fun testEnableSiteShieldsClearsExceptionAndDisabledOverrideAtomically() {
        val (vm, db) = createViewModel()
        vm.processIntent(BrowserIntent.AddSiteException("https://www.example.com/login"))
        vm.processIntent(
            BrowserIntent.ToggleSiteShield(
                "https://www.example.com/settings",
                SiteShieldConfig(shieldsUp = false, blockTrackersAndAds = false, blockCookies = false)
            )
        )
        assertTrue(vm.state.value.siteExceptions.contains("example.com"))
        assertEquals(false, vm.state.value.siteShieldOverrides["example.com"]?.shieldsUp)

        val reloadsBefore = vm.state.value.shouldReloadTrigger
        vm.processIntent(BrowserIntent.EnableSiteShields("https://www.example.com/"))

        assertFalse(vm.state.value.siteExceptions.contains("example.com"))
        assertFalse(vm.state.value.siteShieldOverrides.containsKey("example.com"))
        assertEquals(reloadsBefore + 1, vm.state.value.shouldReloadTrigger)

        val (reloadedVm, _) = createViewModel(db)
        assertFalse(reloadedVm.state.value.siteExceptions.contains("example.com"))
        assertFalse(reloadedVm.state.value.siteShieldOverrides.containsKey("example.com"))

        // Calling again when neither exception nor disabled override exists should not trigger a reload.
        vm.processIntent(BrowserIntent.EnableSiteShields("example.com"))
        vm.processIntent(BrowserIntent.EnableSiteShields("   "))
        assertEquals(reloadsBefore + 1, vm.state.value.shouldReloadTrigger)
    }

    @Test
    fun testEnableSiteShieldsWhenGlobalDefaultsOffForcesSiteShieldsUp() {
        val (vm, _) = createViewModel()
        vm.processIntent(BrowserIntent.ToggleAdBlock(false))
        vm.processIntent(BrowserIntent.ToggleTrackingProtection(false))
        vm.processIntent(BrowserIntent.ToggleFarbling(false))

        // Case 1: exception + disabled override
        vm.processIntent(BrowserIntent.AddSiteException("alpha.example"))
        vm.processIntent(
            BrowserIntent.ToggleSiteShield(
                "alpha.example",
                SiteShieldConfig(shieldsUp = false, blockTrackersAndAds = true, blockCookies = false)
            )
        )
        val reloadsBeforeAlpha = vm.state.value.shouldReloadTrigger
        vm.processIntent(BrowserIntent.EnableSiteShields("alpha.example"))
        assertFalse(vm.state.value.siteExceptions.contains("alpha.example"))
        assertEquals(true, vm.state.value.siteShieldOverrides["alpha.example"]?.shieldsUp)
        assertEquals(false, vm.state.value.siteShieldOverrides["alpha.example"]?.blockCookies)
        assertEquals(reloadsBeforeAlpha + 1, vm.state.value.shouldReloadTrigger)

        // Case 2: exception only (no prior override)
        vm.processIntent(BrowserIntent.AddSiteException("beta.example"))
        val reloadsBeforeBeta = vm.state.value.shouldReloadTrigger
        vm.processIntent(BrowserIntent.EnableSiteShields("beta.example"))
        assertFalse(vm.state.value.siteExceptions.contains("beta.example"))
        val betaOverride = vm.state.value.siteShieldOverrides["beta.example"]
        assertEquals(true, betaOverride?.shieldsUp)
        assertEquals(true, betaOverride?.blockTrackersAndAds)
        assertEquals(false, betaOverride?.blockFingerprinting)
        assertEquals(true, betaOverride?.blockCookies)
        assertEquals(reloadsBeforeBeta + 1, vm.state.value.shouldReloadTrigger)

        // Case 3: exception + disabled override with all filter flags false
        vm.processIntent(BrowserIntent.AddSiteException("delta.example"))
        vm.processIntent(
            BrowserIntent.ToggleSiteShield(
                "delta.example",
                SiteShieldConfig(
                    shieldsUp = false,
                    blockTrackersAndAds = false,
                    blockScripts = false,
                    blockFingerprinting = false,
                    blockCookies = false
                )
            )
        )
        val reloadsBeforeDelta = vm.state.value.shouldReloadTrigger
        vm.processIntent(BrowserIntent.EnableSiteShields("delta.example"))
        assertFalse(vm.state.value.siteExceptions.contains("delta.example"))
        val deltaOverride = vm.state.value.siteShieldOverrides["delta.example"]
        assertEquals(true, deltaOverride?.shieldsUp)
        assertEquals(true, deltaOverride?.blockTrackersAndAds)
        assertEquals(false, deltaOverride?.blockFingerprinting)
        assertEquals(true, deltaOverride?.blockCookies)
        assertEquals(reloadsBeforeDelta + 1, vm.state.value.shouldReloadTrigger)

        // Case 4: exception + disabled override with blockTrackersAndAds false but another filter true
        vm.processIntent(BrowserIntent.AddSiteException("epsilon.example"))
        vm.processIntent(
            BrowserIntent.ToggleSiteShield(
                "epsilon.example",
                SiteShieldConfig(
                    shieldsUp = false,
                    blockTrackersAndAds = false,
                    blockScripts = false,
                    blockFingerprinting = true,
                    blockCookies = false
                )
            )
        )
        val reloadsBeforeEpsilon = vm.state.value.shouldReloadTrigger
        vm.processIntent(BrowserIntent.EnableSiteShields("epsilon.example"))
        assertFalse(vm.state.value.siteExceptions.contains("epsilon.example"))
        val epsilonOverride = vm.state.value.siteShieldOverrides["epsilon.example"]
        assertEquals(true, epsilonOverride?.shieldsUp)
        assertEquals(true, epsilonOverride?.blockTrackersAndAds)
        assertEquals(true, epsilonOverride?.blockFingerprinting)
        assertEquals(false, epsilonOverride?.blockCookies)
        assertEquals(reloadsBeforeEpsilon + 1, vm.state.value.shouldReloadTrigger)
    }

    @Test
    fun testLoadUrlUsesMostSpecificShieldOverride() {
        val (vm, _) = createViewModel()
        vm.processIntent(BrowserIntent.ToggleTrackingProtection(true))
        // Insert parent disabled override FIRST so naive .find() would wrongly match it.
        vm.processIntent(
            BrowserIntent.ToggleSiteShield(
                "example.com",
                SiteShieldConfig(shieldsUp = false, blockTrackersAndAds = false, blockCookies = false)
            )
        )
        vm.processIntent(
            BrowserIntent.ToggleSiteShield(
                "sub.example.com",
                SiteShieldConfig(shieldsUp = true, blockTrackersAndAds = true, blockCookies = true)
            )
        )

        vm.processIntent(BrowserIntent.LoadUrl("https://sub.example.com/page?utm_source=tracker&id=1"))
        assertEquals("https://sub.example.com/page?id=1", vm.state.value.currentUrl)

        vm.processIntent(BrowserIntent.LoadUrl("https://other.example.com/page?utm_source=tracker&id=1"))
        assertEquals("https://other.example.com/page?utm_source=tracker&id=1", vm.state.value.currentUrl)
    }

    @Test
    fun testLegacyUnnormalizedOverrideKeysAreNormalizedOnLoad() {
        val db = PeachDatabase(DriverFactory().createDriver())
        db.settingsQueries.setSetting("site_exceptions", "WWW.Legacy.EXAMPLE.")
        db.settingsQueries.setSetting(
            "site_shield_overrides",
            """{"WWW.Legacy.EXAMPLE.":{"shieldsUp":false,"blockTrackersAndAds":false,"blockScripts":false,"blockFingerprinting":false,"blockCookies":false}}"""
        )

        val (vm, _) = createViewModel(db)
        assertTrue(vm.state.value.siteExceptions.contains("legacy.example"))
        assertTrue(vm.state.value.siteShieldOverrides.containsKey("legacy.example"))
        assertFalse(vm.state.value.siteShieldOverrides.containsKey("WWW.Legacy.EXAMPLE."))

        val reloadsBefore = vm.state.value.shouldReloadTrigger
        vm.processIntent(BrowserIntent.EnableSiteShields("https://www.legacy.example/home"))
        assertFalse(vm.state.value.siteExceptions.contains("legacy.example"))
        assertFalse(vm.state.value.siteShieldOverrides.containsKey("legacy.example"))
        assertEquals(reloadsBefore + 1, vm.state.value.shouldReloadTrigger)
    }

    @Test
    fun testEnableSiteShieldsPreservesEnabledOverride() {
        val (vm, _) = createViewModel()
        val enabledOverride = SiteShieldConfig(shieldsUp = true, blockScripts = true, blockCookies = false)
        vm.processIntent(BrowserIntent.AddSiteException("gamma.example"))
        vm.processIntent(BrowserIntent.ToggleSiteShield("gamma.example", enabledOverride))

        val reloadsBefore = vm.state.value.shouldReloadTrigger
        vm.processIntent(BrowserIntent.EnableSiteShields("gamma.example"))

        assertFalse(vm.state.value.siteExceptions.contains("gamma.example"))
        assertEquals(enabledOverride, vm.state.value.siteShieldOverrides["gamma.example"])
        assertEquals(reloadsBefore + 1, vm.state.value.shouldReloadTrigger)
    }

    @Test
    fun testAddTabRejectsExecutableAndLocalSchemes() {
        val (vm, _) = createViewModel()
        val initialCount = vm.state.value.tabs.size

        vm.processIntent(BrowserIntent.AddTab("javascript:alert(1)"))
        vm.processIntent(BrowserIntent.AddTab("data:text/html,<script>alert(1)</script>"))
        vm.processIntent(BrowserIntent.AddTab("vb\tscript:msgbox(1)"))
        assertEquals(initialCount, vm.state.value.tabs.size)

        vm.processIntent(BrowserIntent.AddTab("file:///sdcard/index.html"))
        assertEquals(initialCount, vm.state.value.tabs.size)
        assertEquals("", vm.state.value.currentUrl)

        vm.processIntent(BrowserIntent.LoadUrl("CONTENT://com.android.providers.downloads/document/1"))
        assertEquals("", vm.state.value.currentUrl)

        vm.processIntent(BrowserIntent.LoadUrl("java\nscript:alert(1)"))
        assertEquals("", vm.state.value.currentUrl)

        vm.processIntent(BrowserIntent.AddTab("example.com"))
        assertEquals("https://example.com", vm.state.value.currentUrl)

        vm.processIntent(BrowserIntent.LoadUrl("about:blank"))
        assertEquals("about:blank", vm.state.value.currentUrl)
    }

    @Test
    fun testExternalLinkRouterRejectsUnsafeIncomingUri() {
        val (vm, _) = createViewModel()
        com.example.peachbrowser.util.ExternalLinkRouter.handleIncomingUrl("data:text/html,hi", vm)
        assertEquals("", vm.state.value.currentUrl)
        assertEquals(1, vm.state.value.tabs.size)

        com.example.peachbrowser.util.ExternalLinkRouter.handleIncomingUrl("content://docs/page.html", vm)
        assertEquals("", vm.state.value.currentUrl)
        val router = com.example.peachbrowser.util.ExternalLinkRouter
        listOf("file:///sdcard/a", "intent://abc", "https://a@b.com", "https:///page", "https://host:0").forEach {
            router.handleIncomingUrl(it, vm)
            assertEquals("", vm.state.value.currentUrl)
        }
        router.handleIncomingUrl("http://news.example/story?utm_source=x&id=1", vm)
        assertEquals("https://news.example/story?id=1", vm.state.value.currentUrl)
        vm.processIntent(BrowserIntent.ToggleTrackingProtection(false))
        router.handleIncomingUrl("https://news.example/story?utm_source=y", vm)
        assertEquals("https://news.example/story?utm_source=y", vm.state.value.currentUrl)
    }
}
