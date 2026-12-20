# Privacy Policy — Peach Browser

**Effective Date:** December 20, 2026  
**Application:** Peach Browser for Android

Peach Browser is a minimalist, ad-free web browser designed for local-only privacy protection and isolated browsing sessions.

## 1. Data Collection & Telemetry
- **No ads, analytics, or AI features:** Peach Browser does not bundle advertising SDKs, third-party analytics, crash telemetry, or AI assistants.
- **No accounts required:** Browse without signing in or creating an account.
- **Direct search:** Search queries are sent directly from your device to the search engine you choose (DuckDuckGo, Brave Search, Startpage, Google, or Bing).

## 2. Camera & Microphone Permissions
- **On demand only:** `CAMERA` and `RECORD_AUDIO` are requested only when a website initiates a call or media capture request and only after both in-app per-site confirmation and the Android OS permission dialog.
- **In-memory session grants:** Approved sensor permissions are stored strictly in volatile RAM (`SessionPermissionManager`) and are never persisted to disk or database. They are revoked immediately inside the app when you navigate to another page, close the tab, move the app to the background, or exit. Active `MediaStream` tracks are stopped and sensor-holding WebViews are reset so sites cannot retain background access.
- **Android OS revocation semantics (API 33+ vs. API 30–32):**
  - **Android 13+ (API 33 and above):** Peach Browser calls `Context.revokeSelfPermissionsOnKill` for granted `CAMERA` and `RECORD_AUDIO` permissions. Android executes OS-level revocation asynchronously when all processes belonging to the app terminate (for example, when swiping the app from Recents, force-stopping, or OS process reclamation), not while the Linux process remains cached in RAM. While the app process stays alive in RAM, in-memory `SessionPermissionManager` revocation and WebView reset ensure the site must ask again on every revisit or new tab.
  - **Android 11–12 (API 30–32):** Android does not provide `revokeSelfPermissionsOnKill` below API 33. On these OS versions, OS-level runtime grants are controlled via Android system settings (or Android's "Only this time" one-time grant), while Peach Browser's in-memory `SessionPermissionManager` and WebView reset continue to enforce per-site, per-session confirmation inside the browser.

## 3. Fresh-Session Isolation & Clearing
- When **Clear Session on Exit** is enabled (default) or **Private Mode** is active:
  - On cold startup, Peach Browser deletes Chromium WebView profile and cache directories before initializing any WebView so every launch begins with a clean state.
  - On exit, task removal from Recents, or selecting **Clear Browsing Data Now**, Peach Browser clears cookies, WebStorage, form data, HTTP authentication credentials, and WebView caches.
- Android cloud backups (`android:allowBackup="false"`) and device-to-device data extraction are disabled (`backup_rules.xml`, `data_extraction_rules.xml`), so local bookmarks and history never leave your device.

## 4. Shields & Local Filtering
- Ad/tracker blocking, third-party cookie blocking, mixed-content blocking, tracking query-parameter stripping (`utm_*`, `fbclid`, `gclid`, `si`, etc.), and per-session Canvas/AudioBuffer fingerprint noise execute strictly on your device.
- You can toggle Privacy Shield globally or per site, or add Compatibility Mode exceptions for login, signup, and verification flows.

## 5. Background Media Playback
- When playing audio or video with the screen off or the app minimized, a foreground service (`FOREGROUND_SERVICE_MEDIA_PLAYBACK`) keeps playback active and displays standard OS media controls. It stops when playback ends or the sleep timer expires.
- `POST_NOTIFICATIONS` is requested only when needed for media playback, downloads, or active sensor indicators.

## 6. Permissions Summary

| Permission | Purpose | Persistence |
|---|---|---|
| `INTERNET` | Load websites you open. | None |
| `CAMERA` | Video calls on approved origins. | RAM only in-app; OS `revokeSelfPermissionsOnKill` on API 33+ process kill |
| `RECORD_AUDIO` | Voice calls on approved origins. | RAM only in-app; OS `revokeSelfPermissionsOnKill` on API 33+ process kill |
| `MODIFY_AUDIO_SETTINGS` | Audio routing during active WebRTC calls. | Session only |
| `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Background media playback and controls. | Stops when playback stops |
| `WAKE_LOCK` | Keep audio playing while screen is off. | Released when playback stops |
| `POST_NOTIFICATIONS` | Media controls, downloads, and active sensor notice. | OS standard |

## 7. Source & Contact
- **Source Repository:** https://github.com/mohitantil/Peach_Browser
