# Peach Browser — Kotlin Multiplatform

Minimal, private, ad-free browser targeting Android (primary), with iOS and Desktop (JVM) targets.

## Modules

- `/app/androidApp` — Android entrypoint, foreground media service, adaptive icons, and release config.
- `/app/shared` — Shared Compose Multiplatform UI, MVI state (`BrowserViewModel`), SQLDelight database, URL sanitizer, and platform WebView implementations.
- `/app/iosApp` — iOS host project and WKWebView JS bundles.
- `/app/desktopApp` — Desktop Compose entrypoint (WebView placeholder).
- `/core` — Shared multiplatform core module.

## Commands

Run from `PeachBrowser/`:

- Unit tests: `./gradlew :app:shared:jvmTest`
- Debug APK: `./gradlew :app:androidApp:assembleDebug`
- Release AAB (requires signing keystore):
  ```bash
  ./gradlew :app:androidApp:bundleRelease \
    -PPEACH_KEYSTORE_FILE=/path/to/release.jks \
    -PPEACH_KEYSTORE_PASSWORD=... \
    -PPEACH_KEY_ALIAS=... \
    -PPEACH_KEY_PASSWORD=...
  ```
- Local unpublishable release build test: append `-PPEACH_ALLOW_DEBUG_SIGNING=true`.
