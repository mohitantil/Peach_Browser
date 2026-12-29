# Central Agent Memory: Peach Browser

## Active work on 2026-12-29

The eight browser upgrades, address-bar site shield, isolated Android login profiles and AndroidX WebKit 1.18.0 are implemented. Debug and test APKs built successfully. The shield distinguishes browser defaults from explicit host lifetimes. A two-process check confirmed that manually remembered cookies and local storage survive a restart. See [PeachBrowser/CONTINUATION.md](PeachBrowser/CONTINUATION.md) for test results, verification steps and platform limits. Instrumentation clears the app session, so use only the verified PeachChecks emulator.

Resume on `feature/adaptive-signin-privacy`, based on commits `95b0c1e` and `6576879`. Keep the existing untracked `PeachBrowser/Peach-Play-5.2.1/` exports separate. Read [the current implementation checklist](PeachBrowser/CONTINUATION.md) and inspect the working tree before resuming. The checklist supersedes older descriptions of the current app.

## Project Architecture & Tech Stack
- **Framework**: Kotlin Multiplatform (KMP) 2.4.20 + Compose Multiplatform 1.12.1
- **Targets**: Android (`:app:androidApp`), iOS (`:app:iosApp`), Desktop (`:app:desktopApp`), Shared (`:app:shared`), Server (`:server`)
- **Git Branch**: `kmp-browser` (kept strictly separate from the Python browser setup on `main`)
- **State Management**: Clean Architecture + MVI (`BrowserViewModel`, `ChatViewModel`, `BrowserIntent`, `ChatIntent`)
- **Dependency Injection**: Koin 4.0.0 (`koin-compose`)
- **Local Persistence**: SQLDelight 2.0.2 (`PeachDatabase` with `Bookmarks.sq`, `History.sq`, and `Settings.sq`)
- **Networking**: Ktor 3.6.0 Client & Server
- **UI System**: Material3 with strictly SansSerif Typography, high-contrast Figma-quality design tokens, no cursive/serif default fonts.

## Key Architectural Decisions & Protocols
1. **Persistent Settings in Database**:
   - `Settings.sq` stores all user configuration toggles in `SettingsEntity(key, value)`.
   - `BrowserViewModel` loads settings at startup and automatically persists changes across app reboots:
     - `background_play_enabled`
     - `ad_block_enabled`
     - `clear_session_on_exit`
     - `private_mode`
     - `search_engine`
2. **Ephemeral Session Privacy & Feed Wipe**:
   - `clearBrowserSession()` (multiplatform expect/actual in `util/PlatformSession.kt`) invokes:
     - `CookieManager.removeAllCookies(null)`
     - `CookieManager.removeSessionCookies(null)`
     - `WebStorage.deleteAllData()`
     - `webView.clearCache(true)`
     - `webView.clearFormData()`
   - Runs automatically on app exit and startup when `clear_session_on_exit` is enabled (default `true`) or in private mode.
   - Guarantees sites like YouTube always open fresh to a clean starting homepage without pre-built tracking feeds or cached user sessions.
3. **Sleek Bottom Navigation Bar**:
   - Redundant `◀` and `▶` buttons removed from the bottom navbar.
   - Modern 4-action layout:
     - `⌂` Home: Navigates to active tab's start page.
     - `✨ Ask AI`: Direct one-tap AI companion modal drawer.
     - `[N]` Tabs Badge: Opens 2-column tab switcher.
     - `•••` Menu: Opens categorized cards modal.
4. **Tab Manager & Backstack Navigation**:
   - `TabsListScreen.kt` implements a 2-column card grid layout showing tab titles, URLs, active state borders, and close actions.
   - Selecting a tab or creating a new tab directly synchronizes Compose routes (`LandingRoute` or `BrowserRoute`) with the tab's current state.
   - Hardware back button intercepted via `CommonBackHandler`:
     - Priority 1: WebKit backstack (`webViewController.goBack()`).
     - Priority 2: Return to tab's start page (`LandingRoute`).
     - Priority 3: Sub-screen pop (`navController.popBackStack()`).
     - Priority 4: Clean app exit.
5. **Rock-Solid Docked Toolbars & Clean Scaffolding**:
   - The top address bar is strictly rendered only on the browser home route (`BrowserHomeRoute`), and completely omitted on sub-screens.
   - Toolbars remain cleanly docked without erratic off-screen translation or status bar clipping, ensuring instant one-tap access to URL and controls.
   - All sub-screens (`Settings`, `History`, `Bookmarks`, `Downloads`, `AiSettings`, `TabsList`) have their own native `TopAppBar` with status bar padding and generous 32dp bottom spacing so content is never cut off by the navigation bar.
6. **AI Context Awareness**:
   - WebView JavaScript extraction automatically pulls `document.title`, `window.location.href`, and `document.body.innerText`.
   - Context is piped into `ChatDrawer` and `ChatViewModel`, displaying live connection status and providing ground-truth website context to the LLM.
7. **Three-Dots Menu**:
   - Categorized card-based layout with horizontal dividers.
   - 🛡️ Privacy Shield toggle.
   - 🔒 Private Browsing toggle.
   - 🕒 History screen (`HistoryScreen.kt` backed by SQLDelight `HistoryEntity`).
   - ⭐ Bookmarks screen (`BookmarksScreen.kt` backed by SQLDelight `BookmarkEntity`).
   - 📥 Downloads screen (`DownloadsScreen.kt`).
   - 📤 Native Share Sheet (`rememberShareLauncher` invoking Android `Intent.ACTION_SEND`).
   - ⚙️ Settings (`SettingsScreen.kt` with persistent database configs and clear data action).
   - ✨ AI Settings (`AiSettingsScreen.kt` with backend server URL configuration).
8. **Server**:
   - Native Ktor server in `:server` providing `/api/chat`, `/api/summarize`, `/api/search`, and `/api/health`.
9. **Build & Deployment**:
   - Android Build: `./gradlew :app:androidApp:assembleDebug`.
   - Server Build: `./gradlew :server:assemble`.
   - APK Location: `app/androidApp/build/outputs/apk/debug/androidApp-debug.apk`.

## Change History
- **2026-10-10**:
  - Initialized `AGENTS.md` central memory.
  - Implemented `Settings.sq` in SQLDelight for persistent configuration storage across app restarts.
  - Implemented `clearBrowserSession()` wiping cookies, web storage, and cache on startup and exit.
  - Resolved infinite reload loop by tracking `lastLoadedUrl` in `PikachuWebView`.
  - Removed arrow controlling buttons from bottom navbar; added center "Ask AI" pill.
  - Rebuilt `TabsListScreen` into a modern 2-column card grid with tab title and URL tracking.
  - Fixed tab switching and backstack routing across `LandingRoute` and `BrowserRoute`.
  - Created and committed KMP codebase to dedicated `kmp-browser` git branch.
  - Implemented Brave-grade Background Streaming Engine:
    - `PikachuMediaService`: Native Android Foreground Service (`FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK`) with low-priority media notification and `PowerManager.PARTIAL_WAKE_LOCK` to keep CPU active under lock screen and background.
    - `PikachuNativeWebView`: Overrode `onWindowVisibilityChanged`, `dispatchWindowVisibilityChanged`, `onVisibilityChanged`, `onWindowFocusChanged`, `onPause`, and `pauseTimers` to prevent Chromium from freezing media decoders and audio buffers.
    - `background_playback.bundle.js`: Injected into Android and iOS assets; overrides Page Visibility API (`hidden`, `visibilityState`, `hasFocus`), drops visibility event listeners, intercepts `HTMLMediaElement.pause` to block auto-pauses while honoring manual clicks, and maintains auto-resume watchdog.
    - Promoted `BrowserViewModel` in Koin `viewModelModule` from `factory` to `single` to share global browser state reliably across `MainActivity`, `App`, and `PikachuWebView`.
  - Created sub-branch `feature/brave-privacy` branching off `kmp-browser`.
  - Implemented Brave-Grade User Privacy Engine (Multiplatform Android & iOS):
    - `UrlSanitizer.kt`: Pure KMP URL filter stripping cross-site tracking tokens (`fbclid`, `gclid`, `utm_*`, `si`, `igshid`, `msclkid`, etc.) and automatically De-AMPing Google cache URLs to canonical publisher links.
    - `farbling.bundle.js`: Injected at `document-start` into Android WebView and iOS WKWebView (`WKUserScript`). Injects deterministic per-origin and per-session pseudo-random micro-noise into Canvas (`toDataURL`, `getImageData`), AudioContext (`getChannelData`, `getFloatFrequencyData`), and WebGL vendor/renderer parameters to neutralize fingerprinting (e.g. FingerprintJS). Emits `Sec-GPC: 1` and `DNT: 1` signals.
    - `SettingsScreen.kt`: Added user toggles for Tracking Query Filter, Fingerprinting Farbler, and De-AMPing, persisted via SQLDelight.
    - `ChatDrawer.kt`: Updated Pikachu AI assistant window with an elegant banner: *"This feature is currently not available. We will make it available soon."*
