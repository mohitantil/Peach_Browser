package com.example.peachbrowser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.viewmodel.BrowserViewModel
import com.example.peachbrowser.ui.CommonBackHandler
import com.example.peachbrowser.presentation.mvi.addressIntent
import com.example.peachbrowser.ui.FindBar
import com.example.peachbrowser.ui.LandingPage
import com.example.peachbrowser.ui.MenuOverlay
import com.example.peachbrowser.ui.ShieldSheet
import com.example.peachbrowser.ui.SiteShieldButton
import com.example.peachbrowser.ui.LocalMatches
import com.example.peachbrowser.ui.SleepTimerSheet
import com.example.peachbrowser.ui.screens.bookmarks.BookmarksScreen
import com.example.peachbrowser.ui.screens.downloads.DownloadsScreen
import com.example.peachbrowser.ui.screens.history.HistoryScreen
import com.example.peachbrowser.ui.screens.settings.SettingsScreen
import com.example.peachbrowser.ui.screens.tabs.TabsListScreen
import com.example.peachbrowser.ui.theme.PeachColors
import com.example.peachbrowser.ui.theme.PeachTheme
import com.example.peachbrowser.util.UrlSanitizer
import com.example.peachbrowser.util.ExamPortalWarning
import com.example.peachbrowser.util.PortalLookup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.peachbrowser.util.rememberShareLauncher
import com.example.peachbrowser.webview.PeachWebView
import com.example.peachbrowser.webview.rememberPeachWebViewController
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject
import kotlin.math.roundToInt

@Serializable
object BrowserHomeRoute

@Serializable
object TabsListRoute

@Serializable
object SettingsRoute

@Serializable
object HistoryRoute

@Serializable
object BookmarksRoute

