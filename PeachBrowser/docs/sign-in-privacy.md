# Sign-in privacy in Peach

## What changes during sign-in

Peach uses a local decision tree. The model uses the HTTPS origin, path segments, parameter names and navigation events. It needs no downloaded weights, training set, form values, message contents or cookie contents. Recognition grants no site permissions.

| Signal | Action |
| --- | --- |
| Ordinary page or login link | Strip known marketing keys when tracking protection is on. Leave form submissions to the engine. |
| OAuth, OIDC, SAML, WS-Federation, magic link or challenge handoff | Preserve the original navigation, encoding, query order and fragment. Keep recognized sign-in pages out of new history entries. |
| Automatic continuation in an Android tab | Keep the relying party and provider origins in memory. Preserve an opaque same-origin or return step for up to 12 document starts or five minutes. Omit those steps from session and saved browsing history. A fresh gesture, callback or unrelated ordinary page ends the carryover. A new recognized step can start a new flow. |
| Registration steps in the same document | On Android, Back can return from an OTP screen to the preceding form on sites that use `#/` or `#!/` routes. Ordinary section links still collapse. |
| Verification frame | Leave the browser APIs alone in the designated HTTPS frames and blank bootstrap documents. Keep native network and cookie rules in effect. |
| In-page security code | Leave a connected verification canvas inside a matching form alone. Continue to protect other canvases on the page. |
| Unknown site using sign-in words | Apply the same cookie policy, transport checks, tracker filtering and permission checks as anywhere else. |

Android uses native popup transport only after a gesture. This preserves the opener relationship and lets the provider use first-party cookies at its own top-level origin. The popup gets its own address display and resource filter. It does not inherit a third-party cookie grant from its opener. Private mode forbids third-party cookies. Compatibility exceptions no longer grant them. Upgrades remove the old automatically included provider domains from the saved exception list and keep other additions. Users can add an exception again explicitly.

The [Android cookie switch](https://developer.android.com/reference/android/webkit/CookieManager#setAcceptThirdPartyCookies(android.webkit.WebView,%20boolean)) is per WebView. Peach cannot select arbitrary server cookies by purpose. It does not turn the switch on for an embedded provider or replay POSTs. [Android navigation callbacks](https://developer.android.com/reference/android/webkit/WebViewClient) leave redirects under engine control. OAuth state must be returned unchanged under [RFC 6749](https://www.rfc-editor.org/rfc/rfc6749#section-4.1.2).

Peach keeps DOM storage and JavaScript available unless the user blocks scripts. [Cloudflare’s mobile guidance](https://developers.cloudflare.com/turnstile/get-started/mobile-implementation/) requires consistent browser APIs and network access. The site and Cloudflare decide whether interaction is required. Peach never solves, clicks, retries or fabricates challenges. [Embedded browser support varies](https://developers.cloudflare.com/cloudflare-challenges/reference/supported-browsers/), and [Google restricts embedded OAuth](https://developers.google.com/identity/protocols/oauth2/policies). A provider that requires unpartitioned third-party cookies or rejects WebViews can still decline a login.

Android clears session state on exit by default and also cleans the profile before a fresh process starts. Switching to an OTP app keeps the session. Clearing cookies removes the local login and does not revoke sessions on a provider’s servers. iOS uses a shared [nonpersistent WebKit store](https://developer.apple.com/documentation/webkit/wkwebsitedatastore) for the running session. Android popup handling and background lookups are Android-specific. Desktop still has a placeholder WebView.

## Lookalike warnings

The warning compares hostnames locally, including near spellings, embedded official-looking suffixes and exam names. It ignores mentions in article paths and search terms. It is a hint to verify an address, never a certificate of authenticity. Some legitimate application vendors use other domains, and deceptive sites without recognizable names can go undetected.

| Authority | Published starting point | Flow used for test fixtures |
| --- | --- | --- |
| NTA | [NTA exam directory](https://nta.ac.in/ContactUs) | [Application number, password, CAPTCHA and OTP](https://nta.ac.in/Download/Notice/Notice_20260527222829.pdf) |
| RRB | [RRB Apply](https://www.rrbapply.gov.in/) | [Account creation and repeat sign-in](https://www.rrbcdg.gov.in/uploads/2025/07-NTPCUG/072025NTPCUG-ApplicationFAQs.pdf) |
| SSC | [SSC](https://ssc.gov.in/) | [Multi-step one-time registration](https://ssc.gov.in/candidate-portal/one-time-registration/home-page/) |
| UPSC | [UPSC](https://upsc.gov.in/) | [Registered mobile, OTP and registration number](https://www.upsc.gov.in/about-us/divisions/examination/) |

The **Check exam portal lookalikes** setting controls optional DuckDuckGo corroboration. On Android it defaults on for nonprivate tabs. A suspected lookalike must also have a sign-in or registration route. Only a fixed public authority name is submitted. No visited URL, typed text, referrer, browser cookies or arbitrary search term goes into this request. DuckDuckGo sees the network address and topic. The test for a match accepts only a single HTTPS official website field matching the locally recorded root or its www form. An empty, conflicting or malformed result leaves the local warning unchanged. The request is bounded, skips redirects and runs off the UI thread. Results, including failures, are cached once per authority per session. The manual search button opens an ordinary [DuckDuckGo search](https://duckduckgo.com/) for the fixed name and official domain in a new tab.

## Verification

Run these commands from the PeachBrowser directory. Use an empty emulator for the connected test because it resets the app session.

```powershell
.\gradlew.bat :app:shared:jvmTest :app:androidApp:testDebugUnitTest :app:androidApp:assembleDebug
node --test tests/*.test.cjs
.\gradlew.bat :app:androidApp:connectedDebugAndroidTest
```

The connected tests exercise a synthetic portal, a gesture-opened provider popup and a return to the first origin. They check first-party state, cookie isolation, shield injection, the opener’s OTP step, Back between registration steps and session cleanup. No real exam account or production challenge is needed.

### Live check on December 28, 2026

On a temporary Android 16 emulator, a one-off test created a dummy user through the [Contact List practice site](https://thinking-tester-contact-list.herokuapp.com/) API using a random [YOPmail](https://yopmail.com/en/about) address. Peach submitted the actual login form and reached the contact list with its logout button. Third-party cookies stayed blocked. The test deleted that account and received HTTP 200. The practice site did not require inbox verification. No live-account code is part of the regression suite.

The DuckDuckGo answer for the Staff Selection Commission named a domain outside the published SSC portal. This is why the model never accepts an arbitrary search destination. Official portals and interactive Cloudflare challenges were not tested with live credentials.