- **2026-10-11**:
  - Overhauled Tab Management and Multiplatform Backstack & Backward Swipe Architecture:
    - Replaced destructive `NavHost` route bouncing (`LandingRoute` vs `BrowserRoute`) with unified `BrowserHomeRoute` holding persistent tab-driven state.
    - Implemented `AndroidTabWebViewPool` and `IosTabWebViewPool` caching WebViews per tab (`TabManager.kt` expect/actual). Retains WebBackForwardList, scroll position, DOM state, and navigation history across tab switching with zero network reload.
    - Added `tabBackStack: List<String>` (MRU history) in `BrowserState` and intents `PopTab`, `UpdateTabNavState`, `CloseCurrentTab`.
    - Enforced 6-priority back navigation hierarchy in `CommonBackHandler`:
      1. Dismiss active sheets (Chat, Menu).
      2. Pop sub-screens (Settings, TabsList, Bookmarks, History).
      3. Navigate back within current tab's active WebView history (`webViewController.goBack()`).
      4. If at root of web history in tab started from Landing, return to tab Landing page (`GoHome`).
      5. Switch to previous tab in MRU `tabBackStack` (`PopTab`).
      6. System back cleans up and minimizes/exits app without abrupt jumping to default tab.
    - Added horizontal drag gesture to bottom navbar to swipe left/right between open tabs.
  - Implemented Default Search Engine Flexibility:
    - Added `SearchEngineUtil.kt` supporting `DuckDuckGo`, `Google`, `Brave Search`, and `Bing` with unified query encoding and persistent SQLite storage.
    - Replaced hardcoded DuckDuckGo URLs in address bar and landing page with dynamic engine resolution.
    - Overhauled `SettingsScreen.kt` with a sleek, Figma-quality radio selection card for all 4 search engines.
  - Resolved UI Inconsistencies, Double Scaffolding, and Off-Screen Toolbar Glitches:
    - Omitted top address bar entirely on sub-screens (`Settings`, `History`, `Bookmarks`, `Downloads`, `AiSettings`, `TabsList`), eliminating duplicate top bars.
    - Docked top address bar and bottom navigation bar cleanly without nested scroll offsets that previously clipped into the status bar or slid toolbars off-screen.
    - Fixed bottom navigation bar `⌂` Home icon when clicked inside `SettingsScreen` and other sub-screens, popping to `BrowserHomeRoute` and resetting active tab to the home start page.
  - Resolved WebView Navigation Feedback Loop, Auto-Refresh & Address Bar Flickering (v1.0.1):
    - Fixed circular dependency between Chromium's internal backstack and ViewModel's `Tab.url`. In `PikachuWebView.android.kt` and `PikachuWebView.ios.kt`, `AndroidView.update` now checks `currentWebUrl == webView.url` and keeps `lastLoadedUrl` synchronized directly with `onPageStarted` and `onPageFinished`, preventing destructive force-reloads on back navigation and link clicks.
    - Implemented `WebChromeClient.onCreateWindow` with transport WebView and enabled `setSupportMultipleWindows(true)` and `javaScriptCanOpenWindowsAutomatically(true)`, allowing search engine results with `target="_blank"` and `window.open` (such as Brave Search) to open reliably.
    - Added safe scheme routing in `shouldOverrideUrlLoading` for external intents (`intent://`, `tel:`, `mailto:`).
    - Added `PikachuWebViewController.reset()` to wipe controller URL, title, and loading state whenever transitioning to the Landing/Home page or switching tabs.
    - Fixed address bar `LaunchedEffect` in `App.kt` to clear `addressText = ""` whenever on `isLandingPage`, resolving address bar flickering showing stale session URLs (e.g. YouTube).
    - Cleared `AndroidTabWebViewPool` on cold start in `BrowserViewModel` when `clear_session_on_exit` is active, and released tab WebView on `GoHome`.
- **2026-10-12**:
  - Rebranding to "Peach Browser":
    - Replaced copyrighted Pikachu branding and mascot asset with a 3D clay-style peach portrait featuring pastel gradient coloring (`peach_hero.jpg` in `composeResources/drawable`).
    - Updated UI headers, strings, AI assistant prompt, and metadata across `LandingPage`, `MenuOverlay`, `TabsListScreen`, `AiSettingsScreen`, `ChatDrawer`, `ChatViewModel`, and `strings.xml`.
  - Implemented Fullscreen & Landscape Video Engine (Android WebView):
    - Added `android:configChanges="orientation|screenSize|screenLayout|smallestScreenSize"` to `MainActivity` in `AndroidManifest.xml` to prevent activity recreation and video reloads on device rotation.
    - Implemented `WebChromeClient.onShowCustomView` and `onHideCustomView` in `PikachuWebView.android.kt`, mounting Chromium's video player into a black fullscreen overlay decor view.
    - Added immersive system bar hiding (`WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`) and automatic switch to `ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE` for edge-to-edge landscape viewing.
    - Integrated priority 0 back navigation handling in `CommonBackHandler` and `PikachuWebViewController` to smoothly dismiss custom view fullscreen on back button or gesture, restoring portrait orientation and system bars.
    - Formulated comprehensive end-to-end plan for folder and package namespace refactoring (`PikachuBrowser` -> `PeachBrowser`).
  - Implemented Clock-Synced Music & Video Sleep Timer Engine (Android & iOS):
    - `MediaDetector.kt`: Domain detector matching YouTube Music, YouTube, Spotify, Gaana, JioSaavn, Apple Music, SoundCloud, Pandora, Tidal, Deezer, etc.
    - `media_detector.bundle.js`: Real-time media output detector injected into Android & iOS WebViews inspecting audio/video elements and MediaSession playback status. Emits state via `PeachNativeBridge` and `webkit.messageHandlers.peachMedia`.
    - `SleepTimerSheet.kt`: Material3 modal sheet supporting 15m, 30m, 45m, 60m presets and custom duration inputs.
    - Wall-Clock Sync: Countdown driven by `targetEndTimeMillis` preventing ticker drift when device is locked or backgrounded.
    - Configurable Expiration Actions:
      - Pause Playback: Invokes `pauseMedia()` Javascript bridge across all active media elements without terminating the tab.
      - Close Tab: Smoothly closes the streaming tab.
      - Close Browser: Triggers `exitBrowserApp()` invoking Android `Activity.finishAffinity()` / iOS clean exit.
    - Sleek Floating Pill Button: Positioned above bottom navigation bar when streaming audio or while sleep timer is active with live countdown ticker. Also accessible via 3-dots Menu.
  - Implemented Ephemeral Sensor Permissions (Microphone & Camera):
    - Strict session-based RAM storage (`SessionPermissionManager.kt`), never persisted to database or disk.
    - Handled via `WebChromeClient.onPermissionRequest` on Android and WKWebView permission handlers on iOS.
    - Instant auto-purge on page navigation (`onPageStarted`), tab closure (`CloseTab`), or app exit (`onDestroy`).
    - Ongoing notification indicator alert (`🔴 Microphone/Camera in use by [origin]`).
  - Completed Full Project and Namespace Refactoring (`PeachBrowser`):
    - Renamed root directory to `PeachBrowser` in the repository and committed cleanly.
    - Updated package namespaces from `com.example.pikachubrowser` to `com.example.peachbrowser` across all modules (`:app:androidApp`, `:app:shared`, `:app:desktopApp`, `:app:iosApp`, `:core`, `:server`).
    - Renamed database to `PeachDatabase` (`com.example.peachbrowser.db`) in SQLDelight.
    - Renamed classes (`PeachApplication`, `PeachMediaService`, `PeachWebView`, `PeachWebViewController`, `PeachNativeWebView`).
    - Resolved App Launch Crash:
      1. Fixed `ForegroundServiceDidNotStartInTimeException`: called `startForegroundPlayback()` immediately in `PeachMediaService.onCreate()` and added `isAudioPlaying` guard in `MainActivity.onPause()`.
      2. Fixed `MissingResourceException`: placed `peach_hero.jpg` into `peachbrowser.app.shared.generated.resources` within `androidApp/src/main/assets` and verified Compose multiplatform resource generation.
    - Successfully built and installed on connected physical device with live execution verified.
  - Python Workspace Separation & Isolated Refactor Tools:
    - Moved legacy desktop Python browser implementation into dedicated `Peach-Python/` directory.
    - Preserved `refactor_project.py` script in `refactor_tools/` outside Git tracking and isolated from KMP.
  - Resolved Sleep Timer Background Pause & Expiration:
    - Added `window.__PEACH_PAUSE_ALL_MEDIA__` bridge and `__peach_sleep_timer_paused` flag in `background_playback.bundle.js` preventing background auto-pause blocker and watchdog from overriding sleep timer pauses.
    - Wrapped `pauseMediaAction` execution in main looper `post { ... }` in `PeachWebView.android.kt`.
    - Added `stopPlatformMediaService()` expect/actual stopping foreground service notification and wake lock when sleep timer pauses audio or when exiting app.
