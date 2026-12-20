# Privacy Policy — Peach Browser

**Effective Date:** December 20, 2026  
**Application:** Peach Browser for Android

Peach Browser is built to browse the web privately with minimal local state and zero tracking telemetry.

## 1. Data Collection & Telemetry
- **No analytics or crash SDKs:** Peach Browser does not bundle third-party tracking or analytics libraries.
- **No accounts required:** Browse immediately without signing up.
- **Direct search:** Queries go directly from your device to the search engine you choose (DuckDuckGo, Brave Search, Startpage, Google, or Bing).

## 2. Camera & Microphone Permissions
- **On demand only:** `CAMERA` and `RECORD_AUDIO` are requested only when a website initiates a call or media capture session and after both OS and per-site confirmation.
- **In-memory only:** Grants live in RAM (`SessionPermissionManager`) and are cleared when you navigate away, close the tab, move the app to the background, or exit. Nothing is written to disk.

## 3. Session Clearing
- When **Clear Session on Exit** is enabled (default), exiting Peach Browser clears cookies, WebStorage, and WebView cache.
- Android cloud backups are disabled (`android:allowBackup="false"`), so browsing history and bookmarks stay on your device.

## 4. Shields & Filtering
- Ad/tracker blocking, third-party cookie blocking, mixed-content blocking, query-parameter stripping, and per-session canvas/audio noise all run locally on your device.
- You can pause shields per site or enable Compatibility Mode for login, signup, and verification flows.

## 5. Background Media Playback
- When playing audio or video with the screen off or app minimized, a foreground service (`FOREGROUND_SERVICE_MEDIA_PLAYBACK`) keeps playback alive and shows standard media notification controls. It stops when playback ends or the sleep timer expires.

## 6. Permissions Summary

| Permission | Purpose | Persistence |
|---|---|---|
| `INTERNET` | Load websites you open. | None |
| `CAMERA` | Video calls on approved origins. | RAM only (cleared on exit/nav) |
| `RECORD_AUDIO` | Voice calls on approved origins. | RAM only (cleared on exit/nav) |
| `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Background media playback and controls. | Stops when playback stops |
| `WAKE_LOCK` | Keep audio playing while screen is off. | Released when playback stops |
| `POST_NOTIFICATIONS` | Media controls and download status. | OS standard |

## 7. Contact
- **Source:** https://github.com/mohitantil/Peach_Browser
