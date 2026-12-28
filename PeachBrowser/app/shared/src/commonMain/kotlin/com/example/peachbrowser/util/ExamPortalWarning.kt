package com.example.peachbrowser.util

/**
 * A spelling warning, never a trust list. No effect on TLS, site permissions or cookies.
 * Only consider hostname labels. An article, search or redirect parameter mentioning an
 * exam must not trigger the warning. Vendors can legitimately have different addresses.
 */
object ExamPortalWarning {
    enum class Portal(val domain: String, val topic: String, vararg val brands: String) {
        NTA("nta.ac.in", "National Testing Agency", "nta", "neet", "jeemain", "cuet", "ugcnet"),
        RRB("rrbapply.gov.in", "Railway Recruitment Board", "rrb", "rrbapply"),
        SSC("ssc.gov.in", "Staff Selection Commission", "ssc"),
        UPSC("upsc.gov.in", "Union Public Service Commission", "upsc", "upsconline");

        val searchUrl get() = SearchEngine.DUCKDUCKGO.buildSearchUrl("$topic site:$domain")
    }

    data class Warning(val destination: String, val portal: Portal?, val isSignIn: Boolean) {
        val message: String get() {
            val guidance = if (portal != null) "Start at ${portal.domain} to verify this link." else "Check the official portal first."
            return "Check the address · $destination\n$guidance Don’t enter passwords or OTPs until you’re sure."
        }

        fun lookupTopic(enabled: Boolean, privateMode: Boolean): Portal? =
            portal?.takeIf { enabled && !privateMode && isSignIn }
    }
    private val names = setOf("login", "apply", "exam", "exams", "result", "results", "online",
        "gov", "nic", "india", "portal", "registration", "admitcard", "recruitment")
    private val separators = Regex("[.-]")
    private val officialSuffixes = listOf("gov.in", "nic.in", "nta.ac.in")

    // Bounded one-edit comparison includes missing letters and transposed neighbours.
    private fun closeTo(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        val i = a.commonPrefixWith(b).length
        if (i == minOf(a.length, b.length)) return true
        if (a.length > b.length) return a.drop(i + 1) == b.drop(i)
        if (b.length > a.length) return a.drop(i) == b.drop(i + 1)
        return a.drop(i + 1) == b.drop(i + 1) ||
            (i + 1 < a.length && a[i] == b[i + 1] && a[i + 1] == b[i] && a.drop(i + 2) == b.drop(i + 2))
    }

    fun assess(url: String): Warning? {
        if (!UrlSanitizer.isWebUrl(url)) return null
        val host = UrlSanitizer.extractRawHost(url)
        val authority = url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        val standardHttps = url.startsWith("https://", true) && (':' !in authority || authority.endsWith(":443"))
        if (standardHttps && officialSuffixes.any { host == it || host.endsWith(".$it") }) return null
        val labels = host.take(255).split(separators)
        val portal = Portal.entries.firstOrNull { entry ->
            closeTo(host.removePrefix("www."), entry.domain) || labels.any { label ->
                val word = label.trimEnd { it in '0'..'9' }
                word in entry.brands || entry.brands.any { brand ->
                    (word.startsWith(brand) && word.removePrefix(brand) in names) ||
                        (brand.length >= 6 && closeTo(word, brand))
                }
            }
        }
        val imitatesGovernment = ".gov.in." in ".$host." || ".nic.in." in ".$host."
        if (portal == null && !imitatesGovernment) return null
        val destination = if (host.length > 62) "…" + host.takeLast(61) else host
        return Warning(destination, portal, SignInPolicy.classify(url) == SignInPolicy.Page.FORM)
    }
}