- **2026-10-13**:
  - Resolved Back Navigation Reload Loops & Circular State Dependency:
    - Removed destructive `webView.loadUrl(url)` and redundant script re-evaluations from Compose `AndroidView.update` and `UIKitView.update` blocks in `PeachWebView.android.kt` and `PeachWebView.ios.kt`. Initial page load is handled on creation and explicit navigations via `controller.loadUrlAction`.
    - Implemented `PeachNativeWebView.goBackSmartly()` and `canGoBackSmartly()`: inspects `copyBackForwardList()`, automatically collapses redirect loops, anchor/hash jumps, and duplicate URLs (e.g. YouTube, DuckDuckGo), and cleanly navigates back multiple steps if needed.
    - Streamlined `CommonBackHandler` hierarchy in `App.kt`: eliminated dead branch (`activeTab.initialUrl.isBlank()`) and removed erratic MRU tab-bouncing (`hasTabBackHistory -> PopTab`). Swiping back at the root of a tab's web history immediately transitions to the Landing page in 1 single gesture.
    - Back gesture on Landing page cleanly minimizes/exits app without hijacking navigation.
  - Resolved Session Restore Bug on Background Close:
    - Added `BrowserIntent.ResetToCleanSession` and `resetToCleanSession()` in `BrowserViewModel`: clears all tab WebViews from pool, invokes `clearBrowserSession()`, and resets `tabs` back to a clean initial Landing state.
    - Added clean session reset guard in `MainActivity.onCreate()` and `onDestroy()`: ensures reopening the browser from background or warm cache starts fresh on the Landing page when `clear_session_on_exit` is active.
    - Implemented `onTaskRemoved()` in `PeachMediaService`: releases wake locks and stops foreground service when app task is swiped from Android Recents.
  - Resolved WebRTC Camera & Microphone Permissions (`NotReadableError` Fix):
    - Root Cause Resolved: Intercepted `WebChromeClient.onPermissionRequest`, pausing the request instead of auto-granting before Android OS permissions were verified, which previously caused Chromium hardware initialization failure (`NotReadableError`).
    - Synchronized OS & WebView Permissions: Integrated `rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions())` in `PeachWebView.android.kt`. Mapped WebKit resources (`RESOURCE_VIDEO_CAPTURE` -> `CAMERA`, `RESOURCE_AUDIO_CAPTURE` -> `RECORD_AUDIO`).
    - Strict Ephemeral In-Memory Storage: Enhanced `SessionPermissionManager.kt` with `activeTabResources` (`mutableMapOf`). Checks `hasAllResources()` per tab and origin with zero disk or database persistence.
    - User Prompt Lifecycle: Prompts user via native Android 15 permission dialog ("Only this time" / "While using the app" / "Don't allow"). On grant, caches resources in volatile tab memory and invokes `request.grant()`. On deny, calls `request.deny()`.
    - Strict Multi-Level Revocation: Automatically purges memory upon page navigation (`onPageStarted`), tab closure (`releaseTabWebView`), tab unmount (`onDispose`), and process termination (`MainActivity.onDestroy()`).
    - Added `<uses-permission android:name="android.permission.MODIFY_AUDIO_SETTINGS" />` and non-required camera/mic hardware features in `AndroidManifest.xml`.
- **2026-10-14**:
  - Implemented Brave-Grade Privacy Shield & Audio Stabilization Engine:
    - Resolved Blank SPA / AI Sites (ChatGPT, Claude, Gemini, Qwen):
      - Fixed false-positive class selectors in `privacy_shield.bundle.js` (`[class*="ad-container"]` -> `.ad-container`) to avoid hiding chat thread and upload containers.
      - Added comprehensive AI portal & CDN allowlist (`chatgpt.com`, `oaistatic.com`, `claude.ai`, `gemini.google.com`, `qwenlm.ai`, etc.).
      - Preserved `domStorageEnabled = true` and `databaseEnabled = true` in `PeachWebView.android.kt` across all modes, enforcing privacy via exit shredding rather than breaking DOM storage.
      - Added no-op `set: () => {}` to `farbling.bundle.js` navigator descriptors to prevent strict-mode setter exceptions, and switched to non-destructive canvas farbling.
      - Removed `'blur'` from `blockedEvents` in `background_playback.bundle.js` to preserve form validation and focus traps.
    - Resolved Background YouTube Audio Stuttering:
      - Added `media.readyState >= 3` buffering guard and relaxed polling to 1500ms in `background_playback.bundle.js`.
      - Extended `MainActivity.kt` `onPause()` foreground service trigger with `MediaDetector.isKnownStreamingSite(url)`.
    - Implemented Transient & Permanent Audio Focus Management (Android):
      - Created `PeachAudioFocusManager` listening for `AUDIOFOCUS_LOSS_TRANSIENT`, `AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK`, and `AUDIOFOCUS_GAIN`.
      - Added `AndroidTabWebViewPool.pauseAllMedia()` and `resumeActiveMedia()` alongside controller bridges.
      - Implemented `window.__PEACH_PAUSE_ALL_MEDIA__` and `window.__PEACH_RESUME_ALL_MEDIA__` in background playback bundle.
    - Real-Time Shield Toggling & Brave-Styled ShieldSheet:
      - Added synchronous `PeachNativeBridge.isShieldActive()`, `isFarblingActive()`, and `isBackgroundPlayActive()` query methods.
      - Updated bundle scripts to query runtime bridge and `window.__PEACH_CONFIG__` on each page load, enabling instant toggle without app relaunch.
      - Built `ShieldSheet.kt` with master toggle, telemetry badge, granular switches (ads, farbling, scripts), HTTPS status, and `ShredSiteData`.
      - Made omnibox shield icon (`🛡️`) in `App.kt` clickable to display `ShieldSheet`.
      - Cleaned up redundant type checks and safe calls across Compose screens.
  - Resolved YouTube 1-Second Auto-Pause & AI Site / BotGuard Blank Screen Regressions:
    - Root Cause 1 (YouTube Auto-Pause within 1s): In `PeachWebView.android.kt`, `onMediaStateChanged(true)` invoked `audioFocusManager.requestAudioFocus(AUDIOFOCUS_GAIN)`. In Android WebView, Chromium's internal media player manages its own audio focus; an external app request for focus caused Android OS to revoke focus from Chromium (`AUDIOFOCUS_LOSS`), automatically pausing the video within a second. Fix: Removed conflicting external `requestAudioFocus` call, allowing Chromium's native audio engine to retain uninterrupted focus.
    - Root Cause 2 (Gemini & YouTube Music Blank/Black Body): In `farbling.bundle.js`, `toDataURL` mutated Base64 PNG characters (corrupting Deflate stream and checksums) and returned fake WebGL vendor `'Google Inc. (Peach Browser)'`. Google's BotGuard (on Gemini and YouTube Music) and Cloudflare Turnstile (on ChatGPT) run canvas and WebGL conformance checks during bootstrap; corrupted PNGs and non-standard WebGL strings caused integrity checks to fail and API payloads (`/batchexecute`, `/youtubei/v1/browse`) to abort. Fix: Removed Base64 mutation from `toDataURL`, removed fake WebGL vendor string, and allowlisted sensitive AI/Google domains.
    - Root Cause 3 (Android WebView Header Leaking): Android WebView sent `X-Requested-With: com.example.peachbrowser` by default on all HTTP requests, triggering Google's embedded WebView blocker. Fix: Enforced `WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())` to strip `X-Requested-With`.
    - Root Cause 4 (Background Playback Pollution on Non-Streaming Sites): `background_playback.bundle.js` was injecting Page Visibility and `addEventListener` hooks into all websites. Fix: Scoped `background_playback.bundle.js` strictly to known streaming media domains (`STREAMING_DOMAINS`) and removed aggressive `HTMLMediaElement.prototype.pause` interception that conflicted with YouTube's internal track transition state machine.
    - Synced all bundle assets across Android (`app/androidApp/src/main/assets/`) and iOS (`app/iosApp/iosApp/`).
    - Verified build passes with 0 errors via `./gradlew :app:androidApp:assembleDebug`.
  - Comprehensive Audit & Stabilization Alignment against `argon.txt`:
    - Cloudflare Turnstile / Sandboxed Challenge Iframe Fix: In `farbling.bundle.js` (Android & iOS), added explicit guard skipping execution if `currentHost` is empty (e.g. `about:blank` challenge subframes on `chatgpt.com`, `qwen.ai`, and `z.ai`), preserving Turnstile bot verification and SPA hydration.
    - Preserved Pure SPA DOM & Prototype Environment: Scoped Page Visibility and event overrides in `background_playback.bundle.js` strictly to streaming domains, ensuring zero interference with AI chat SPAs.
    - Chromium Compositor Surface Starvation Resolved: Removed `onWindowFocusChanged(true)` override from `PeachNativeWebView` to prevent Chromium's GPU thread from spinning buffer swaps on a destroyed window surface, eliminating YouTube background audio stutter and murmuring.
    - Media Detector Debouncing (1200ms): Added debouncing in `media_detector.bundle.js` to prevent transient chunk buffering and track transitions from prematurely dropping and re-requesting Audio Focus.
    - Preserved IndexedDB / Polymer Backing Store: Removed premature `resetToCleanSession()` during `BrowserViewModel.loadPersistedSettings()`, ensuring session data and storage quota stores are never wiped while active WebView processes are booting.
    - Verified live toggle reload via `appliedReloadTrigger` on `PeachNativeWebView`, persisting across navigation back from `SettingsScreen`.
    - Android APK debug build validated: `BUILD SUCCESSFUL in 14s` with zero errors.
