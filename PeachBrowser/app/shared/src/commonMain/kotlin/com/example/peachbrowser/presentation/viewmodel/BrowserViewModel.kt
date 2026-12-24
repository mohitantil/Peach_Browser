package com.example.peachbrowser.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.peachbrowser.currentTimeMillis
import com.example.peachbrowser.db.PeachDatabase
import com.example.peachbrowser.domain.model.Tab
import com.example.peachbrowser.presentation.mvi.BookmarkEntry
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.mvi.BrowserState
import com.example.peachbrowser.presentation.mvi.DEFAULT_SITE_EXCEPTIONS
import com.example.peachbrowser.presentation.mvi.DownloadItem
import com.example.peachbrowser.presentation.mvi.HistoryEntry
import com.example.peachbrowser.presentation.mvi.MediaMetadataState
import com.example.peachbrowser.presentation.mvi.QuickLink
import com.example.peachbrowser.presentation.mvi.SiteShieldConfig
import com.example.peachbrowser.presentation.mvi.SleepTimerAction
import com.example.peachbrowser.presentation.mvi.SleepTimerState
import com.example.peachbrowser.presentation.mvi.THIRTY_DAYS_MILLIS
import com.example.peachbrowser.util.ExternalLinkRouter
import com.example.peachbrowser.util.SearchEngine
import com.example.peachbrowser.util.UrlSanitizer
import com.example.peachbrowser.util.clearBrowserSession
import com.example.peachbrowser.util.deleteDownloadedFileFromStorage
import com.example.peachbrowser.util.exitBrowserApp
import com.example.peachbrowser.util.shredSiteData
import com.example.peachbrowser.util.stopPlatformMediaService
import com.example.peachbrowser.util.syncDownloadsWithStorage
import com.example.peachbrowser.webview.clearAllTabWebViews
import com.example.peachbrowser.webview.releaseTabWebView
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class BrowserViewModel(
    private val database: PeachDatabase? = null,
    private val dbDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val overrideScope: CoroutineScope? = null
) : ViewModel() {

    private val scope: CoroutineScope
        get() = overrideScope ?: viewModelScope

    private val _state = MutableStateFlow(BrowserState())
    val state: StateFlow<BrowserState> = _state.asStateFlow()

    private var sleepTimerJob: Job? = null
    private var downloadsSyncJob: Job? = null
    private var tabIdCounter: Long = 1L
    var onPausePlaybackAction: (() -> Unit)? = null

    init {
        ExternalLinkRouter.activeViewModel = this
        loadPersistedSettings()
        refreshBookmarks()
        refreshHistory()
        startRealTimeDownloadsSync()
    }

    private fun nextTabId(): String {
        tabIdCounter += 1L
        return "tab_${currentTimeMillis()}_$tabIdCounter"
    }

    private fun normalizeDomain(raw: String): String = UrlSanitizer.extractHost(raw)

    /**
     * Normalizes user-entered URLs for bookmarks/navigation and rejects executable schemes.
     */
    private fun normalizeSafeUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank() || UrlSanitizer.isUnsafeScheme(trimmed)) {
            return null
        }
        return if (UrlSanitizer.hasExplicitSafeScheme(trimmed)) trimmed else "https://$trimmed"
    }

    private fun pruneOlderThan30Days(items: List<DownloadItem>, nowMillis: Long = currentTimeMillis()): List<DownloadItem> {
        val cutoff = nowMillis - THIRTY_DAYS_MILLIS
        return items.filter { it.timestamp >= cutoff }
    }

    private fun loadPersistedSettings() {
        try {
            val settingsList = database?.settingsQueries?.getAllSettings()?.executeAsList() ?: emptyList()
            var bgPlay = _state.value.isBackgroundPlayEnabled
            var adBlock = _state.value.isAdBlockEnabled
            var privateMode = _state.value.isPrivateMode
            var clearSession = _state.value.isClearSessionOnExitEnabled
            var trackingProtection = _state.value.isTrackingProtectionEnabled
            var farbling = _state.value.isFarblingEnabled
            var deAmp = _state.value.isDeAmpEnabled
            var searchEngine = _state.value.searchEngine
            var siteExceptions = _state.value.siteExceptions
            var siteShieldOverrides = _state.value.siteShieldOverrides
            var allTimeDownloads = _state.value.downloads
            var quickLinks = _state.value.quickLinks

            for (setting in settingsList) {
                when (setting.key) {
                    "background_play_enabled" -> bgPlay = setting.setting_value.toBooleanStrictOrNull() ?: bgPlay
                    "ad_block_enabled" -> adBlock = setting.setting_value.toBooleanStrictOrNull() ?: adBlock
                    "private_mode" -> privateMode = setting.setting_value.toBooleanStrictOrNull() ?: privateMode
                    "clear_session_on_exit" -> clearSession = setting.setting_value.toBooleanStrictOrNull() ?: clearSession
                    "tracking_protection_enabled" -> trackingProtection = setting.setting_value.toBooleanStrictOrNull() ?: trackingProtection
                    "farbling_enabled" -> farbling = setting.setting_value.toBooleanStrictOrNull() ?: farbling
                    "deamp_enabled" -> deAmp = setting.setting_value.toBooleanStrictOrNull() ?: deAmp
                    "search_engine" -> searchEngine = setting.setting_value
                    "site_exceptions" -> {
                        siteExceptions = setting.setting_value
                            .split(",")
                            .map { normalizeDomain(it) }
                            .filter { it.isNotBlank() }
                            .toSet()
                    }
                    "site_shield_overrides" -> {
                        try {
                            val decoded: Map<String, SiteShieldConfig> = Json.decodeFromString(setting.setting_value)
                            siteShieldOverrides = buildMap {
                                for ((rawKey, config) in decoded) {
                                    val cleanKey = normalizeDomain(rawKey)
                                    if (cleanKey.isNotBlank()) put(cleanKey, config)
                                }
                            }
                        } catch (_: Exception) {}
                    }
                    "quick_links" -> {
                        try {
                            quickLinks = Json.decodeFromString(setting.setting_value)
                        } catch (_: Exception) {}
                    }
                    "all_time_downloads" -> {
                        try {
                            val decoded = Json.decodeFromString<List<DownloadItem>>(setting.setting_value)
                            allTimeDownloads = pruneOlderThan30Days(decoded)
                        } catch (_: Exception) {}
                    }
                }
            }

            _state.value = _state.value.copy(
                isBackgroundPlayEnabled = bgPlay,
                isAdBlockEnabled = adBlock,
                isPrivateMode = privateMode,
                isClearSessionOnExitEnabled = clearSession,
                isTrackingProtectionEnabled = trackingProtection,
                isFarblingEnabled = farbling,
                isDeAmpEnabled = deAmp,
                searchEngine = searchEngine,
                siteExceptions = siteExceptions,
                siteShieldOverrides = siteShieldOverrides,
                quickLinks = quickLinks,
                downloads = allTimeDownloads
            )

            if (allTimeDownloads.isNotEmpty()) {
                scope.launch {
                    performDownloadsStorageSync()
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun refreshBookmarks() {
        val db = database ?: return
        scope.launch(dbDispatcher) {
            try {
                val list = db.bookmarksQueries.getAllBookmarks().executeAsList().map {
                    BookmarkEntry(id = it.id, url = it.url, title = it.title, createdAt = it.createdAt)
                }
                _state.update { it.copy(bookmarks = list) }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun refreshHistory() {
        val db = database ?: return
        scope.launch(dbDispatcher) {
            try {
                val list = db.historyQueries.getAllHistory().executeAsList().map {
                    HistoryEntry(id = it.id, url = it.url, title = it.title, visitedAt = it.visitedAt)
                }
                _state.update { it.copy(history = list) }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun startRealTimeDownloadsSync() {
        downloadsSyncJob?.cancel()
        downloadsSyncJob = scope.launch {
            while (true) {
                val hasActiveDownloads = _state.value.sessionDownloads.any { !it.isCompleted && !it.isFailed } ||
                        _state.value.downloads.any { !it.isCompleted && !it.isFailed }
                if (hasActiveDownloads) {
                    performDownloadsStorageSync()
                    delay(1000L)
                } else {
                    delay(5000L)
                }
            }
        }
    }

    private suspend fun performDownloadsStorageSync() {
        val currentSession = _state.value.sessionDownloads
        val currentAllTime = _state.value.downloads
        if (currentSession.isEmpty() && currentAllTime.isEmpty()) return

        val now = currentTimeMillis()
        val (syncedSession, syncedAllTime) = withContext(dbDispatcher) {
            val prunedSession = pruneOlderThan30Days(currentSession, now)
            val prunedAll = pruneOlderThan30Days(currentAllTime, now)
            Pair(
                syncDownloadsWithStorage(prunedSession),
                syncDownloadsWithStorage(prunedAll)
            )
        }

        if (syncedSession != currentSession || syncedAllTime != currentAllTime) {
            _state.update {
                it.copy(
                    sessionDownloads = syncedSession,
                    downloads = syncedAllTime
                )
            }
            if (syncedAllTime != currentAllTime) {
                persistAllTimeDownloads(syncedAllTime)
            }
        }
    }

    private fun persistAllTimeDownloads(list: List<DownloadItem>) {
        try {
            persistSetting("all_time_downloads", Json.encodeToString(list))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun resetToCleanSession() {
        val now = currentTimeMillis()
        val defaultTab = Tab(
            id = nextTabId(),
            title = "New Tab",
            url = "",
            initialUrl = "",
            createdAt = now,
            lastAccessedAt = now
        )
        clearAllTabWebViews()
        clearBrowserSession()
        _state.value = _state.value.copy(
            tabs = listOf(defaultTab),
            activeTabId = defaultTab.id,
            tabBackStack = listOf(defaultTab.id),
            activePageTitle = "New Tab",
            activePageContent = "",
            isAudioPlaying = false,
            mediaTabId = null,
            mediaMetadata = MediaMetadataState(),
            blockedCountsByHost = emptyMap(),
            sessionDownloads = emptyList()
        )
    }

    private fun persistSetting(key: String, value: String) {
        scope.launch(dbDispatcher) {
            try {
                database?.settingsQueries?.setSetting(key, value)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun processIntent(intent: BrowserIntent) {
        when (intent) {
            is BrowserIntent.LoadUrl -> {
                var url = intent.url.trim()
                if (url.isNotBlank()) {
                    if (UrlSanitizer.isUnsafeScheme(url)) return
                    val lower = url.lowercase()
                    val isLocalOrScheme = lower.startsWith("file://") ||
                            lower.startsWith("content://") ||
                            lower.startsWith("about:")

                    if (!UrlSanitizer.hasExplicitSafeScheme(url)) {
                        url = "https://$url"
                    }
                    if (!isLocalOrScheme) {
                        val host = normalizeDomain(url)
                        val isException = _state.value.siteExceptions.any { host == it || host.endsWith(".$it") }
                        val siteOverride = _state.value.siteShieldOverrides.entries
                            .filter { host == it.key || host.endsWith(".${it.key}") }
                            .maxByOrNull { it.key.length }
                            ?.value
                        val shieldsUpForSite = !isException && (siteOverride?.shieldsUp ?: _state.value.isAdBlockEnabled)
                        if (_state.value.isDeAmpEnabled && shieldsUpForSite) {
                            url = UrlSanitizer.deAmp(url)
                        }
                        if (_state.value.isTrackingProtectionEnabled && shieldsUpForSite) {
                            url = UrlSanitizer.stripTrackingParams(url)
                        }
                    }
                    updateCurrentTab { tab ->
                        tab.copy(
                            url = url,
                            initialUrl = if (tab.url.isBlank()) url else tab.initialUrl,
                            lastAccessedAt = currentTimeMillis()
                        )
                    }
                }
            }
            is BrowserIntent.SearchQuery -> {
                val engine = SearchEngine.fromName(_state.value.searchEngine)
                var searchUrl = engine.buildSearchUrl(intent.query)
                if (_state.value.isTrackingProtectionEnabled) {
                    searchUrl = UrlSanitizer.stripTrackingParams(searchUrl)
                }
                updateCurrentTab { tab ->
                    tab.copy(
                        url = searchUrl,
                        initialUrl = if (tab.url.isBlank()) searchUrl else tab.initialUrl,
                        lastAccessedAt = currentTimeMillis()
                    )
                }
            }
            is BrowserIntent.UrlChanged -> {
                updateCurrentTab { tab ->
                    tab.copy(url = intent.url, lastAccessedAt = currentTimeMillis())
                }
            }
            is BrowserIntent.PageLoaded -> {
                val url = intent.url
                val title = intent.title.ifBlank { url }
                _state.value = _state.value.copy(
                    activePageTitle = title
                )
                updateCurrentTab { tab ->
                    tab.copy(url = url, title = title, lastAccessedAt = currentTimeMillis())
                }
                if (!_state.value.isPrivateMode && url.isNotBlank() && !url.startsWith("about:")) {
                    val db = database
                    if (db != null) {
                        scope.launch(dbDispatcher) {
                            try {
                                db.historyQueries.deleteHistoryByUrl(url)
                                db.historyQueries.insertHistory(
                                    url = url,
                                    title = title,
                                    visitedAt = currentTimeMillis()
                                )
                                db.historyQueries.trimHistory()
                                val list = db.historyQueries.getAllHistory().executeAsList().map {
                                    HistoryEntry(id = it.id, url = it.url, title = it.title, visitedAt = it.visitedAt)
                                }
                                _state.update { it.copy(history = list) }
                            } catch (e: Exception) {
                                e.printStackTrace()
                            }
                        }
                    }
                }
            }
            is BrowserIntent.UpdateTabNavState -> {
                val currentState = _state.value
                val updatedTabs = currentState.tabs.map {
                    if (it.id == intent.tabId) {
                        it.copy(
                            canGoBack = intent.canGoBack,
                            canGoForward = intent.canGoForward,
                            url = if (intent.url.isNotBlank()) intent.url else it.url,
                            title = if (intent.title.isNotBlank()) intent.title else it.title
                        )
                    } else it
                }
                val activeTab = updatedTabs.find { it.id == currentState.activeTabId }
                val newTitle = activeTab?.title ?: currentState.activePageTitle
                if (updatedTabs != currentState.tabs || newTitle != currentState.activePageTitle) {
                    _state.value = currentState.copy(
                        tabs = updatedTabs,
                        activePageTitle = newTitle
                    )
                }
            }
            is BrowserIntent.UpdatePageContent -> {
                _state.value = _state.value.copy(activePageContent = intent.content)
            }
            is BrowserIntent.GoHome -> {
                val stopMedia = _state.value.mediaTabId == _state.value.activeTabId
                releaseTabWebView(_state.value.activeTabId)
                if (stopMedia) stopPlatformMediaService()
                updateCurrentTab { tab ->
                    tab.copy(url = "", title = "New Tab", canGoBack = false, canGoForward = false)
                }
                _state.value = _state.value.copy(
                    activePageTitle = "New Tab",
                    isAudioPlaying = !stopMedia && _state.value.isAudioPlaying,
                    mediaTabId = if (stopMedia) null else _state.value.mediaTabId,
                    mediaMetadata = if (stopMedia) MediaMetadataState() else _state.value.mediaMetadata
                )
            }
            is BrowserIntent.ResetToCleanSession -> {
                resetToCleanSession()
            }
            is BrowserIntent.AddTab -> {
                val rawUrl = intent.url.trim()
                val safeInitialUrl = if (rawUrl.isBlank()) {
                    ""
                } else if (UrlSanitizer.isUnsafeScheme(rawUrl)) {
                    return
                } else if (UrlSanitizer.hasExplicitSafeScheme(rawUrl)) {
                    rawUrl
                } else {
                    "https://$rawUrl"
                }
                val now = currentTimeMillis()
                val newId = nextTabId()
                val initialTitle = if (safeInitialUrl.isNotBlank()) safeInitialUrl else "New Tab"
                val newTab = Tab(
                    id = newId,
                    title = initialTitle,
                    url = safeInitialUrl,
                    initialUrl = safeInitialUrl,
                    createdAt = now,
                    lastAccessedAt = now
                )
                val updatedBackStack = _state.value.tabBackStack.filter { it != newId } + newId
                _state.value = _state.value.copy(
                    tabs = _state.value.tabs + newTab,
                    activeTabId = newTab.id,
                    tabBackStack = updatedBackStack,
                    activePageTitle = initialTitle
                )
            }
            is BrowserIntent.SwitchTab -> {
                val targetTab = _state.value.tabs.find { it.id == intent.tabId }
                if (targetTab != null) {
                    val updatedBackStack = _state.value.tabBackStack.filter { it != intent.tabId } + intent.tabId
                    val updatedTabs = _state.value.tabs.map {
                        if (it.id == intent.tabId) it.copy(lastAccessedAt = currentTimeMillis()) else it
                    }
                    _state.value = _state.value.copy(
                        tabs = updatedTabs,
                        activeTabId = intent.tabId,
                        tabBackStack = updatedBackStack,
                        activePageTitle = targetTab.title
                    )
                }
            }
            is BrowserIntent.PopTab -> {
                if (_state.value.tabBackStack.size > 1) {
                    val currentTabId = _state.value.activeTabId
                    val remainingBackStack = _state.value.tabBackStack.filter { it != currentTabId }
                    val previousTabId = remainingBackStack.last()
                    val targetTab = _state.value.tabs.find { it.id == previousTabId }
                    if (targetTab != null) {
                        _state.value = _state.value.copy(
                            activeTabId = previousTabId,
                            tabBackStack = remainingBackStack,
                            activePageTitle = targetTab.title
                        )
                    }
                }
            }
            is BrowserIntent.CloseCurrentTab -> {
                processIntent(BrowserIntent.CloseTab(_state.value.activeTabId))
            }
            is BrowserIntent.CloseTab -> {
                val isClosingActive = _state.value.activeTabId == intent.tabId
                val closingMedia = _state.value.mediaTabId == intent.tabId
                if (closingMedia) {
                    stopPlatformMediaService()
                }
                releaseTabWebView(intent.tabId)
                val remainingTabs = _state.value.tabs.filter { it.id != intent.tabId }
                val remainingBackStack = _state.value.tabBackStack.filter { it != intent.tabId }

                if (remainingTabs.isNotEmpty()) {
                    val nextActiveId = if (isClosingActive) {
                        remainingBackStack.lastOrNull() ?: remainingTabs.last().id
                    } else {
                        _state.value.activeTabId
                    }
                    val finalBackStack = if (remainingBackStack.isNotEmpty()) remainingBackStack else listOf(nextActiveId)
                    val nextActiveTab = remainingTabs.find { it.id == nextActiveId }
                    _state.value = _state.value.copy(
                        tabs = remainingTabs,
                        activeTabId = nextActiveId,
                        tabBackStack = finalBackStack,
                        activePageTitle = nextActiveTab?.title ?: "New Tab",
                        isAudioPlaying = !closingMedia && _state.value.isAudioPlaying,
                        mediaTabId = if (closingMedia) null else _state.value.mediaTabId,
                        mediaMetadata = if (closingMedia) MediaMetadataState() else _state.value.mediaMetadata
                    )
                } else {
                    val now = currentTimeMillis()
                    val defaultTab = Tab(
                        id = nextTabId(),
                        title = "New Tab",
                        url = "",
                        initialUrl = "",
                        createdAt = now,
                        lastAccessedAt = now
                    )
                    _state.value = _state.value.copy(
                        tabs = listOf(defaultTab),
                        activeTabId = defaultTab.id,
                        tabBackStack = listOf(defaultTab.id),
                        activePageTitle = "New Tab",
                        isAudioPlaying = false,
                        mediaTabId = null,
                        mediaMetadata = MediaMetadataState()
                    )
                }
            }
            is BrowserIntent.ToggleBackgroundPlay -> {
                if (_state.value.isBackgroundPlayEnabled != intent.enabled) {
                    _state.value = _state.value.copy(
                        isBackgroundPlayEnabled = intent.enabled,
                        shouldReloadTrigger = _state.value.shouldReloadTrigger + 1
                    )
                    persistSetting("background_play_enabled", intent.enabled.toString())
                    if (!intent.enabled) {
                        stopPlatformMediaService()
                    }
                }
            }
            is BrowserIntent.ToggleAdBlock -> {
                if (_state.value.isAdBlockEnabled != intent.enabled) {
                    _state.value = _state.value.copy(
                        isAdBlockEnabled = intent.enabled,
                        shouldReloadTrigger = _state.value.shouldReloadTrigger + 1
                    )
                    persistSetting("ad_block_enabled", intent.enabled.toString())
                }
            }
            is BrowserIntent.TogglePrivateMode -> {
                if (_state.value.isPrivateMode != intent.enabled) {
                    _state.value = _state.value.copy(
                        isPrivateMode = intent.enabled,
                        shouldReloadTrigger = _state.value.shouldReloadTrigger + 1
                    )
                    persistSetting("private_mode", intent.enabled.toString())
                }
            }
            is BrowserIntent.ToggleClearSessionOnExit -> {
                if (_state.value.isClearSessionOnExitEnabled != intent.enabled) {
                    _state.value = _state.value.copy(isClearSessionOnExitEnabled = intent.enabled)
                    persistSetting("clear_session_on_exit", intent.enabled.toString())
                }
            }
            is BrowserIntent.ToggleTrackingProtection -> {
                if (_state.value.isTrackingProtectionEnabled != intent.enabled) {
                    val currentUrl = _state.value.currentUrl
                    val sanitizedUrl = if (intent.enabled && currentUrl.isNotBlank()) {
                        UrlSanitizer.stripTrackingParams(currentUrl)
                    } else {
                        currentUrl
                    }
                    updateCurrentTab { tab ->
                        if (sanitizedUrl.isNotBlank()) tab.copy(url = sanitizedUrl) else tab
                    }
                    _state.value = _state.value.copy(
                        isTrackingProtectionEnabled = intent.enabled,
                        shouldReloadTrigger = _state.value.shouldReloadTrigger + 1
                    )
                    persistSetting("tracking_protection_enabled", intent.enabled.toString())
                }
            }
            is BrowserIntent.ToggleFarbling -> {
                if (_state.value.isFarblingEnabled != intent.enabled) {
                    _state.value = _state.value.copy(
                        isFarblingEnabled = intent.enabled,
                        shouldReloadTrigger = _state.value.shouldReloadTrigger + 1
                    )
                    persistSetting("farbling_enabled", intent.enabled.toString())
                }
            }
            is BrowserIntent.ToggleDeAmp -> {
                if (_state.value.isDeAmpEnabled != intent.enabled) {
                    val currentUrl = _state.value.currentUrl
                    val deAmpedUrl = if (intent.enabled && currentUrl.isNotBlank()) {
                        UrlSanitizer.deAmp(currentUrl)
                    } else {
                        currentUrl
                    }
                    updateCurrentTab { tab ->
                        if (deAmpedUrl.isNotBlank()) tab.copy(url = deAmpedUrl) else tab
                    }
                    _state.value = _state.value.copy(
                        isDeAmpEnabled = intent.enabled,
                        shouldReloadTrigger = _state.value.shouldReloadTrigger + 1
                    )
                    persistSetting("deamp_enabled", intent.enabled.toString())
                }
            }
            is BrowserIntent.ReloadActiveTab -> {
                _state.value = _state.value.copy(
                    shouldReloadTrigger = _state.value.shouldReloadTrigger + 1
                )
            }
            is BrowserIntent.ToggleSiteShield -> {
                val cleanHost = normalizeDomain(intent.host)
                if (cleanHost.isNotBlank()) {
                    val existing = _state.value.siteShieldOverrides[cleanHost]
                    if (existing != intent.config) {
                        val updatedOverrides = _state.value.siteShieldOverrides.toMutableMap()
                        updatedOverrides[cleanHost] = intent.config
                        _state.value = _state.value.copy(
                            siteShieldOverrides = updatedOverrides,
                            shouldReloadTrigger = _state.value.shouldReloadTrigger + 1
                        )
                        try {
                            persistSetting("site_shield_overrides", Json.encodeToString(updatedOverrides))
                        } catch (_: Exception) {}
                    }
                }
            }
            is BrowserIntent.ClearSiteShieldOverride -> {
                val cleanHost = normalizeDomain(intent.host)
                if (_state.value.siteShieldOverrides.containsKey(cleanHost)) {
                    val updatedOverrides = _state.value.siteShieldOverrides - cleanHost
                    _state.value = _state.value.copy(
                        siteShieldOverrides = updatedOverrides,
                        shouldReloadTrigger = _state.value.shouldReloadTrigger + 1
                    )
                    try {
                        persistSetting("site_shield_overrides", Json.encodeToString(updatedOverrides))
                    } catch (_: Exception) {}
                }
            }
            is BrowserIntent.UpdateBlockedCount -> {
                val cleanHost = normalizeDomain(intent.host)
                if (cleanHost.isNotBlank() && _state.value.blockedCountsByHost[cleanHost] != intent.count) {
                    val updated = _state.value.blockedCountsByHost.toMutableMap()
                    updated[cleanHost] = intent.count
                    _state.value = _state.value.copy(blockedCountsByHost = updated)
                }
            }
            is BrowserIntent.AddSiteException -> {
                val cleanHost = normalizeDomain(intent.host)
                if (cleanHost.isNotBlank() && !_state.value.siteExceptions.contains(cleanHost)) {
                    val updated = _state.value.siteExceptions + cleanHost
                    _state.value = _state.value.copy(
                        siteExceptions = updated,
                        shouldReloadTrigger = _state.value.shouldReloadTrigger + 1
                    )
                    persistSetting("site_exceptions", updated.joinToString(","))
                }
            }
            is BrowserIntent.RemoveSiteException -> {
                val cleanHost = normalizeDomain(intent.host)
                if (_state.value.siteExceptions.contains(cleanHost)) {
                    val updated = _state.value.siteExceptions - cleanHost
                    _state.value = _state.value.copy(
                        siteExceptions = updated,
                        shouldReloadTrigger = _state.value.shouldReloadTrigger + 1
                    )
                    persistSetting("site_exceptions", updated.joinToString(","))
                }
            }
            is BrowserIntent.EnableSiteShields -> {
                val cleanHost = normalizeDomain(intent.host)
                if (cleanHost.isNotBlank()) {
                    val currentState = _state.value
                    val updatedExceptions = if (currentState.siteExceptions.contains(cleanHost)) {
                        currentState.siteExceptions - cleanHost
                    } else {
                        currentState.siteExceptions
                    }
                    val existingOverride = currentState.siteShieldOverrides[cleanHost]
                    val globalShieldsDefaultOn = currentState.isAdBlockEnabled
                    val updatedOverrides = when {
                        existingOverride != null && !existingOverride.shieldsUp -> {
                            if (globalShieldsDefaultOn) {
                                currentState.siteShieldOverrides - cleanHost
                            } else {
                                val allFiltersDisabled = !existingOverride.blockTrackersAndAds &&
                                    !existingOverride.blockScripts &&
                                    !existingOverride.blockFingerprinting &&
                                    !existingOverride.blockCookies
                                val restoredOverride = if (allFiltersDisabled) {
                                    existingOverride.copy(
                                        shieldsUp = true,
                                        blockTrackersAndAds = true,
                                        blockFingerprinting = currentState.isFarblingEnabled,
                                        blockCookies = true
                                    )
                                } else {
                                    existingOverride.copy(
                                        shieldsUp = true,
                                        blockTrackersAndAds = true
                                    )
                                }
                                currentState.siteShieldOverrides + (cleanHost to restoredOverride)
                            }
                        }
                        existingOverride == null && !globalShieldsDefaultOn -> {
                            currentState.siteShieldOverrides + (
                                cleanHost to SiteShieldConfig(
                                    shieldsUp = true,
                                    blockTrackersAndAds = true,
                                    blockScripts = false,
                                    blockFingerprinting = currentState.isFarblingEnabled,
                                    blockCookies = true
                                )
                            )
                        }
                        else -> currentState.siteShieldOverrides
                    }
                    val exceptionsChanged = updatedExceptions != currentState.siteExceptions
                    val overridesChanged = updatedOverrides != currentState.siteShieldOverrides
                    if (exceptionsChanged || overridesChanged) {
                        _state.value = currentState.copy(
                            siteExceptions = updatedExceptions,
                            siteShieldOverrides = updatedOverrides,
                            shouldReloadTrigger = currentState.shouldReloadTrigger + 1
                        )
                        if (exceptionsChanged) {
                            persistSetting("site_exceptions", updatedExceptions.joinToString(","))
                        }
                        if (overridesChanged) {
                            try {
                                persistSetting("site_shield_overrides", Json.encodeToString(updatedOverrides))
                            } catch (_: Exception) {}
                        }
                    }
                }
            }
            is BrowserIntent.ResetDefaultSiteExceptions -> {
                _state.value = _state.value.copy(
                    siteExceptions = DEFAULT_SITE_EXCEPTIONS,
                    shouldReloadTrigger = _state.value.shouldReloadTrigger + 1
                )
                persistSetting("site_exceptions", DEFAULT_SITE_EXCEPTIONS.joinToString(","))
            }
            is BrowserIntent.ShredSiteData -> {
                shredSiteData(intent.host)
                val cleanHost = normalizeDomain(intent.host)
                _state.value = _state.value.copy(
                    blockedCountsByHost = _state.value.blockedCountsByHost - cleanHost,
                    shouldReloadTrigger = _state.value.shouldReloadTrigger + 1
                )
            }
            is BrowserIntent.SetSearchEngine -> {
                _state.value = _state.value.copy(searchEngine = intent.engine)
                persistSetting("search_engine", intent.engine)
            }
            is BrowserIntent.ClearAllBrowsingData -> {
                stopPlatformMediaService()
                resetToCleanSession()
                _state.update {
                    it.copy(
                        siteShieldOverrides = emptyMap(),
                        history = emptyList()
                    )
                }
                persistSetting("site_shield_overrides", "{}")
                scope.launch(dbDispatcher) {
                    try {
                        database?.historyQueries?.clearAllHistory()
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }
            is BrowserIntent.AddQuickLink -> {
                val safeUrl = normalizeSafeUrl(intent.url) ?: return
                val link = QuickLink(title = intent.title.trim().ifBlank { safeUrl }, url = safeUrl)
                val updatedLinks = _state.value.quickLinks.filter { it.url != safeUrl } + link
                _state.value = _state.value.copy(quickLinks = updatedLinks)
                try {
                    persistSetting("quick_links", Json.encodeToString(updatedLinks))
                } catch (_: Exception) {}
            }
            is BrowserIntent.RemoveQuickLink -> {
                val updatedLinks = _state.value.quickLinks.filter { it.url != intent.url }
                _state.value = _state.value.copy(quickLinks = updatedLinks)
                try {
                    persistSetting("quick_links", Json.encodeToString(updatedLinks))
                } catch (_: Exception) {}
            }
            is BrowserIntent.LoadBookmarks -> refreshBookmarks()
            is BrowserIntent.SaveBookmark -> {
                val safeUrl = normalizeSafeUrl(intent.url) ?: return
                val safeTitle = intent.title.trim().ifBlank { safeUrl }
                val db = database ?: return
                scope.launch(dbDispatcher) {
                    try {
                        val existing = db.bookmarksQueries.getBookmarkByUrl(safeUrl).executeAsOneOrNull()
                        if (existing != null) {
                            db.bookmarksQueries.updateBookmark(
                                title = safeTitle,
                                createdAt = currentTimeMillis(),
                                id = existing.id
                            )
                        } else {
                            db.bookmarksQueries.insertBookmark(
                                url = safeUrl,
                                title = safeTitle,
                                createdAt = currentTimeMillis()
                            )
                        }
                        val list = db.bookmarksQueries.getAllBookmarks().executeAsList().map {
                            BookmarkEntry(id = it.id, url = it.url, title = it.title, createdAt = it.createdAt)
                        }
                        _state.update { it.copy(bookmarks = list) }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }
            is BrowserIntent.ToggleBookmark -> {
                val safeUrl = normalizeSafeUrl(intent.url) ?: return
                val existing = _state.value.bookmarks.find { it.url == safeUrl }
                if (existing != null) {
                    processIntent(BrowserIntent.DeleteBookmark(existing.id))
                } else {
                    processIntent(BrowserIntent.SaveBookmark(safeUrl, intent.title))
                }
            }
            is BrowserIntent.DeleteBookmark -> {
                val db = database ?: return
                scope.launch(dbDispatcher) {
                    try {
                        db.bookmarksQueries.deleteBookmark(intent.id)
                        val list = db.bookmarksQueries.getAllBookmarks().executeAsList().map {
                            BookmarkEntry(id = it.id, url = it.url, title = it.title, createdAt = it.createdAt)
                        }
                        _state.update { it.copy(bookmarks = list) }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }
            is BrowserIntent.LoadHistory -> refreshHistory()
            is BrowserIntent.DeleteHistoryItem -> {
                val db = database ?: return
                scope.launch(dbDispatcher) {
                    try {
                        db.historyQueries.deleteHistoryById(intent.id)
                        val list = db.historyQueries.getAllHistory().executeAsList().map {
                            HistoryEntry(id = it.id, url = it.url, title = it.title, visitedAt = it.visitedAt)
                        }
                        _state.update { it.copy(history = list) }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }
            is BrowserIntent.ClearHistory -> {
                val db = database ?: return
                _state.value = _state.value.copy(history = emptyList())
                scope.launch(dbDispatcher) {
                    try {
                        db.historyQueries.clearAllHistory()
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }
            is BrowserIntent.SetAudioPlaying -> {
                val id = intent.tabId ?: _state.value.activeTabId
                if (_state.value.tabs.none { it.id == id } || (!intent.isPlaying && _state.value.mediaTabId != id)) return
                if (_state.value.isAudioPlaying != intent.isPlaying || id != _state.value.mediaTabId) {
                    _state.value = _state.value.copy(
                        isAudioPlaying = intent.isPlaying,
                        mediaTabId = id,
                        mediaMetadata = _state.value.mediaMetadata.copy(isPlaying = intent.isPlaying)
                    )
                }
            }
            is BrowserIntent.UpdateMediaMetadata -> {
                val id = intent.tabId ?: _state.value.activeTabId
                val tab = _state.value.tabs.find { it.id == id } ?: return
                if (!intent.isPlaying && _state.value.mediaTabId != id) return
                if (!intent.isPlaying && intent.title.isBlank() && intent.artist.isBlank()) {
                    _state.update { it.copy(mediaTabId = null, isAudioPlaying = false, mediaMetadata = MediaMetadataState()) }
                    return
                }
                val cleanTitle = intent.title.ifBlank { tab.title.ifBlank { "Peach Browser" } }
                val cleanArtist = intent.artist.ifBlank { normalizeDomain(tab.url) }
                val updatedMeta = MediaMetadataState(
                    title = cleanTitle,
                    artist = cleanArtist,
                    artworkUrl = intent.artworkUrl,
                    isPlaying = intent.isPlaying
                )
                if (_state.value.mediaTabId != id || _state.value.mediaMetadata != updatedMeta || _state.value.isAudioPlaying != intent.isPlaying) {
                    _state.value = _state.value.copy(
                        mediaTabId = id,
                        mediaMetadata = updatedMeta,
                        isAudioPlaying = intent.isPlaying
                    )
                }
            }
            is BrowserIntent.StartSleepTimer -> {
                startSleepTimer(intent.durationMinutes, intent.action)
            }
            is BrowserIntent.CancelSleepTimer -> {
                sleepTimerJob?.cancel()
                sleepTimerJob = null
                _state.value = _state.value.copy(sleepTimer = SleepTimerState())
            }
            is BrowserIntent.ExtendSleepTimer -> {
                val current = _state.value.sleepTimer
                if (current.isActive) {
                    val addSec = intent.additionalMinutes * 60
                    val newTarget = current.targetEndTimeMillis + (addSec * 1000L)
                    val newTotal = current.totalSeconds + addSec
                    startSleepTimerInternal(newTarget, newTotal, current.action)
                }
            }
            is BrowserIntent.UpdateSleepTimerRemaining -> {
                _state.value = _state.value.copy(
                    sleepTimer = _state.value.sleepTimer.copy(remainingSeconds = intent.remainingSeconds)
                )
            }
            is BrowserIntent.AddDownload -> {
                val now = currentTimeMillis()
                val stampedItem = if (intent.item.timestamp > 0L) intent.item else intent.item.copy(timestamp = now)
                val updatedSession = listOf(stampedItem) + _state.value.sessionDownloads.filter { it.id != stampedItem.id }
                if (_state.value.isPrivateMode) {
                    _state.value = _state.value.copy(sessionDownloads = updatedSession)
                } else {
                    val updatedAllTime = pruneOlderThan30Days(
                        listOf(stampedItem) + _state.value.downloads.filter { it.id != stampedItem.id },
                        now
                    )
                    _state.value = _state.value.copy(
                        sessionDownloads = updatedSession,
                        downloads = updatedAllTime
                    )
                    persistAllTimeDownloads(updatedAllTime)
                }
            }
            is BrowserIntent.UpdateDownloadProgress -> {
                val updateFn: (DownloadItem) -> DownloadItem = {
                    if (it.id == intent.id) {
                        it.copy(
                            progress = intent.progress,
                            isCompleted = intent.isCompleted,
                            localUri = intent.localUri ?: it.localUri
                        )
                    } else it
                }
                val updatedSession = _state.value.sessionDownloads.map(updateFn)
                val updatedAllTime = _state.value.downloads.map(updateFn)
                _state.value = _state.value.copy(
                    sessionDownloads = updatedSession,
                    downloads = updatedAllTime
                )
                if (intent.isCompleted && !_state.value.isPrivateMode) {
                    persistAllTimeDownloads(updatedAllTime)
                }
            }
            is BrowserIntent.RemoveDownloadItem -> {
                val target = _state.value.downloads.find { it.id == intent.id }
                    ?: _state.value.sessionDownloads.find { it.id == intent.id }
                if (intent.deleteFromStorage && target != null) {
                    deleteDownloadedFileFromStorage(target)
                }
                val updatedSession = _state.value.sessionDownloads.filter { it.id != intent.id }
                val updatedAllTime = _state.value.downloads.filter { it.id != intent.id }
                _state.value = _state.value.copy(
                    sessionDownloads = updatedSession,
                    downloads = updatedAllTime
                )
                persistAllTimeDownloads(updatedAllTime)
            }
            is BrowserIntent.ClearSessionDownloads -> {
                _state.value = _state.value.copy(sessionDownloads = emptyList())
            }
            is BrowserIntent.SyncDownloadsWithStorage -> {
                scope.launch {
                    performDownloadsStorageSync()
                }
            }
        }
    }

    private fun startSleepTimer(durationMinutes: Int, action: SleepTimerAction) {
        val totalSeconds = durationMinutes * 60
        val targetEndTime = currentTimeMillis() + (totalSeconds * 1000L)
        startSleepTimerInternal(targetEndTime, totalSeconds, action)
    }

    private fun startSleepTimerInternal(targetEndTimeMillis: Long, totalSeconds: Int, action: SleepTimerAction) {
        sleepTimerJob?.cancel()
        val initialRemaining = ((targetEndTimeMillis - currentTimeMillis()) / 1000L).coerceAtLeast(0L).toInt()
        _state.value = _state.value.copy(
            sleepTimer = SleepTimerState(
                isActive = true,
                remainingSeconds = initialRemaining,
                totalSeconds = totalSeconds,
                targetEndTimeMillis = targetEndTimeMillis,
                action = action
            )
        )

        sleepTimerJob = scope.launch {
            while (true) {
                delay(1000L)
                val now = currentTimeMillis()
                val diffSeconds = ((targetEndTimeMillis - now) / 1000L).coerceAtLeast(0L).toInt()
                _state.value = _state.value.copy(
                    sleepTimer = _state.value.sleepTimer.copy(remainingSeconds = diffSeconds)
                )
                if (diffSeconds <= 0) {
                    triggerSleepTimerExpiration(action)
                    break
                }
            }
        }
    }

    private fun triggerSleepTimerExpiration(action: SleepTimerAction) {
        _state.value = _state.value.copy(sleepTimer = SleepTimerState())
        when (action) {
            SleepTimerAction.PAUSE_PLAYBACK -> {
                _state.value = _state.value.copy(isAudioPlaying = false)
                onPausePlaybackAction?.invoke()
                stopPlatformMediaService()
            }
            SleepTimerAction.CLOSE_TAB -> {
                processIntent(BrowserIntent.CloseCurrentTab)
            }
            SleepTimerAction.CLOSE_APP -> {
                exitBrowserApp()
            }
        }
    }

    private fun updateCurrentTab(update: (Tab) -> Tab) {
        val currentState = _state.value
        val updatedTabs = currentState.tabs.map {
            if (it.id == currentState.activeTabId) update(it) else it
        }
        _state.value = currentState.copy(tabs = updatedTabs)
    }
}
