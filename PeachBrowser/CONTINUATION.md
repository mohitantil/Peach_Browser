# Peach Browser continuation · 29 December 2026

Work in `PeachBrowser/` on `feature/adaptive-signin-privacy`. The user requested implementation of all eight essentials, a visible shield beside the top address field with per-site privacy and login lifetimes, the WebKit upgrade, and project notes to survive interruptions. Keep the original session privacy defaults. No publishing, release signing or phone data resets were requested.

## Resume here first

The browser upgrades, Kotlin sources and tests are part of this changeset. No release has been made for this batch. Check `git status --short` and `git log -1 --oneline` before resuming. Keep the pre-existing `Peach-Play-5.2.1/` export directory separate.

The Android 16 PeachChecks emulator uses Google WebView 133.0.6943.137. It has no alternative provider installed. The Android host test simulates missing multi-profile and browsing-data deletion support. A second WebView provider remains untested on-device. iOS and desktop have no isolated profile implementation. Android-specific upload, download and print work has not been ported to iOS. No external credentials are needed for tests.

## Implementation checklist

Checked means implemented. Device coverage is described separately below.

- [x] Update AndroidX WebKit from 1.11.0 to 1.18.0. Android metadata and shared Android compilation passed after the bump. Gate newer features on installed provider support.
- [x] Persistent Light, Dark and AMOLED themes and website text size. Reviewed all three settings screens and system bars. Verified 135% text zoom and return to 100%. MainActivity mirrors the Compose theme to Android so [WebView can select the site's color scheme](https://developer.android.com/develop/ui/views/layout/webapps/dark-theme). A synthetic HTTPS page verified that `prefers-color-scheme` changed to dark in AMOLED and back to light when the same tab returned from Settings.
- [x] Per-tab desktop site and Save page as PDF. Checked desktop and mobile user agents, the menu switch and the Android print flow. Saved a one-page 32,776-byte PDF of the offline error page for `preview.invalid` and checked the PDF header and end marker.
- [x] Session-only reopening excludes private and sign-in pages. JVM tests cover the limit, session resets and exclusions. Compose tests select an open tab from Home and a bookmark from the address field.
- [x] Address-bar shield, independent ad, tracker, cookie and fingerprint controls, tab, browser and manual login lifetimes and site clearing. Verified that a domain cookie stays isolated from a www sibling in the same tab. Keep the sheet title, Done button and host visible as the options scroll.
- [x] Android file picker. Selected a temporary text file through DocumentsUI and read its contents from a synthetic HTTPS page. Checked cancellation on picker dismissal, navigation and tab changes.
- [x] Generated and authenticated downloads. Verified an immediately revoked PDF blob, an authenticated receipt with synthetic data and deletion of a pending MediaStore row after navigation. The host tests cover matching HTTPS origins, ports, blob URLs and invalid targets. Never send session cookies to DownloadManager or other origins.

## Important implementation details

- BrowserMvi, BrowserViewModel, LocalSuggestions, LocalMatches, App, ShieldSheet and PeachTheme hold the shared UI and session logic. Reopen is capped at 10 pages, stored in memory and excludes private and sign-in flows.
- The shield distinguishes the browser default from an explicit host lifetime, even when the two expire at the same time. A subdomain can enable shields independently of a disabled parent rule. Returning Home preserves a tab's temporary login. Replacing that Home tab with a reopened page retires the old profile.
- SiteProfiles uses random WebView profile IDs. Manual hosts are exact HTTPS hosts, tab and browser IDs expire, private browsing uses separate temporary storage. Changing lifetime requires a fresh login. WebView 133 on the test emulator threw when getProfile was called for an unused ID, so check allProfileNames first. The app retains the old cold wipe when no saved profile exists. Keep privacy copy in Settings and PRIVACY_POLICY.md aligned.
- The first cold restart check lost a newly created persistent cookie despite passing an activity relaunch. MainActivity.onStop now flushes the individual cookie managers for manually remembered profiles used in this process. The two-process verification passed for both the cookie and local storage. See `build/precommit-restart-seed.log` and `build/precommit-restart-verify.log`.
- PageDisplay, PeachWebView.android, PeachNativeWebView and TabManager.android use guarded WebKit APIs for navigation, bounded in-memory renderer recovery, profile cache quotas and favicon control. PageFiles uses ACTION_OPEN_DOCUMENT. PageDownloads reads same-origin HTTPS and blob files in bounded chunks via the original page, rejects redirects and caps transfers at 64 MiB. Navigation cancels pending transfers. Public downloads still use DownloadManager.
- Keep direct file cleanup confined to cold startup before WebView initialization. Live cleanup uses WebStorageCompat or the older WebStorage and WebView cache APIs. Chromium can log cache index warnings during rapid profile changes. Check for application exceptions and verify the cookie and storage outcomes independently.

## Verification

Debug and test APK builds succeeded. The reports show 107 shared JVM, 50 shared Android host, 26 Android app unit and 19 Node tests passing. Shared test suites include some of the same multiplatform cases. Android lint reported 0 errors and 40 warnings for versions, API levels and launcher icons. The standalone document preview now dismisses its dialog if its renderer exits. The renderer failure path was checked by lint, without provoking a crash.

The latest run in `build/precommit-instrumentation.log` finished with 22 passed, 0 failed and 0 ignored. It covers pinning a login lifetime independently of the browser default and verifying cookie deletion when reopening a page replaces the Home tab. Two earlier attempts timed out during process startup under heavy emulator load. The same installed APKs completed the full suite after the load dropped.

The filtered `build/precommit-logcat.log` showed no SiteProfiles or clearOrdinarySite exceptions. WebView 133 logged four Chromium cache index reconstruction errors. No cookie, storage or download checks failed. Screenshots, logs and the test PDF are under the ignored `build/` directory.

From `PeachBrowser/`, run `.\gradlew.bat --no-configuration-cache :app:shared:jvmTest :app:shared:testAndroidHostTest :app:androidApp:testDebugUnitTest :app:androidApp:assembleDebug :app:androidApp:assembleDebugAndroidTest :app:androidApp:lintDebug`, `node --test tests/*.test.cjs` and `git diff --check`.

Use only the isolated PeachChecks Android 16 emulator. Tests clear the browser session. The vivo V2246 is a personal phone. Native iOS testing requires macOS.

1. Set `$env:ANDROID_AVD_HOME = "$PWD\.gradle\portal-test"` when launching the existing `PeachChecks` AVD. This run used port 5580 and the SDK in `$env:LOCALAPPDATA\Android\Sdk`. Wait for boot and verify `adb -s emulator-5580 emu avd name` returns `PeachChecks` before installing or testing.
2. Install the current debug and androidTest APKs using `adb -s emulator-5580 install -r -t` for each. Run `adb -s emulator-5580 shell am instrument -w -e peachScreens true com.example.peachbrowser.test/androidx.test.runner.AndroidJUnitRunner`. Inspect the test summary because adb can return success on test failures.
3. The optional screenshot flag writes test fixtures to `/sdcard/Android/data/com.example.peachbrowser/files/checks/`. Pull those images to the ignored `build/` directory for review.
4. For the process restart check, run just `-e class com.example.peachbrowser.SignInWebViewTest#rememberedLoginSurvivesRelaunch` with `-e peachRestart seed`, stop the Peach test app, then run the same method with `-e peachRestart verify`. The second invocation clears the test host.