- **2026-10-15**:
  - Restored v1.0.2 In-Stream YouTube Ad Neutralizer & Service Worker Interception (Phases 1 & 2):
    - Hooked `ServiceWorkerControllerCompat` with `ServiceWorkerClientCompat` on Android to intercept requests from YouTube's `sw.js` service worker while exempting `isForMainFrame` and domains in `siteExceptions`.
    - Introduced CORS-safe empty `WebResourceResponse` headers (`Access-Control-Allow-Origin: *`, `Methods`, `Headers`) so blocked fetch calls do not trigger unhandled CORS rejections on SPAs.
    - Restored DOM-level in-stream ad neutralizer (MutationObserver + 250ms poller) for `youtube.com` and `music.youtube.com`: skips video ads, mutes ad stream, jumps `currentTime = duration`, auto-clicks skip buttons, and strips companion ad banners.
  - Implemented Persistent "Site Exceptions" (Compatibility Mode) (Phases 3 & 4):
    - Added `siteExceptions: Set<String>` and `DEFAULT_SITE_EXCEPTIONS` (`gemini.google.com`, `aistudio.google.com`, `chatgpt.com`, `claude.ai`, `deepseek.com`, `z.ai`, `qwen.ai`, `openrouter.ai`) in `BrowserMvi.kt`.
    - Persisted `site_exceptions` and `site_shield_overrides` into SQLite via `Settings.sq` (`SettingsEntity`) in `BrowserViewModel.kt`.
    - Integrated "Site Exceptions (Compatibility Mode)" section in `SettingsScreen.kt` with domain chips, removal buttons, "+ Add Domain Exception" dialog, and "Reset Defaults".
    - Added live one-tap "Add to Site Exceptions" / "In Site Exceptions" toggle for the active tab domain in `ShieldSheet.kt`.
    - Added early returns for site exceptions and `about:blank` challenge frames in `farbling.bundle.js` and `privacy_shield.bundle.js`, preserving Cloudflare Turnstile and AI chat interfaces.
    - Synchronized all bundle assets across Android (`app/androidApp/src/main/assets/`) and iOS (`app/iosApp/iosApp/`).
  - Restored Brave Search Engine (Phase 5):
    - Re-added `SearchEngine.BRAVE` (`id = "Brave"`, `🦁`, template `https://search.brave.com/search?q=%s`) in `SearchEngineUtil.kt`.
    - Successfully validated with full debug build: `BUILD SUCCESSFUL in 48s`.
  - Comprehensive Audit & Final Stabilization:
    - Resolved "Returning to Home Directly" Bug: Fixed `isSamePageOrRedirect` in `PeachNativeWebView.android.kt`. The previous implementation stripped the query string (`substringBefore("?")`), mistakenly treating distinct YouTube videos (`/watch?v=1` vs `/watch?v=2`) and distinct search queries (`?q=apple` vs `?q=banana`) as identical pages. This caused `canGoBackSmartly()` to skip valid history entries and fall through to `GoHome`. Preserving query string comparison allows standard step-by-step back navigation across videos and search results.
    - Resolved Address Bar Fluctuation while Typing: Added `isAddressBarFocused` focus tracking via `Modifier.onFocusChanged` in `App.kt` so background page URL state updates do not overwrite text while the user is actively typing in the omnibox.
    - Added Visual Compatibility Mode Indicator: Added active host extraction and live `⚡` lightning bolt icon in the omnibox when visiting a Site Exception domain, giving immediate visual confirmation that Compatibility Mode is active and opening `ShieldSheet` on tap.
    - Fixed WebView Shield Toggle Reload: Updated `update` block in `PeachWebView.android.kt` to reload `webView.url` directly rather than navigating to a stale `browserState.currentUrl`.
    - Added LocalFocusManager to omnibox `onDone` in `App.kt` to clear focus and dismiss keyboard on URL submission.
    - Enhanced `isSamePageOrRedirect` to strip `#` fragments before comparing query parameters (`clean.substringBefore("#").substringAfter("?")`), handling fragment jumps on query-string URLs.
    - Added `Referer` header inspection in `AdBlocker.ensureServiceWorkerHooked()`, exempting sub-resource requests made by Service Workers on Site Exception domains.
    - Resolved 0px Viewport Height Collapse: Overrode `onMeasure` in `PeachNativeWebView` to force `MeasureSpec.EXACTLY` when size > 0 and enforced `MATCH_PARENT` layoutParams in `AndroidTabWebViewPool.getOrCreate`, preventing Chromium's `AwLayoutSizer` from collapsing `100vh`/`100dvh` on modern SPAs.
    - Disabled Desktop Overview Mode: Set `setSupportMultipleWindows(false)` and `loadWithOverviewMode = false` for 1:1 mobile device-width rendering on chat portals (`chatgpt.com`, `deepseek.com`, `gemini.google.com`).
    - Added `currentMainFrameHost` Tracking: Synchronized main-frame host across `PeachNativeWebView` and `AdBlocker`, ensuring referrer-less sub-resources on Site Exception domains are never blocked.
    - Prioritized `⚡` indicator in omnibox leading icon so Compatibility Mode status is always visible, even when Private Mode is active.
    - Verified complete build with 0 errors via `./gradlew :app:androidApp:assembleDebug` (`BUILD SUCCESSFUL in 11s`).
  - Downloads Engine & UI Overhaul (Real-Time Storage Sync & Brave Long-Press Image Menu):
    - Resolved 0% Download Progress Bug: Integrated active byte tracking and status polling via `DownloadManager.Query()`, calculating real-time percentage from `COLUMN_BYTES_DOWNLOADED_SO_FAR` and `COLUMN_TOTAL_SIZE_BYTES`.
    - Real-Time Phone Storage Synchronization: Added `syncDownloadsWithStorage()` expect/actual on Android, checking physical file existence across explicit paths, content URIs, and standard public Downloads (`Environment.DIRECTORY_DOWNLOADS`). Deleted files are automatically pruned from the UI every 1 second in the background.
    - Brave-Style Long-Press Image Context Menu: Hooked `setOnLongClickListener` on `PeachNativeWebView` to detect `HitTestResult.IMAGE_TYPE` and `SRC_IMAGE_ANCHOR_TYPE`, displaying a sleek Material 3 `ModalBottomSheet` with "Download image", "Open image in new tab", and "Copy image link" (zero Coil dependency).
    - Base64 & Data URI Download Support: `enqueuePeachDownload` extracts inline base64 data payloads, writes decoded bytes to public Downloads, notifies `MediaScannerConnection`, and registers synthetic entries in `BrowserViewModel`.
    - Split Downloads Dashboard: Overhauled `DownloadsScreen.kt` with pill navigation ("Split View", "Current Session", "Past 30 Days"), real-time storage status indicators, time elapsed / 30-day auto-clear countdown tickers, and direct file deletion actions.
    - Verified compilation via `./gradlew :app:androidApp:assembleDebug` (`BUILD SUCCESSFUL in 15s`).
