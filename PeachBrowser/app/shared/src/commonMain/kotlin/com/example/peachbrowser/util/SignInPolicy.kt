package com.example.peachbrowser.util

/**
 * Local decision tree for navigation only. No branch of this model confers trust, grants
 * storage access, or exempts a resource from the network filter. Never store parameter values.
 */
object SignInPolicy {
    enum class Page(val preserveUrl: Boolean) {
        ORDINARY(false), FORM(false), HANDOFF(true), CALLBACK(true), VERIFICATION(true)
    }

    private val providers = setOf(
        "accounts.google.com", "appleid.apple.com", "login.microsoftonline.com", "login.live.com",
        "auth.openai.com", "auth0.com", "okta.com", "clerk.com", "clerk.accounts.dev"
    )
    private val steps = setOf(
        "login", "log-in", "sign-in", "signin", "signup", "sign-up", "register", "registration",
        "auth", "authenticate", "authorize", "oauth", "oauth2", "sso", "saml", "saml2", "oidc",
        "mfa", "2fa", "otp", "verify-email", "verify_email", "magic-link", "reset-password",
        "password-reset", "passkey", "webauthn", "signin-oidc", "one-time-registration",
        "create-account", "createaccount", "candidatelogin", "candidate-login", "applicantlogin",
        "newregistration", "new-registration", "verifyotp", "verify-otp", "forgotpassword"
    )
    private val tokens = setOf("access_token", "id_token", "refresh_token", "samlresponse")
    private val continuation = setOf("token", "ticket", "state", "nonce", "code", "flow", "execution", "session_code")

    private fun hashRoute(fragment: String): String =
        fragment.removePrefix("!").takeIf { it.startsWith('/') }.orEmpty()

    // A hash router can put a whole registration flow in one document. Ordinary
    // section anchors should still collapse when navigating back.
    internal fun isSignInRouteChange(current: String, previous: String): Boolean {
        val from = hashRoute(current.substringAfter('#', ""))
        val to = hashRoute(previous.substringAfter('#', ""))
        if (from == to) return false
        return (from.isNotEmpty() && classify(current) != Page.ORDINARY) ||
            (to.isNotEmpty() && classify(previous) != Page.ORDINARY)
    }

    fun classify(url: String): Page {
        val parsed = UrlSanitizer.parseUrl(url) ?: return Page.ORDINARY
        val path = parsed.path
        val fragment = url.substringAfter('#', "")
        val route = hashRoute(fragment).substringBefore('?').lowercase()
        val segments = (path + route).split('/').map {
            it.substringBefore(';').removeSuffix(".aspx").removeSuffix(".php").removeSuffix(".jsp").removeSuffix(".html")
        }
        val form = segments.any { it in steps }
        val callback = "callback" in segments || "signin-oidc" in segments || "/oauth2/code/" in path
        val keys = mutableSetOf<String>()
        fun key(pair: String) {
            val name = pair.substringBefore('=')
            if (name.length <= 72) keys.add(UrlSanitizer.decodePercent(name).lowercase())
        }
        parsed.queryParams.forEach(::key)
        if ('=' in fragment) fragment.substringAfter('?').split('&').forEach(::key)
        return when {
            parsed.host == "challenges.cloudflare.com" || path.startsWith("/cdn-cgi/challenge-platform/") ||
                keys.any { it.startsWith("__cf_chl_") } -> Page.VERIFICATION
            keys.any { it in tokens } || (("code" in keys || "error" in keys) && ("state" in keys || callback)) ||
                ("wresult" in keys && "wa" in keys) -> Page.CALLBACK
            "samlrequest" in keys || ("client_id" in keys && ("response_type" in keys || "redirect_uri" in keys)) ||
                ((form || callback) && keys.any { it in continuation }) ||
                (parsed.host == "github.com" && path.startsWith("/login/oauth")) ||
                providers.any { parsed.host == it || parsed.host.endsWith(".$it") } -> Page.HANDOFF
            form || callback -> Page.FORM
            else -> Page.ORDINARY
        }
    }
}

/**
 * Owned by one WebView. Preserve an automatic, otherwise opaque provider step or return
 * trip without replaying it as a fresh GET. Keep just two HTTPS origins, never URLs.
 */
internal class SignInJourney(private val elapsedMillis: () -> Long) {
    private var previous: String? = null
    private var start: String? = null
    private var provider: String? = null
    private var deadline = 0L
    private var remaining = 0
    var isSignInContinuation = false
        private set

    private fun origin(url: String): String? {
        if (!url.startsWith("https://", true) || !UrlSanitizer.isWebUrl(url)) return null
        return url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            .lowercase().removeSuffix(":443")
    }

    fun reset() {
        previous = null
        start = null
        provider = null
        remaining = 0
        isSignInContinuation = false
    }

    private fun active() = remaining > 0 && elapsedMillis() < deadline
    private fun continuesAt(origin: String) = active() && (origin == provider || origin == start)

    fun onPageStarted(url: String) {
        val here = origin(url) ?: return reset()
        val page = SignInPolicy.classify(url)
        // Capture the decision at document start. A return can end the journey before
        // onPageFinished decides whether to record this document in browsing history.
        val continuation = page == SignInPolicy.Page.ORDINARY && continuesAt(here)
        when {
            page == SignInPolicy.Page.CALLBACK -> reset()
            page != SignInPolicy.Page.ORDINARY -> {
                if (!active()) {
                    // A form reached from search belongs to the portal itself. Only a
                    // direct provider handoff needs to use the preceding page as its origin.
                    start = if (page == SignInPolicy.Page.FORM) here else previous ?: here
                    deadline = elapsedMillis() + 5 * 60_000L
                    remaining = 12
                }
                provider = here
                remaining--
            }
            active() && here == provider -> remaining--
            else -> reset()
        }
        isSignInContinuation = continuation
        previous = here
    }

    fun preserveNavigation(url: String, gesture: Boolean, redirect: Boolean): Boolean {
        val target = origin(url) ?: return false
        if (gesture && !redirect) {
            remaining = 0
        }
        if (redirect || SignInPolicy.classify(url).preserveUrl) return true
        return continuesAt(target)
    }
}
