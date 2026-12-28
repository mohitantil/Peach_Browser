package com.example.peachbrowser.util

import com.example.peachbrowser.util.SignInPolicy.Page
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SignInPolicyTest {
    @Test
    fun formLinksLoseMarketingTagsButFunctionalHandoffsStayByteExact() {
        for (url in listOf(
            "https://exams.nta.ac.in/NEET/CandidateLogin.aspx",
            "https://www.rrbapply.gov.in/#/auth/create-account",
            "https://portal.example/#!/auth/create-account",
            "https://ssc.gov.in/candidate-portal/one-time-registration/home-page/",
            "https://upsconline.nic.in/login.php",
            "https://portal.example/VerifyOTP.jsp",
            "https://portal.example/sign-up"
        )) {
            assertEquals(Page.FORM, SignInPolicy.classify(url), url)
            if ('#' !in url) assertEquals(url, UrlSanitizer.sanitize("$url?utm_medium=ad"))
        }
        for (url in listOf(
            "https://id.example/step?SAMLRequest=raw%2B%3D&RelayState=a%26b&si=123&Signature=x",
            "https://portal.example/done?SAMLResponse=abc%2F&si=signed",
            "https://portal.example/done?%63ode=a&state=b&si=c#same",
            "https://portal.example/login?execution=step1&si=opaque",
            "https://portal.example/magic-link?token=123&si=456",
            "https://portal.example/welcome?si=42#access_token=example&state=x",
            "https://portal.example/a?wa=wsignin1.0&wresult=a&si=b",
            "https://portal.example/a?__cf_chl_tk=x&si=y"
        )) {
            assertTrue(SignInPolicy.classify(url).preserveUrl, url)
            assertEquals(url, UrlSanitizer.sanitize(url))
        }
        for (url in listOf("https://example.org/authors", "https://accounts.google.com.example.org/",
            "https://example.org/login-news?q=signup", "https://example.org/article?code=discount")) {
            assertEquals(Page.ORDINARY, SignInPolicy.classify(url))
        }
    }

    @Test
    fun registrationRoutesAreDistinctButOrdinaryAnchorsStillCollapse() {
        val site = "https://portal.example/"
        for (prefix in listOf("#/", "#!/")) {
            val form = "$site${prefix}auth/create-account"
            assertTrue(SignInPolicy.isSignInRouteChange("$site${prefix}auth/verify-otp", form))
            assertTrue(SignInPolicy.isSignInRouteChange("$site${prefix}done", form))
            assertFalse(SignInPolicy.isSignInRouteChange(form, form))
        }
        assertFalse(SignInPolicy.isSignInRouteChange("${site}login#terms", "${site}login#top"))
        assertFalse(SignInPolicy.isSignInRouteChange("$site#/news", "$site#/weather"))
    }

    @Test
    fun searchResultsAreNotTheReturnOriginForAPortalForm() {
        val tab = SignInJourney { 0L }
        tab.onPageStarted("https://search.example/results")
        tab.onPageStarted("https://apply.example/login")
        tab.onPageStarted("https://identity.example/oauth2?client_id=demo&response_type=code")
        assertTrue(tab.preserveNavigation("https://apply.example/finish?si=signed", false, false))
        assertFalse(tab.preserveNavigation("https://search.example/results?si=tracking", false, false))
        tab.onPageStarted("https://identity.example/continue?si=opaque")
        assertTrue(tab.isSignInContinuation)
        tab.onPageStarted("https://apply.example/finish?si=signed")
        assertTrue(tab.isSignInContinuation)
        assertFalse(tab.preserveNavigation("https://identity.example/continue", false, false))
        tab.onPageStarted("https://apply.example/news")
        assertFalse(tab.isSignInContinuation)

        // A direct handoff from a regular page must still remember the relying site.
        tab.reset()
        tab.onPageStarted("https://shop.example/basket")
        tab.onPageStarted("https://identity.example/oauth2?client_id=demo&response_type=code")
        assertTrue(tab.preserveNavigation("https://shop.example/finish?si=signed", false, false))
    }

    @Test
    fun onlyAutomaticSameOriginOrReturnStepsSurviveUntilCallback() {
        var clock = 0L
        val tab = SignInJourney { clock }
        val other = SignInJourney { clock }
        val opaque = "https://sso.example/continue?si=signed"
        tab.onPageStarted("https://apply.example/login")
        tab.onPageStarted("https://sso.example:443/oauth2?client_id=id&response_type=code")
        assertTrue(tab.preserveNavigation(opaque, false, false))
        assertTrue(tab.preserveNavigation("https://apply.example/final", false, false))
        assertFalse(other.preserveNavigation(opaque, false, false))
        assertFalse(tab.preserveNavigation("https://sso.example:8443/continue", false, false))
        assertFalse(tab.preserveNavigation("https://sso.example.invalid/continue", false, false))
        assertFalse(tab.preserveNavigation("https://sso.example@attacker.example/login", false, false))
        assertFalse(tab.preserveNavigation("http://sso.example/continue", false, true))
        tab.onPageStarted("https://apply.example/callback?code=c&state=s")
        assertFalse(tab.preserveNavigation(opaque, false, false))
        tab.onPageStarted("https://sso.example/registration")
        assertFalse(tab.preserveNavigation(opaque, true, false))
        tab.onPageStarted("https://sso.example/login")
        clock += 300001L
        assertFalse(tab.preserveNavigation(opaque, false, false))
        tab.onPageStarted("https://sso.example/login")
        repeat(12) { tab.onPageStarted(opaque) }
        assertFalse(tab.preserveNavigation(opaque, false, false))
        tab.onPageStarted("https://sso.example/login")
        tab.reset()
        assertFalse(tab.preserveNavigation(opaque, false, false))
    }

    @Test
    fun lookupRequiresAnExamLookalikeAndSignInContext() {
        for (url in listOf("https://ssc.gov.in/register", "https://www.rrbapply.gov.in/login",
            "https://exams.nta.ac.in/login", "https://upsconline.nic.in/login", "https://www.upsc.gov.in",
            "https://example.org/ssc.gov.in/login?next=https://nta.ac.in", "https://news.example/login",
            "https://assistant.example/article", "https://unrelated.example/?q=ssc")) {
            assertNull(ExamPortalWarning.assess(url), url)
        }
        for (host in listOf("ssc.gov.in.evil.example", "nta-exams.example", "rrbapply-login.example",
            "upsconline.example", "ssc.g0v.in", "sscc.gov.in.example", "rrbapplly.example")) {
            val alert = ExamPortalWarning.assess("https://$host/login?email=secret")!!
            assertFalse(alert.message.contains("secret"))
            assertNull(alert.lookupTopic(true, true))
            assertNull(alert.lookupTopic(false, false))
            if (alert.portal != null) {
                assertEquals(alert.portal, alert.lookupTopic(true, false))
                assertFalse(alert.portal.searchUrl.contains(host))
            }
        }
        val portal = ExamPortalWarning.assess("https://ssc-login.example/register")!!
        assertEquals(ExamPortalWarning.Portal.SSC, portal.lookupTopic(true, false))
        assertNull(ExamPortalWarning.assess("https://ssc-login.example/news")?.lookupTopic(true, false))
        assertNull(ExamPortalWarning.assess("https://ssc-login.example/callback?code=x&state=y")?.lookupTopic(true, false))
    }
}