- **2026-10-17**:
  - External Link, Document & Share Intent Engine (Multiplatform Android & iOS):
    - Implemented `ExternalLinkRouter.kt` in KMP shared core (`app/shared/util`) with regex URL extraction from shared plain text, search fallback, and smart non-destructive tab dispatch (`LoadUrl` if current tab is blank, otherwise `AddTab`).
    - Configured `android:launchMode="singleTask"` on `MainActivity` in `AndroidManifest.xml` to prevent duplicate activity creation and tab destruction when opening external links.
    - Added Intent Filters in `AndroidManifest.xml`:
      - `ACTION_VIEW` for HTTP/HTTPS web URLs with `DEFAULT` and `BROWSABLE` categories (enables Peach Browser as default system browser).
      - `ACTION_SEND` with MIME type `text/plain` for receiving shared links and text from other apps.
      - `ACTION_VIEW` for local document files and content providers (`text/html`, `text/plain`, `application/xhtml+xml`, `application/pdf`, and path patterns `.html`, `.htm`, `.txt`, `.pdf`).
    - Handled cold and warm intent routing in `MainActivity.kt` (`onCreate` and `onNewIntent`) with rotation-safe intent clearing (`intent.data = null`).
    - Configured iOS `Info.plist` with `CFBundleURLTypes` (`peach`, `peachbrowser`, `http`, `https`), `CFBundleDocumentTypes` (`public.html`, `public.plain-text`, `com.adobe.pdf`), and `LSSupportsOpeningDocumentsInPlace: true`.
    - Integrated SwiftUI `.onOpenURL` in `iOSApp.swift` with security-scoped resource access for Files app, Mail, and AirDrop.
    - Updated `PeachWebView.android.kt` with `allowFileAccess = true` and `allowContentAccess = true`, preventing external intent loops on local/scheme URIs (`file://`, `content://`, `about:`).
    - Protected `BrowserViewModel.kt` `LoadUrl` from prepending `https://` or corrupting local `file://`, `content://`, and `about:` URIs.
    - Added subscreen navigation auto-return via `DisposableEffect` in `App.kt` so external links smoothly bring the user back to the web view.
    - Verified complete Android debug compilation: `./gradlew :app:androidApp:assembleDebug` (`BUILD SUCCESSFUL in 1m 18s`).