@Serializable
object DownloadsRoute

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(onExit: (() -> Unit)? = null, portalLookup: PortalLookup? = null) {
    val browserViewModel = koinInject<BrowserViewModel>()
    val browserState by browserViewModel.state.collectAsState()
    PeachTheme(browserState.theme) {

        val webViewController = rememberPeachWebViewController()
        val shareLauncher = rememberShareLauncher()
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current

        val navController = rememberNavController()
        fun openBookmarks() {
            browserViewModel.processIntent(BrowserIntent.LoadBookmarks)
            navController.navigate(BookmarksRoute) { launchSingleTop = true }
        }

        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentDestination = navBackStackEntry?.destination
        val isSubScreenOpen = currentDestination?.route != null && !currentDestination.route!!.contains("BrowserHomeRoute")

        val activeTab = browserState.currentTab
        val isLandingPage = (activeTab == null || activeTab.url.isBlank()) && !isSubScreenOpen
        val isCurrentTabOnWeb = activeTab != null && activeTab.url.isNotBlank() && !isSubScreenOpen
        val canGoBackInWebView = webViewController.canGoBack
        val isKeyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0

        var addressText by remember { mutableStateOf("") }
        var isAddressBarFocused by remember { mutableStateOf(false) }
        val menuSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val sleepTimerSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val shieldSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var pendingPrivateMode by remember { mutableStateOf<Boolean?>(null) }
        var showMenuSheet by remember { mutableStateOf(false) }
        var showSleepTimerSheet by remember { mutableStateOf(false) }
        var showShieldSheet by remember { mutableStateOf(false) }

        val currentDisplayUrl = webViewController.currentUrl.ifBlank { browserState.currentUrl }
        val addressWarning = remember(currentDisplayUrl) { ExamPortalWarning.assess(currentDisplayUrl) }
        val topic = addressWarning?.lookupTopic(
            browserState.isPortalLookupEnabled && isCurrentTabOnWeb && !isSubScreenOpen &&
                !webViewController.isLoading && currentDisplayUrl == browserState.currentUrl,
            browserState.isPrivateMode
        )
        var corroborated by remember(topic) { mutableStateOf(false) }
        LaunchedEffect(topic) {
            if (topic != null && portalLookup != null) {
                corroborated = withContext(Dispatchers.Default) { portalLookup.corroborates(topic) }
            }
        }
        val finder = webViewController.pageFinder
        var finding by remember(browserState.activeTabId, currentDisplayUrl, isCurrentTabOnWeb, finder) {
            mutableStateOf(false)
        }
        val activeHost = remember(currentDisplayUrl) {
            UrlSanitizer.extractHost(currentDisplayUrl)
        }
        val isCurrentHostException = remember(browserState.siteExceptions, activeHost) {
            activeHost.isNotBlank() && browserState.siteExceptions.any { activeHost == it || activeHost.endsWith(".$it") }
        }

        fun pickMatch(intent: BrowserIntent) {
            focusManager.clearFocus()
            if (intent is BrowserIntent.SwitchTab) webViewController.reset()
            browserViewModel.processIntent(intent)
            if (isCurrentTabOnWeb && intent is BrowserIntent.LoadUrl) {
                webViewController.loadUrl(browserViewModel.state.value.currentUrl)
            }
        }

        val reopen: (() -> Unit)? = if (browserState.closedTabs.isEmpty()) null else ({
            focusManager.clearFocus()
            webViewController.reset()
            browserViewModel.processIntent(BrowserIntent.ReopenClosedTab)
            if (isSubScreenOpen) navController.popBackStack(BrowserHomeRoute, false)
            Unit
        })

        DisposableEffect(webViewController) {
            browserViewModel.onPausePlaybackAction = {
                webViewController.pauseMedia()
            }
            onDispose { browserViewModel.onPausePlaybackAction = null }
        }

        // Wire external link navigation to return to BrowserHomeRoute if a subscreen is open
        DisposableEffect(navController, isSubScreenOpen) {
            com.example.peachbrowser.util.ExternalLinkRouter.onNavigateToBrowserHome = {
                webViewController.reset()
                focusManager.clearFocus()
                if (isSubScreenOpen) {
                    navController.navigate(BrowserHomeRoute) {
                        popUpTo(BrowserHomeRoute) { inclusive = false }
                        launchSingleTop = true
                    }
                }
            }
            onDispose {
                com.example.peachbrowser.util.ExternalLinkRouter.onNavigateToBrowserHome = null
            }
        }

        pendingPrivateMode?.let { enabled ->
            AlertDialog(
                onDismissRequest = { pendingPrivateMode = null },
                title = { Text(if (enabled) "Start private browsing?" else "Leave private browsing?") },
                text = { Text("Switching modes closes all tabs, stops playback and clears cookies and site data. You may need to sign in again. Bookmarks and downloaded files stay on your device.") },
                confirmButton = {
                    TextButton(onClick = {
                        pendingPrivateMode = null
                        focusManager.clearFocus()
                        webViewController.reset()
                        addressText = ""
                        browserViewModel.processIntent(BrowserIntent.TogglePrivateMode(enabled))
                    }) { Text("Close tabs and switch") }
                },
                dismissButton = { TextButton(onClick = { pendingPrivateMode = null }) { Text("Cancel") } }
            )
        }

        // Sync address bar text with active page without clobbering active user typing
        LaunchedEffect(browserState.activeTabId) {
            if (browserState.currentUrl.isBlank()) webViewController.reset()
            addressText = if (isLandingPage) "" else (webViewController.currentUrl.ifBlank { browserState.currentUrl })
        }
        LaunchedEffect(browserState.currentUrl, webViewController.currentUrl, isLandingPage, isAddressBarFocused) {
            if (!isAddressBarFocused) {
                addressText = if (isLandingPage) {
                    ""
                } else if (webViewController.currentUrl.isNotBlank()) {
                    webViewController.currentUrl
                } else {
                    browserState.currentUrl
                }
            }
        }

        // Multiplatform Back Navigation & Backward Swipe Hierarchy
        val clearOnExit = browserState.isPrivateMode || browserState.isClearSessionOnExitEnabled
        val isBackHandled = (clearOnExit && onExit != null) || isAddressBarFocused || webViewController.isCustomViewShowing || isSubScreenOpen || showMenuSheet || showSleepTimerSheet || showShieldSheet || isCurrentTabOnWeb

        CommonBackHandler(enabled = isBackHandled) {
            when {
                // Priority 0: Exit fullscreen custom video player if active
                webViewController.isCustomViewShowing -> {
                    webViewController.hideCustomView()
                }

                // Priority 1: Dismiss active modal bottom sheets
                showMenuSheet -> showMenuSheet = false
                showSleepTimerSheet -> showSleepTimerSheet = false
                showShieldSheet -> showShieldSheet = false

                finding -> finding = false
                isAddressBarFocused -> focusManager.clearFocus()
                // Priority 2: Pop sub-screens (Settings, TabsList, Bookmarks, History, Downloads)
                isSubScreenOpen -> navController.popBackStack()

                // Priority 3: Navigate backward through WebView page history within active tab
                isCurrentTabOnWeb && canGoBackInWebView -> {
                    webViewController.goBack()
                }

                // Priority 4: If active tab is at its root web page, return cleanly to Landing page in one gesture
                isCurrentTabOnWeb -> {
                    webViewController.reset()
                    browserViewModel.processIntent(BrowserIntent.GoHome)
                }

                clearOnExit -> onExit?.invoke()
            }
        }

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                if (isCurrentTabOnWeb && !webViewController.isCustomViewShowing) {
                    Column {
                    if (finding && finder != null) {
                        FindBar(finder, onClose = { finding = false })
                    } else Surface(
                        color = PeachColors.Surface,
                        shadowElevation = 4.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(
                                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                                )
                            )
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SiteShieldButton(browserState, activeHost, isCurrentHostException) {
                            focusManager.clearFocus()
                            showShieldSheet = true
                        }
                        OutlinedTextField(
                            value = addressText,
                            onValueChange = { addressText = it },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .onFocusChanged { isAddressBarFocused = it.isFocused },
                            singleLine = true,
                            textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.SansSerif, color = PeachColors.Ink),
                            placeholder = { Text("Search or type URL", fontFamily = FontFamily.SansSerif, fontSize = 13.sp) },
                            trailingIcon = {
                                val editing = isAddressBarFocused && addressText.isNotEmpty()
                                val loading = webViewController.isLoading
                                IconButton(onClick = {
                                    when {
                                        editing -> addressText = ""
                                        loading -> webViewController.stopLoading()
                                        else -> webViewController.reload()
                                    }
                                }) {
                                    Text(
                                        if (editing || loading) "×" else "↻",
                                        fontSize = 23.sp,
                                        color = PeachColors.Accent,
                                        modifier = Modifier.semantics {
                                            contentDescription = when {
                                                editing -> "Clear address"
                                                loading -> "Stop loading"
                                                else -> "Reload page"
                                            }
                                        }
                                    )
                                }
                            },
                            shape = CircleShape,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PeachColors.Accent,
                                unfocusedBorderColor = PeachColors.Border,
                                focusedContainerColor = PeachColors.Surface,
                                unfocusedContainerColor = PeachColors.Background,
                                focusedTextColor = PeachColors.Ink,
                                unfocusedTextColor = PeachColors.Ink
                            ),
                            keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                                onDone = {
                                    addressIntent(addressText)?.let { intent ->
                                        browserViewModel.processIntent(intent)
                                        val target = browserViewModel.state.value.currentUrl
                                        if (target.isNotBlank()) webViewController.loadUrl(target)
                                    }
                                    focusManager.clearFocus()
                                }
                            )
                        )
                    }
                    }
                    if (isAddressBarFocused && addressText != currentDisplayUrl) {
                        LocalMatches(addressText, browserState.tabs, browserState.activeTabId,
                            browserState.bookmarks, browserState.isPrivateMode, ::pickMatch)
                    }
                    if (addressWarning != null) {
                        Column(Modifier.fillMaxWidth().background(PeachColors.ShieldActiveBg)
                            .padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text(
                                addressWarning.message,
                                color = PeachColors.ShieldActive,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                                fontFamily = FontFamily.SansSerif
                            )
                            addressWarning.portal?.let { portal ->
                                TextButton(onClick = {
                                    webViewController.reset()
                                    browserViewModel.processIntent(BrowserIntent.AddTab(portal.searchUrl))
                                }) {
                                    Text(if (corroborated) "DuckDuckGo also lists ${portal.domain} ↗"
                                        else "Check ${portal.domain} on DuckDuckGo ↗",
                                        color = PeachColors.ShieldActive, fontFamily = FontFamily.SansSerif)
                                }
                            }
                        }
                    }
                    }
                }
            },
            bottomBar = {
                if (!webViewController.isCustomViewShowing && !isKeyboardOpen) {
                    Surface(
                    color = PeachColors.Surface,
                    shadowElevation = 12.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(browserState.activeTabId, browserState.tabs.map { it.id }) {
                            var bottomBarDrag = 0f
                            val threshold = 48.dp.toPx()
                            detectHorizontalDragGestures(
                                onDragStart = { bottomBarDrag = 0f },
                                onHorizontalDrag = { _, delta ->
                                    bottomBarDrag += delta
                                },
                                onDragEnd = {
                                    if (bottomBarDrag > threshold) {
                                        // Swipe right: previous tab
                                        val curIdx = browserState.tabs.indexOfFirst { it.id == browserState.activeTabId }
                                        if (curIdx > 0) {
                                            webViewController.reset()
                                            browserViewModel.processIntent(BrowserIntent.SwitchTab(browserState.tabs[curIdx - 1].id))
                                        }
                                    } else if (bottomBarDrag < -threshold) {
                                        // Swipe left: next tab
                                        val curIdx = browserState.tabs.indexOfFirst { it.id == browserState.activeTabId }
                                        if (curIdx != -1 && curIdx < browserState.tabs.size - 1) {
                                            webViewController.reset()
                                            browserViewModel.processIntent(BrowserIntent.SwitchTab(browserState.tabs[curIdx + 1].id))
                                        }
                                    }
                                    bottomBarDrag = 0f
                                }
                            )
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(
                                    WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                                )
                            )
                            .padding(horizontal = 24.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // 1. Home Button: cleanly navigates active tab to Landing page
                        Surface(
                            shape = CircleShape,
                            color = if (isLandingPage && !isSubScreenOpen) PeachColors.AccentSoft else Color.Transparent,
                            modifier = Modifier
                                .size(40.dp)
                                .clickable {
                                    webViewController.reset()
                                    browserViewModel.processIntent(BrowserIntent.GoHome)
                                    if (isSubScreenOpen) {
                                        navController.navigate(BrowserHomeRoute) {
                                            popUpTo(BrowserHomeRoute) { inclusive = false }
                                            launchSingleTop = true
                                        }
                                    }
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("⌂", fontSize = 24.sp, color = if (isLandingPage && !isSubScreenOpen) PeachColors.Accent else PeachColors.Muted)
                            }
                        }

                        // 2. Center Sleek '➕ New Tab' Action Button
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = PeachColors.AccentSoft,
                            modifier = Modifier
                                .clickable {
                                    webViewController.reset()
                                    browserViewModel.processIntent(BrowserIntent.AddTab(""))
                                    if (isSubScreenOpen) {
                                        navController.navigate(BrowserHomeRoute) {
                                            popUpTo(BrowserHomeRoute) { inclusive = false }
                                            launchSingleTop = true
                                        }
                                    }
                                }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text("➕", fontSize = 12.sp)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "New Tab",
                                    color = PeachColors.Accent,
                                    fontFamily = FontFamily.SansSerif,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }
                        }

                        // 3. Tabs Switcher Badge Button
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            border = androidx.compose.foundation.BorderStroke(1.5.dp, PeachColors.Accent),
                            color = PeachColors.AccentSoft,
                            modifier = Modifier
                                .size(30.dp)
                                .clickable {
                                    if (currentDestination?.route?.contains("TabsListRoute") != true) {
                                        navController.navigate(TabsListRoute)
                                    }
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "${browserState.tabs.size}",
                                    fontSize = 12.sp,
                                    color = PeachColors.Accent,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.SansSerif
                                )
                            }
                        }

                        // 4. Three-Dots Menu Button
                        Text(
                            text = "•••",
                            fontSize = 22.sp,
                            color = PeachColors.Accent,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .padding(8.dp)
                                .clickable { showMenuSheet = true }
                        )
                    }
                    }
                }
            }
        ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(PeachColors.Surface)
                    .padding(
                        top = if (isSubScreenOpen || webViewController.isCustomViewShowing) 0.dp else paddingValues.calculateTopPadding(),
                        bottom = if (webViewController.isCustomViewShowing) 0.dp else paddingValues.calculateBottomPadding()
                    )
            ) {
                NavHost(
                    navController = navController,
                    startDestination = BrowserHomeRoute
                ) {
                    composable<BrowserHomeRoute> {
                        val currentTab = browserState.currentTab
                        val tabUrl = currentTab?.url ?: ""
                        if (tabUrl.isBlank()) {
                            key(currentTab?.id) {
                                LandingPage(
                                    modifier = Modifier.statusBarsPadding(),
                                    searchEngine = browserState.searchEngine,
                                    isFocusMode = browserState.isFocusMode,
                                    isPrivateMode = browserState.isPrivateMode,
                                    quickLinks = browserState.quickLinks,
                                    bookmarks = browserState.bookmarks,
                                    onManageBookmarks = ::openBookmarks,
                                    tabs = browserState.tabs,
                                    activeId = browserState.activeTabId,
                                    onNavigate = ::pickMatch
                                )
                            }
                        } else {
                            key(currentTab?.id ?: "tab_1") {
                                PeachWebView(
                                    tabId = currentTab?.id ?: "tab_1",
                                    url = tabUrl,
                                    controller = webViewController,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                    composable<TabsListRoute> {
                        TabsListScreen(
                            onReopen = reopen,
                            tabs = browserState.tabs,
                            activeTabId = browserState.activeTabId,
                            onSelectTab = { tabId, _ ->
                                webViewController.reset()
                                browserViewModel.processIntent(BrowserIntent.SwitchTab(tabId))
                                navController.popBackStack()
                            },
                            onNewTab = {
                                webViewController.reset()
                                browserViewModel.processIntent(BrowserIntent.AddTab(""))
                                navController.popBackStack()
                            },
                            onCloseTab = { tabId ->
                                browserViewModel.processIntent(BrowserIntent.CloseTab(tabId))
                            },
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable<SettingsRoute> {
                        SettingsScreen(
                            theme = browserState.theme,
                            textZoom = browserState.textZoom,
                            isFocusMode = browserState.isFocusMode,
                            isBackgroundPlayEnabled = browserState.isBackgroundPlayEnabled,
                            isAdBlockEnabled = browserState.isAdBlockEnabled,
                            isPrivateMode = browserState.isPrivateMode,
                            isClearSessionOnExitEnabled = browserState.isClearSessionOnExitEnabled,
                            isTrackingProtectionEnabled = browserState.isTrackingProtectionEnabled,
                            portalLookupEnabled = if (portalLookup != null) browserState.isPortalLookupEnabled else null,
                            isFarblingEnabled = browserState.isFarblingEnabled,
                            isDeAmpEnabled = browserState.isDeAmpEnabled,
                            searchEngine = browserState.searchEngine,
                            siteExceptions = browserState.siteExceptions,
                            onIntent = { intent ->
                                if (intent is BrowserIntent.TogglePrivateMode) {
                                    pendingPrivateMode = intent.enabled
                                } else {
                                    if (intent == BrowserIntent.ClearAllBrowsingData) webViewController.reset()
                                    browserViewModel.processIntent(intent)
                                }
                            },
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable<HistoryRoute> {
                        HistoryScreen(
                            historyItems = browserState.history,
                            onOpenUrl = { url ->
                                navController.popBackStack()
                                if (url.isNotBlank() && !UrlSanitizer.isUnsafeScheme(url)) {
                                    browserViewModel.processIntent(BrowserIntent.LoadUrl(url))
                                    val targetUrl = browserViewModel.state.value.currentUrl
                                    if (targetUrl.isNotBlank()) {
                                        webViewController.loadUrl(targetUrl)
                                    }
                                }
                            },
                            onDeleteItem = { id ->
                                browserViewModel.processIntent(BrowserIntent.DeleteHistoryItem(id))
                            },
                            onClearAll = {
                                browserViewModel.processIntent(BrowserIntent.ClearHistory)
                            },
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable<BookmarksRoute> {
                        BookmarksScreen(
                            bookmarks = browserState.bookmarks,
                            currentUrl = webViewController.currentUrl.ifBlank { browserState.currentUrl },
                            currentTitle = webViewController.currentTitle.ifBlank { browserState.activePageTitle },
                            onOpenUrl = { url ->
                                navController.popBackStack()
                                if (url.isNotBlank() && !UrlSanitizer.isUnsafeScheme(url)) {
                                    browserViewModel.processIntent(BrowserIntent.LoadUrl(url))
                                    val targetUrl = browserViewModel.state.value.currentUrl
                                    if (targetUrl.isNotBlank()) {
                                        webViewController.loadUrl(targetUrl)
                                    }
                                }
                            },
                            onSaveBookmark = { url, title ->
                                browserViewModel.processIntent(BrowserIntent.SaveBookmark(url, title))
                            },
                            onDeleteBookmark = { id ->
                                browserViewModel.processIntent(BrowserIntent.DeleteBookmark(id))
                            },
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable<DownloadsRoute> {
                        DownloadsScreen(
                            sessionDownloads = browserState.sessionDownloads,
                            sessionOnly = clearOnExit,
                            allTimeDownloads = browserState.downloads,
                            removalFailed = browserState.downloadRemovalFailed,
                            onIntent = { browserViewModel.processIntent(it) },
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                }

                // Sleek Floating Sleep Timer Pill (visible when streaming audio or timer running)
                if (!isSubScreenOpen && !webViewController.isCustomViewShowing && ((browserState.isAudioPlaying && !browserState.isFocusMode) || browserState.sleepTimer.isActive)) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = if (browserState.sleepTimer.isActive) PeachColors.ShieldActiveBg else PeachColors.AccentSoft,
                        border = androidx.compose.foundation.BorderStroke(
                            width = 1.5.dp,
                            color = if (browserState.sleepTimer.isActive) PeachColors.ShieldActive else PeachColors.Accent
                        ),
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 16.dp, bottom = 16.dp)
                            .clickable { showSleepTimerSheet = true }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = if (browserState.sleepTimer.isActive) "🌙" else "🎵",
                                fontSize = 15.sp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (browserState.sleepTimer.isActive) browserState.sleepTimer.formattedRemaining else "Sleep Timer",
                                color = if (browserState.sleepTimer.isActive) PeachColors.ShieldActive else PeachColors.Accent,
                                fontFamily = FontFamily.SansSerif,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }
        }

        if (showMenuSheet) {
            ModalBottomSheet(
                onDismissRequest = { showMenuSheet = false },
                sheetState = menuSheetState,
                containerColor = Color.Transparent,
                dragHandle = null
            ) {
                val activeUrlForMenu = currentDisplayUrl.takeIf { browserState.currentUrl.isNotBlank() }.orEmpty()
                val activeTitleForMenu = webViewController.currentTitle.ifBlank { browserState.activePageTitle }
                val isBookmarked = browserState.bookmarks.any { it.url == activeUrlForMenu }
                MenuOverlay(
                    desktopSite = activeTab?.desktopSite == true,
                    onDesktopSite = if (isCurrentTabOnWeb) ({ enabled ->
                        browserViewModel.processIntent(BrowserIntent.SetDesktopSite(enabled))
                    }) else null,
                    onPrint = if (isCurrentTabOnWeb) webViewController.printPage else null,
                    onReopen = reopen,
                    onDismiss = { showMenuSheet = false },
                    onExit = if (clearOnExit) onExit else null,
                    onFind = if (isCurrentTabOnWeb && finder != null) ({ finding = true }) else null,
                    onForward = if (isCurrentTabOnWeb && webViewController.canGoForward) webViewController::goForward else null,
                    isFocusMode = browserState.isFocusMode,
                    onToggleFocusMode = { browserViewModel.processIntent(BrowserIntent.ToggleFocusMode(it)) },
                    isPrivacyShieldEnabled = browserState.isAdBlockEnabled,
                    onTogglePrivacyShield = { browserViewModel.processIntent(BrowserIntent.ToggleAdBlock(it)) },
                    isPrivateBrowsingEnabled = browserState.isPrivateMode,
                    onTogglePrivateBrowsing = {
                        showMenuSheet = false
                        pendingPrivateMode = it
                    },
                    canBookmarkCurrentPage = activeUrlForMenu.isNotBlank(),
                    isCurrentPageBookmarked = isBookmarked,
                    onToggleBookmarkCurrentPage = {
                        browserViewModel.processIntent(BrowserIntent.ToggleBookmark(activeUrlForMenu, activeTitleForMenu))
                    },
                    onNavigateToHistory = {
                        browserViewModel.processIntent(BrowserIntent.LoadHistory)
                        navController.navigate(HistoryRoute)
                    },
                    onNavigateToBookmarks = ::openBookmarks,
                    onNavigateToDownloads = { navController.navigate(DownloadsRoute) },
                    onNavigateToSettings = { navController.navigate(SettingsRoute) },
                    onOpenSleepTimer = { showSleepTimerSheet = true },
                    onShareCurrentPage = {
                        shareLauncher(activeUrlForMenu, activeTitleForMenu)
                    }
                )
            }
        }

        if (showSleepTimerSheet) {
            ModalBottomSheet(
                onDismissRequest = { showSleepTimerSheet = false },
                sheetState = sleepTimerSheetState,
                containerColor = Color.Transparent,
                dragHandle = null
            ) {
                SleepTimerSheet(
                    state = browserState.sleepTimer,
                    onStartTimer = { minutes, action ->
                        browserViewModel.processIntent(BrowserIntent.StartSleepTimer(minutes, action))
                    },
                    onExtendTimer = { additionalMinutes ->
                        browserViewModel.processIntent(BrowserIntent.ExtendSleepTimer(additionalMinutes))
                    },
                    onCancelTimer = {
                        browserViewModel.processIntent(BrowserIntent.CancelSleepTimer)
                    },
                    onDismiss = { showSleepTimerSheet = false }
                )
            }
        }

        if (showShieldSheet) {
            ModalBottomSheet(
                onDismissRequest = { showShieldSheet = false },
                sheetState = shieldSheetState,
                containerColor = Color.Transparent,
                dragHandle = null
            ) {
                ShieldSheet(
                    browserState = browserState,
                    activeUrl = webViewController.currentUrl.ifBlank { browserState.currentUrl },
                    onDismiss = { showShieldSheet = false },
                    onToggleShields = { host, config ->
                        browserViewModel.processIntent(BrowserIntent.ToggleSiteShield(host, config))
                    },
                    onResetSiteShield = { host ->
                        browserViewModel.processIntent(BrowserIntent.ClearSiteShieldOverride(host))
                    },
                    onToggleSiteException = { host, addException ->
                        if (addException) {
                            browserViewModel.processIntent(BrowserIntent.AddSiteException(host))
                        } else {
                            browserViewModel.processIntent(BrowserIntent.RemoveSiteException(host))
                        }
                    },
                    onEnableSiteShields = { host ->
                        browserViewModel.processIntent(BrowserIntent.EnableSiteShields(host))
                    },
                    onLoginLifetime = { host, lifetime ->
                        browserViewModel.processIntent(BrowserIntent.SetLoginLifetime(host, lifetime))
                    },
                    onShredSiteData = { host ->
                        browserViewModel.processIntent(BrowserIntent.ShredSiteData(host))
                    },
                    onOpenSettings = {
                        showShieldSheet = false
                        navController.navigate(SettingsRoute)
                    }
                )
            }
        }
    }
}