- **2026-11-09**:
  - Comprehensive v5.1.1 Architectural Audit Remediation and Stability Upgrade (Branch `bug-fixes-5.1.1`, Tag `v5.1.1`):
    - T1 (Core Sanitization, OAuth/SSO & URL Redirection Bypass): Rewrote `UrlSanitizer.kt` with RFC 6749 OAuth preservation, multi-tenant IDP matching (`clerk.com`, `auth0.com`, `okta.com`), dedicated IDPs, proper port extraction, and anchored `deAmp`. Fixed string interpolation in `LlmApiService.kt`. Set user defaults to `isBackgroundPlayEnabled = true`, `isClearSessionOnExitEnabled = false` in `BrowserMvi.kt` and `SettingsScreen.kt`. Hardened cookie shredding in `PlatformSession.android.kt` across HTTPS and HTTP schemes.
    - T2 (Multi-Window Popup & Viewport Engine): Added `android:windowSoftInputMode="adjustResize"` to `MainActivity` in `AndroidManifest.xml`. Built native fullscreen modal dialog popup handler in `WebChromeClient.onCreateWindow` with auto-dismiss on redirect. Removed broad `.ad-container` flex-collapsing selectors in `privacy_shield.bundle.js`.
    - T3 (Recomposition Storm Mitigation & Anti-Bot Conformance): Standardized `farbling.bundle.js` on transparent JS Proxies without anomalous `toString` overrides or hardcoded WebGL vendor strings. In `PeachWebView.android.kt`, debounced WebSettings reloads, relaxed WebView layout constraints, optimized text extraction to `textContent`, and exempted static/SPA domains in ServiceWorker hooks.
    - T4 (Memory Leak Prevention & Polling Optimization): Wrapped Android WebView instantiation in `MutableContextWrapper` in `TabManager.android.kt` with automatic activity context rebinding. Throttled periodic downloads synchronization in `BrowserViewModel.kt` and `DownloadsScreen.kt`.
    - T5 (Persistent Android MediaSession & Playback Notification Bar): Overhauled `PeachMediaService.kt` with Android `MediaSession` and `Notification.MediaStyle` (Play/Pause, Next, Previous, Stop). Added `POST_NOTIFICATIONS` runtime permission check and real-time media metadata synchronization in `MainActivity.kt`. Extended `media_detector.bundle.js` with `window.__PEACH_MEDIA_CONTROL__`.
    - T6 (Repository Cleanup & Dead Code Removal): Purged 15 duplicate XML and image assets from `androidApp/src/main/assets/composeResources/`. Removed dead template files `Greeting.kt` and `GreetingUtil.kt`. Added `-keepattributes JavascriptInterface` to `proguard-rules.pro`. Added JVM SQLite driver to `:app:shared` for cross-platform unit test reliability.
    - Verified complete Android compilation (`:app:androidApp:assembleDebug`, `BUILD SUCCESSFUL in 1m 33s`) and JVM unit tests (`:app:shared:jvmTest`, `BUILD SUCCESSFUL in 55s`).
  - Post-Implementation Audit, Regression Remediation & Launch Crash Fix:
    - Root Cause of Launch Crash: Deletion of `androidApp/src/main/assets/composeResources/` caused `MissingResourceException: Missing resource: composeResources/peachbrowser.app.shared.generated.resources/drawable/peach_hero.jpg` when `LandingPage` rendered `painterResource(Res.drawable.peach_hero)`. Restored runtime compose assets to `androidApp/src/main/assets/composeResources/peachbrowser.app.shared.generated.resources/drawable/`.
    - Restored `window.PeachNativeBridge` synchronously in `privacy_shield.bundle.js` and `farbling.bundle.js` at `DOCUMENT_START`, resolving the race condition where `window.__PEACH_CONFIG__` was not yet populated before `onPageStarted`.
    - Added `Context.findActivity()` tailrec unwrapping `MutableContextWrapper` in `PeachWebView.android.kt` fixing fullscreen custom view orientation and decor view mounting.
    - Added `CookieManager.setAcceptThirdPartyCookies(popupWebView, true)` and cookie flushing in `onCreateWindow` OAuth modal dialog, plus `dismissOAuthPopupIfShowing` on dispose.
    - Fixed subframe hijacking and auth bypass in `shouldOverrideUrlLoading`, and enforced parent site `currentMainFrameHost` overrides first in `isShieldActiveForHost` and `isFarblingActiveForHost`.
    - Fixed media notification respawn loop in `MainActivity.kt` with `wasMediaSessionActive` flag, ensuring foreground playback only starts when `isPlaying == true`.
    - Throttled `DownloadsScreen.kt` polling with `hasActiveDownload` guard, stopping idle timer iterations when all downloads are completed.
    - Verified compilation (`:app:androidApp:assembleDebug`, `BUILD SUCCESSFUL in 1m 3s`) and unit tests (`:app:shared:jvmTest`, `BUILD SUCCESSFUL in 47s`).
  - Final Production Verification & Polish Audit (`v5.1.1`):
    - Fixed auto-formatter CSS selector corruption in `privacy_shield.bundle.js` using strict string array join.
    - Implemented safe service teardown in `PeachMediaService.kt` and `PlatformSession.android.kt` using `stopService` and `isServiceRunning` tracking.
    - Updated `MainActivity.kt` `ensureBackgroundMediaServiceState` to only spawn notification when media is actively playing (`state.isAudioPlaying || PeachMediaService.isServiceRunning`).
    - Added user-dismissible "Secure Sign-In" header bar with `✕` close button to OAuth popup dialog in `PeachWebView.android.kt`.
    - Verified compilation (`:app:androidApp:assembleDebug`, `BUILD SUCCESSFUL in 1m 18s`) and unit tests (`:app:shared:jvmTest`, `BUILD SUCCESSFUL in 9s`).
  - Independent Multi-Agent Review Remediation (`v5.1.1`):
    - Subagent 1 (Privacy & WebKit Security) Remediation:
      - Constrained `GOOGLE_AMP_REGEX` in `UrlSanitizer.kt` to genuine Google ccTLDs (`(?:[a-z]{2,3}(?:\.[a-z]{2})?)`), blocking open redirect/phishing bypasses like `google.evil.com/amp/s/`. Added negative unit tests in `UrlSanitizerTest.kt`.
      - Hardened cookie shredding in `PlatformSession.android.kt` for RFC 6265bis `__Host-` and `__Secure-` cookies (added required `; Secure` flag and omitted `Domain` on `__Host-` cookies).
      - Synchronized cookie removal callback with process termination in `exitBrowserApp()`.
      - Enabled farbling inside subframes/iframes in `farbling.bundle.js` (Android & iOS).
      - Set `setSupportMultipleWindows(false)` on OAuth `popupWebView` in `PeachWebView.android.kt` so auxiliary links (`target="_blank"`) navigate inside the popup without dead clicks.
      - Updated `currentMainFrameHost` immediately in `handleUrlLoading` on main frame redirects.
    - Subagent 2 (Architecture & Concurrency) Remediation:
      - Removed conflicting external `audioFocusManager.requestAudioFocus()` from `MainActivity.kt`, allowing Chromium's native audio engine to retain uninterrupted focus.
      - Synchronized `acquireLocks()` and `releaseLocks()` inside `updateMediaSessionAndNotification()` in `PeachMediaService.kt` for lock-screen/notification media actions.
      - Made tab closure atomic in `BrowserViewModel.kt:CloseTab` in a single `_state.value.copy(...)` update, preventing Compose recomposition with stale active tab IDs and eliminating zombie WebView memory leaks in `AndroidTabWebViewPool`.
      - Guarded `BrowserViewModel.kt:UpdateTabNavState` with state equality checks to eliminate unnecessary recompositions on SPA hash updates.
      - Updated `proguard-rules.pro` with `-keepattributes *Annotation*` and `-keepclasseswithmembers` to preserve `@JavascriptInterface` on bridge objects under R8 minification.
      - Verified compilation (`:app:androidApp:assembleDebug`, `BUILD SUCCESSFUL in 52s`) and unit tests (`:app:shared:jvmTest`, `BUILD SUCCESSFUL in 41s`).
  - YouTube In-Stream Video Ad Neutralizer & Mobile Feed Ad Removal Upgrade:
    - Root Causes Resolved:
      1. On `m.youtube.com`, feed and recommendation sponsored items use mobile custom tags (`ytm-*`), which were not matched by legacy desktop `ytd-*` selectors.
      2. YouTube manifests fetched from `/youtubei/v1/player` schedule ad breaks before playback begins, introducing a pre-roll buffering delay ("subtle pause") before DOM ad-skip scripts could react.
    - Full-Stack Ad Neutralization Engine:
      - Mobile YouTube Cosmetic CSS: Added all `ytm-` mobile YouTube selectors to `COSMETIC_STYLES` in `privacy_shield.bundle.js` (`androidApp` & `iosApp`): `ytm-promoted-sparkles-web-renderer`, `ytm-promoted-sparkles-text-search-renderer`, `ytm-companion-ad-renderer`, `ytm-single-item-companion-ad-renderer`, `ytm-ad-slot-renderer`, `ytm-in-feed-ad-layout-renderer`, `ytm-promoted-item-renderer`, `ytm-statement-banner-renderer`, `ytm-banner-promo-renderer`, `ytm-mealbar-promo-renderer`, `ytm-paid-content-overlay-renderer`, `[data-ad-id]`, `[data-ad-impressions]`, `.sparkles-light-cta`, `.companion-ad-container`.
      - Network JSON Layer Interception: Implemented `setupYouTubePayloadInterceptor()` patching `window.fetch` and `XMLHttpRequest.prototype` to intercept `/youtubei/v1/player` and `/youtubei/v1/next`. Strips `adPlacements`, `adSlots`, `playerAds`, and `adBreakHeartbeatParams` so the player never schedules or buffers ad breaks, eliminating pre-roll ads and pre-roll pauses.
      - Inline Bootstrap Interception: Attached property getters/setters on `window.ytInitialPlayerResponse` and `window.ytInitialData` at `DOCUMENT_START` to sanitize manifests on direct cold video loads.
      - Recursive Feed Cleaner: Recursively purges ad renderers from `/youtubei/v1/next` responses, eliminating sponsored cards from watch page recommendation feeds.
      - Real-Time Watchdog & Playback Safety: Added high-frequency watchdog with playback event listeners (`timeupdate`, `playing`, `loadedmetadata`), isolated strictly to video ads (never feed cards), with automatic `playbackRate` reset to 1.0x when ads finish.
      - Network-Level Request Blocking: Enhanced `AdBlocker.isAdRequest` in `PeachWebView.android.kt` matching `/youtubei/v1/player/ad_break`, `/get_midroll_info`, `/ptracking`, and `adformat` query parameters.
    - Verified compilation (`:app:androidApp:assembleDebug`, `BUILD SUCCESSFUL in 13s`) and unit tests (`:app:shared:jvmTest`, `BUILD SUCCESSFUL in 11s`).
  - Production YouTube Ad-Free & Pre-Roll Zero-Delay Engine Hardening (`v5.1.1`):
    - Resolved Root Causes of YouTube Ad & Pre-Roll Pause Leaks:
      1. Network Header Corruption in Fetch: In `privacy_shield.bundle.js`, constructing `new Response(JSON.stringify(cleaned), { headers: response.headers })` preserved `content-encoding: gzip/br` and `content-length` from compressed responses, triggering silent decompression failures in Blink and falling back to unstripped ad responses. Fixed by cloning headers and deleting `content-encoding` and `content-length`.
      2. Ad Break Array Emptiness: Replaced `delete json.adPlacements` with empty array assignments (`json.adPlacements = []`, `json.adSlots = []`, `json.playerAds = []`), preventing `TypeError` on `.length` in YouTube's minified player script.
      3. Mobile InnerTube Sponsored Recommendation Badging: Enhanced `isSponsoredItem()` in `stripAdsFromNextResponse` to inspect `badges` arrays for `"Sponsored"` and `BADGE_STYLE_TYPE_SPONSORED` across `compactVideoRenderer` and `videoWithContextRenderer`, and added `compactPromotedItemRenderer` and `compactPromotedVideoRenderer`.
      4. Mobile Recommendation CSS Selectors: Added `:has([aria-label*="Sponsored" i])`, `ytm-compact-promoted-item-renderer`, `ytm-compact-promoted-video-renderer`, and `.ytm-badge-and-byline-item-byline:has(.ad-badge)` to cosmetic stylesheet.
      5. False-Positive Path Matching in AdBlocker: Replaced over-broad `path.contains("/ad_")` with explicit `path.contains("/ad_break")` and `url.getQueryParameter("ad_type") != null`, preventing false-positive blocking of YouTube player modules that previously caused playback stalling.
    - Verified compilation (`:app:shared:jvmTest`, `BUILD SUCCESSFUL in 11s`), build & physical device installation (`:app:androidApp:installDebug` on `V2246 - 15`, `BUILD SUCCESSFUL in 1m 24s`).
- **2026-11-10 (v5.1.2 Hardening Pass)**:
  - Multi-Agent Comprehensive Security, Privacy, Ad-Block & Lifecycle Hardening (`fix-v5.1.2`, tag `v5.1.2`):
    - [SEC-CRIT-01] Per-Origin Hardware Sensor Authorization & Session-End Revocation:
      - Intercepted `onPermissionRequest` in `PeachWebView.android.kt` to present a native Material3 `AlertDialog` displaying the requesting host and sensors ("Camera and Microphone") with explicit "Allow for this session" / "Block" choices.
      - Integrated auto-revocation: volatile memory storage (`SessionPermissionManager`) cleared on tab navigation (`onPageStarted`), tab closure (`TabManager.remove`), app backgrounding (`AppBackgroundTracker.updateBackgroundState(true)`), and process termination.
    - [SEC-CRIT-02] Safe Browsable External Intent Parsing:
      - Replaced raw `Uri.parse` intent launching with `Intent.parseUri(url, Intent.URI_INTENT_SCHEME)` enforcing `CATEGORY_BROWSABLE`, clearing `component` and `selector`, verifying `resolveActivity`, and safely loading `browser_fallback_url` if external app is uninstalled.
    - [SEC-CRIT-03] OAuth Popup Header with Verified Host & TLS Lock Indicator:
      - Replaced static "Secure Sign-In" popup modal with a dynamic header displaying real domain host and TLS lock/warning icon, synchronized on `onPageStarted`, `onPageFinished`, and `onReceivedTitle`.
      - Stripped `X-Requested-With` header on popup WebView via `WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())` to prevent Google OAuth 403 blocks.
    - [SEC-HIGH-01] Cross-Origin Protection for `PeachNativeBridge`:
      - Guarded `onMediaStateChanged` and `onMediaMetadataUpdated` against empty/blank frames and validated host checks in `isShieldActive`, `isFarblingActive`, and `isSiteException` against `nativeWebView.url`'s top-level host.
    - [PRIV-HIGH-01] Ephemeral Session Data Shredding:
      - Enhanced `clearBrowserSession()` to invoke `dummyWv.clearCache(true)`, `dummyWv.clearFormData()`, and purge disk cache directories (`org.chromium.android_webview`, `WebView`).
      - Broadened `shredSiteData` to clear `www.` subdomains and subpaths.
    - [PRIV-HIGH-02] Farbler Session Entropy Salt & Uncapped Canvas Proxy:
      - Generated cryptographically secure session salt in Kotlin per app run, injected as `window.__PEACH_SESSION_SALT__`.
      - Removed artificial $64\times 64$ canvas size cap (supporting up to $1024\times 1024$), and proxied `HTMLCanvasElement.prototype.toDataURL` using Canvas 2D API for checksum-valid micro-jitter without Deflate corruption.
    - [PRIV-MED-01] Tracking Parameter Percent-Encoding Bypass Protection:
      - Added `decodePercent` in `UrlSanitizer.kt` to decode query parameter keys prior to checking blacklist and `utm_` prefixes.
    - [AD-HIGH-01] XHR JSON Interception Safe Handling:
      - Extracted `origResponseGetter` and `origResponseTextGetter` descriptors to avoid `InvalidStateError` when accessing `responseText` on `responseType === 'json'`.
    - [AD-HIGH-02] Video Ad Watchdog Audio Restoration:
      - Added `video.__peach_muted_for_ad` state tracking in `fastSkipAd` to restore `video.muted = false` as soon as ad playback ends.
    - [AD-HIGH-03] Main Video Skip Race Condition Prevention:
      - Restricted `currentTime` skipping strictly to videos with `duration <= 120s`, and removed `loadedmetadata` trigger to prevent transient skips on main video loads.
    - [ARCH-HIGH-01] Memory Leak Prevention in Tab Pool:
      - Dynamically unwrapped `(context as? MutableContextWrapper)?.baseContext` in `setDownloadListener` to prevent retaining destroyed `MainActivity` instances across screen rotations.
    - [ARCH-HIGH-02] Ghost Media Notification Removal:
      - Added `stopForeground(STOP_FOREGROUND_REMOVE)` and notification cancellation in `PeachMediaService.onDestroy()`.
    - [ARCH-MED-01] RFC 3986 URL Component Encoding:
      - Implemented full RFC 3986 query parameter encoding in `SearchEngineUtil.kt` preserving `#`, `&`, and special characters.
    - Graceful Exit: Replaced `Process.killProcess` with `activity.finishAffinity()`, and removed iOS `exit(0)`.
    - Skipped SearXNG & AI Chat companion modules per explicit directive.
    - Verified compilation (`:app:androidApp:assembleDebug`, `BUILD SUCCESSFUL in 1m 13s`) and unit tests (`:app:shared:jvmTest`, `BUILD SUCCESSFUL in 1m 7s`).
  - **Audio Focus & Media Notification Stabilization Pass (`v5.1.2`)**:
    - Addressed User Feedback & Diagnosed Two Primary Regressions:
      1. *Missing Active Media Notification*:
         - Root Cause: In commit `643be01`, `@JavascriptInterface` methods `onMediaStateChanged` and `onMediaMetadataUpdated` added a URL validation check calling `nativeWebView.url`. Because `@JavascriptInterface` runs on a background binder thread (`JavaBridge`), accessing `WebView.url` returned empty/null or threw a ThreadCheck exception. This triggered an early return before `post { browserViewModel.processIntent(...) }` could execute, preventing `SetAudioPlaying` and `UpdateMediaMetadata` from ever reaching the ViewModel. Consequently, `isAudioPlaying` remained false, and `MainActivity.observeMediaStateForPersistentNotification()` never started `PeachMediaService`.
         - Remediation: Removed the off-thread `nativeWebView.url` guard from both `@JavascriptInterface` handlers; dispatches `BrowserIntent.SetAudioPlaying` and `UpdateMediaMetadata` directly on the main Looper inside `post { ... }`.
         - Thread-Safe Bridge Host Resolution: Replaced off-thread `Uri.parse(nativeWebView.url).host` in `isShieldActive`, `isFarblingActive`, and `isSiteException` with the volatile `nativeWebView.currentMainFrameHost`.
         - Formatted Notification Artist Host: In `MainActivity.kt`, formatted fallback notification subtitle to clean capitalized host (e.g. "Youtube.com") rather than raw long URL string.
         - Clean Session Teardown on Top-Level Navigation: Added host-change check in `onPageStarted` in `PeachWebView.android.kt` to reset `SetAudioPlaying(false)` and `UpdateMediaMetadata("", "", "", false)` when navigating away to another website, cleanly dismissing obsolete media notifications.
      2. *Snapchat Audio Focus Interruption & Stuttering Loop*:
         - Root Cause: `background_playback.bundle.js` contained a legacy `pause` event listener that executed `setTimeout(() => { el.play(); }, 300)` whenever any pause event fired while `isAppBackgrounded()` was true. When Snapchat (or another app) played audio, Android OS revoked audio focus from Chromium, causing Chromium's internal media player to pause YouTube. 300ms later, the rogue script forced `el.play()`. Chromium rejected or immediately paused playback again because Snapchat held audio focus, triggering another `pause` event and scheduling another `setTimeout` in an infinite 300ms play-pause stuttering loop. This also corrupted Chromium's internal `mIsPausedByAudioFocus` flag, preventing Chromium's native `AudioFocusDelegate` from auto-resuming playback when Snapchat was closed.
         - Remediation: Completely removed the rogue 300ms `pause` listener from both Android and iOS asset bundles (`background_playback.bundle.js`). Chromium's native `AudioFocusDelegate` now handles `AUDIOFOCUS_LOSS_TRANSIENT` and `AUDIOFOCUS_GAIN` cleanly without DOM script interference, eliminating all stuttering and enabling seamless pause and resume.
    - Verified Compilation & Tests:
      - Shared unit tests: `:app:shared:jvmTest` (`BUILD SUCCESSFUL in 13s`).
      - Android Debug build: `:app:androidApp:assembleDebug` (`BUILD SUCCESSFUL in 1m 15s`).
      - Output artifact: `PeachBrowser/app/androidApp/build/outputs/apk/debug/androidApp-debug.apk` (43.5 MB).
  - **Comprehensive Multiplatform JUnit Test Suite Upgrade (`v5.1.2`)**:
    - Expanded test coverage from 1 single test file to 36 tests across 7 test suites:
      1. `SearchEngineUtilTest.kt` (9 tests): Validates DuckDuckGo, Brave, Google, Startpage, and Bing query generation, RFC 3986 percent-encoding of query strings (`#`, `&`, `+`, `=`, `?`, `/`, `%`), UTF-8 Unicode/emoji support (`🍑`), and `fromName` engine resolution with DuckDuckGo fallback.
      2. `MediaDetectorTest.kt` (3 tests): Hardened domain matching logic in `MediaDetector.kt` from broad substring `host.contains(it)` to strict boundary checks (`host == it || host.endsWith(".$it")`), preventing spoofing attacks (`notyoutube.com`, `youtube.com.attacker.org`, `fake-spotify.com`). Validates streaming domains across YouTube, YT Music, Spotify, Apple Music, Gaana, JioSaavn, Wynk, SoundCloud, Deezer, Pandora, and Bandcamp.
      3. `UrlSanitizerTest.kt` (9 tests): Added coverage for percent-encoded tracking parameters (`%75%74%6d_source=`, `%66%62%63%6c%69%64=`), preservation of legitimate parameters across mixed queries with URL fragments (`#results`), and edge cases.
      4. `SessionPermissionManagerTest.kt` (5 tests): Tests WebKit sensor mapping (`AUDIO_CAPTURE` -> `MICROPHONE`, `VIDEO_CAPTURE` -> `CAMERA`), strict tab/origin isolation, granular `revokeSitePermissions`, tab navigation auto-clear (`clearTabPermissions`), and global destruction shredding (`clearAllPermissions`).
      5. `ExternalLinkRouterTest.kt` (3 tests): Discovered and fixed an unbalanced parenthesis and punctuation bug in `ExternalLinkRouter.extractUrl` where links enclosed in parentheses or with trailing sentence punctuation (e.g. `(https://en.wikipedia.org/wiki/Kotlin_(programming_language)).`) had trailing delimiters attached. Implemented balanced bracket and sentence punctuation trimming.
      6. `BrowserMviStateTest.kt` (5 tests): Tests `SleepTimerState` countdown formatting (`15:00`, `00:45`, `01:05`), `SiteShieldConfig` security defaults, `DEFAULT_SITE_EXCEPTIONS` inclusion of critical AI/OAuth portals, `DownloadItem` progress calculation, and `MediaMetadataState` equality invariants.
    - Verified Test Execution:
      - `:app:shared:jvmTest`: 36 tests completed, 0 failed, 0 skipped (`BUILD SUCCESSFUL in 2m 7s`).
      - `:app:androidApp:assembleDebug`: `BUILD SUCCESSFUL in 19s`.
  - **Play Store Production Readiness, Silent YouTube Ad Neutralizer & Scaffolding Pass (`v5.1.3`)**:
    - Addressed User Feedback & Implemented Play Store Production Upgrades on Branch `fix-v5.1.3`:
      1. *Silent Ad-Free YouTube Playback (Eliminated 16x Fast-Forward Scrubbing Flashes)*:
         - Root Cause: Legacy `fastSkipAd` accelerated video ads to `playbackRate = 16.0`, exposing users to 100-300ms of flashing ad frames and audible glitches on screen before time-jumping.
         - Remediation: Removed `video.playbackRate = 16.0` entirely. Implemented instant visual blanking (`opacity: 0 !important; visibility: hidden !important; pointer-events: none !important;`) on ad video elements and containers (`.ad-showing video`, `.ad-interrupting video`, `.ytp-ad-player-overlay`), coupled with zero-noise instant muting (`video.muted = true; video.volume = 0;`) and programmatic skip (`currentTime = duration + 0.1`). When ads finish, opacity, visibility, and volume are cleanly restored. Users never see or hear ads.
      2. *Universal Sponsor & In-Feed Ad Observer*:
         - Added `setupUniversalSponsorObserver()` in `privacy_shield.bundle.js` with `MutationObserver` targeting `[aria-label*="Sponsored" i]`, `[data-text-ad]`, `[class*="sponsored" i]`, `[id*="sponsored" i]`, `div.uEec3`, `.ad-badge`, `.promoted-tweet`, and `ytd-rich-item-renderer:has(...)` across all websites.
         - Expanded `AdBlocker.AD_HOSTS` in `PeachWebView.android.kt` to cover leading mobile ad exchanges (`applovin.com`, `inmobi.com`, `media.net`, `unityads.unity3d.com`, `chartboost.com`, `vungle.com`, `ironsrc.com`, `adcolony.com`, `popads.net`, `propellerads.com`).
      3. *Resilient Site Exception & Redirect Handling*:
         - Implemented redirect loop detection cache (`redirectCountByOrigin` with a max threshold of 2 redirects per origin) in `PeachWebView.android.kt`, preventing infinite redirect loops on complex authenticated portals.
         - Added `isIntermediateRedirectOrAuth` pattern matching to collapse intermediary redirect chains (`/oauth`, `/callback`, `/sso`, `out.reddit.com`, `t.co/`, `l.facebook.com`) in `canGoBackSmartly()`.
         - Added graceful SSL error dialog (`onReceivedSslError`) with Proceed/Cancel options to prevent blank dead screens on self-signed or captive portal networks.
      4. *Rock-Solid Docked UI Scaffolding (`App.kt`)*:
         - Top omnibox address bar configured with `WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)`, guaranteeing that display cutouts and status bars never overlap or push the URL bar off-screen.
         - Added `isKeyboardOpen` tracking via `WindowInsets.ime.getBottom(...)` to dynamically hide the bottom navigation bar and prevent viewport compression while typing.
         - Zeroed `contentWindowInsets` on the parent `Scaffold` to eliminate nested padding anomalies.
      5. *Hardware Sensor Ephemeral Revocation & Queue*:
         - Introduced `pendingOriginPrompts` queue in `PeachWebView.android.kt` to prevent concurrent permission requests from clobbering each other.
         - Added `stopActiveMediaStreams()` in `AndroidTabWebViewPool` to immediately terminate active WebRTC audio/video tracks (`t.stop()`, `el.srcObject = null`) when the app is backgrounded.
    - Verified Compilation & Tests:
      - Shared unit tests: `:app:shared:jvmTest` (`BUILD SUCCESSFUL in 18s`, 36 tests passing).
      - Android Debug build: `:app:androidApp:assembleDebug` (`BUILD SUCCESSFUL in 1m 7s`).
      - Output APK: `PeachBrowser/app/androidApp/build/outputs/apk/debug/androidApp-debug.apk` (43.5 MB).





- **2026-11-24**:
  - **Google Play Store Production Release Packaging (`v5.2.0-playstore`)**:
    - Replaced all non-functional/dead-end AI UI to strictly comply with Google Play Minimum Functionality Policy:
      - Bottom Navigation Bar: Replaced `✨ Ask AI` button with a sleek, modern `➕ New Tab` button in `App.kt`. On-tap resets the controller, dispatches `BrowserIntent.AddTab("")`, and navigates to the landing page cleanly.
      - Menu: Removed `✨ Peach AI Settings` from Card 3 in `MenuOverlay.kt`.
      - Branding: Updated `LandingPage.kt` subtitle from `"AI Agentic Web Engine"` to `"Fast • Private • Ad-Free"`.
    - Android Build Configuration & ProGuard Optimization:
      - Updated `build.gradle.kts`: Bumped `versionCode = 520` and `versionName = "5.2.0"`.
      - Configured production release signing config with fallback to debug signing for automated local validation.
      - Hardened `proguard-rules.pro` with explicit rules preserving `PeachNativeBridge` `@JavascriptInterface`, Compose Multiplatform, SQLDelight database entities, and Koin dependency injection.
    - Play Store Legal & Privacy Documentation:
      - Authored comprehensive `PRIVACY_POLICY.md` ready for Google Play Console submission detailing zero telemetry, client-side ad-blocking, ephemeral camera/mic sensor usage (`SessionPermissionManager.kt`), and automatic session shredding on exit.
    - Verified Build & Compilation:
      - `:app:shared:jvmTest`: 36 tests completed, 0 failed, 0 skipped (`BUILD SUCCESSFUL in 48s`).
      - `:app:androidApp:bundleRelease`: Generated signed Android App Bundle (`.aab`) at `app/androidApp/build/outputs/bundle/release/androidApp-release.aab` (52.2 MB).
      - `:app:androidApp:assembleRelease`: Generated signed release APK at `app/androidApp/build/outputs/apk/release/androidApp-release.apk` (44.0 MB).
