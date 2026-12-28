package com.example.peachbrowser.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UrlSanitizerTest {

    @Test
    fun httpUpgradesApplyTheSameFiltersAndPreserveSignInParameters() {
        val link = "example.org/article?utm_source=ad&fbclid=123&q=x%2By#read"
        for (scheme in listOf("http", "https")) {
            assertEquals("https://example.org/article?q=x%2By#read",
                UrlSanitizer.navigationTarget("$scheme://$link", true, true))
        }
        assertEquals("https://$link", UrlSanitizer.navigationTarget("http://$link", false, false))
        assertEquals("https://example.org/article?q=x%2By#read",
            UrlSanitizer.navigationTarget("http://google.com/amp/s/$link", true, true))
        val callback = "example.org/callback?code=c&state=a%2Bb&si=opaque"
        assertEquals("https://$callback", UrlSanitizer.navigationTarget("http://$callback", true, true))
    }

    @Test
    fun testDedicatedIdpMatching() {
        assertTrue(UrlSanitizer.isAuthOrOAuthUrl("https://accounts.google.com/o/oauth2/v2/auth?prompt=select_account"))
        assertTrue(UrlSanitizer.isAuthOrOAuthUrl("https://appleid.apple.com/auth/authorize"))
        assertTrue(UrlSanitizer.isAuthOrOAuthUrl("https://login.microsoftonline.com/common/oauth2/v2.0/authorize"))
        assertTrue(UrlSanitizer.isAuthOrOAuthUrl("https://login.live.com/oauth20_authorize.srf"))
        assertTrue(UrlSanitizer.isAuthOrOAuthUrl("https://auth.openai.com/oauth/authorize"))
    }

    @Test
    fun testMultiTenantIdpApexAndSubdomains() {
        assertTrue(UrlSanitizer.isAuthOrOAuthUrl("https://auth0.com/auth"))
        assertTrue(UrlSanitizer.isAuthOrOAuthUrl("https://mytenant.us.auth0.com/authorize?response_type=code"))
        assertTrue(UrlSanitizer.isAuthOrOAuthUrl("https://clerk.com/sign-in"))
        assertTrue(UrlSanitizer.isAuthOrOAuthUrl("https://my-app.clerk.accounts.dev/sign-in"))
        assertTrue(UrlSanitizer.isAuthOrOAuthUrl("https://company.okta.com/oauth2/v1/authorize"))
    }

    @Test
    fun testOAuthAuthorizationRequestWithoutRedirectUri() {
        // RFC 6749 Section 4.1.1: client_id is required; response_type indicates authorization request
        val authUrl = "https://service.com/authorize?client_id=123&response_type=code&utm_source=twitter"
        assertTrue(UrlSanitizer.isAuthOrOAuthUrl(authUrl))
        assertEquals(authUrl, UrlSanitizer.stripTrackingParams(authUrl))
    }

    @Test
    fun testOAuthAuthorizationCallbackSuccessAndError() {
        // Success with code and state
        val successCallback = "https://myapp.com/api/auth/callback/google?code=40ax&state=xyz&utm_medium=cpc"
        assertTrue(UrlSanitizer.isAuthOrOAuthUrl(successCallback))
        assertEquals(successCallback, UrlSanitizer.stripTrackingParams(successCallback))

        // Error with error and state
        val errorCallback = "https://myapp.com/api/auth/callback?error=access_denied&state=xyz&utm_source=ad"
        assertTrue(UrlSanitizer.isAuthOrOAuthUrl(errorCallback))
        assertEquals(errorCallback, UrlSanitizer.stripTrackingParams(errorCallback))

        // Spring Security callback pattern
        val springCallback = "https://enterprise.com/login/oauth2/code/google?code=40ax&utm_medium=cpc"
        assertTrue(UrlSanitizer.isAuthOrOAuthUrl(springCallback))
        assertEquals(springCallback, UrlSanitizer.stripTrackingParams(springCallback))
    }

    @Test
    fun testAuthorityPortHandling() {
        val portUrl = "https://github.com:8443/login/oauth/authorize?client_id=123&response_type=code"
        assertTrue(UrlSanitizer.isAuthOrOAuthUrl(portUrl))
        val localDevUrl = "http://localhost:3000/api/auth/callback/google?code=abc&state=xyz"
        assertTrue(UrlSanitizer.isAuthOrOAuthUrl(localDevUrl))
    }

    @Test
    fun testPrivacyNegativeTests() {
        // Multi-purpose domain (GitHub) without OAuth parameters MUST have tracking stripped
        val githubRepo = "https://github.com/torvalds/linux?utm_source=twitter"
        assertFalse(UrlSanitizer.isAuthOrOAuthUrl(githubRepo))
        assertEquals("https://github.com/torvalds/linux", UrlSanitizer.stripTrackingParams(githubRepo))

        // Generic login page without OAuth parameters MUST have tracking stripped
        val loginPage = "https://example.com/login?utm_source=fb&fbclid=123"
        assertFalse(UrlSanitizer.isAuthOrOAuthUrl(loginPage))
        assertEquals("https://example.com/login", UrlSanitizer.stripTrackingParams(loginPage))

        // YouTube 'si' parameter MUST be stripped
        val youtubeLink = "https://youtu.be/video123?si=abcdef"
        assertEquals("https://youtu.be/video123", UrlSanitizer.stripTrackingParams(youtubeLink))

        // Google Ads click IDs MUST be stripped
        val gAdsLink = "https://example.com/product?gbraid=abc&wbraid=def"
        assertEquals("https://example.com/product", UrlSanitizer.stripTrackingParams(gAdsLink))
    }

    @Test
    fun testPercentEncodedTrackingParams() {
        // Percent-encoded "utm_source" (%75%74%6d_source) must be detected and stripped
        val encodedUtm = "https://example.com/page?%75%74%6d_source=newsletter&article=42"
        assertEquals("https://example.com/page?article=42", UrlSanitizer.stripTrackingParams(encodedUtm))

        // Percent-encoded "fbclid" (%66%62%63%6c%69%64) must be detected and stripped
        val encodedFbclid = "https://example.com/shop?item=shoe&%66%62%63%6c%69%64=iw123"
        assertEquals("https://example.com/shop?item=shoe", UrlSanitizer.stripTrackingParams(encodedFbclid))
    }

    @Test
    fun testMixedFunctionalAndTrackingParamsWithFragment() {
        // Functional parameters (q, page, sort) must be preserved while utm and click IDs are stripped
        val url = "https://example.com/search?q=kotlin&utm_source=twitter&page=2&fbclid=xyz&sort=recent#results"
        val sanitized = UrlSanitizer.stripTrackingParams(url)
        assertEquals("https://example.com/search?q=kotlin&page=2&sort=recent#results", sanitized)
    }

    @Test
    fun testDeAmpSecurityAndNegativeTests() {
        // Genuine Google AMP should be de-amped
        val genuineAmp = "https://www.google.com/amp/s/example.com/article"
        assertEquals("https://example.com/article", UrlSanitizer.deAmp(genuineAmp))

        val googleCoUkAmp = "https://google.co.uk/amp/s/example.com/article"
        assertEquals("https://example.com/article", UrlSanitizer.deAmp(googleCoUkAmp))

        // Phishing / spoofing attempt with google subdomain MUST NOT be de-amped
        val spoofedAmp = "https://google.evil.com/amp/s/phishing.com"
        assertEquals(spoofedAmp, UrlSanitizer.deAmp(spoofedAmp))

        val attackerDomain = "https://google.attacker.org/amp/s/fake.com"
        assertEquals(attackerDomain, UrlSanitizer.deAmp(attackerDomain))
    }

    @Test
    fun testExtractHostSpoofingAndFragments() {
        assertEquals("evil.com", UrlSanitizer.extractHost("https://accounts.google.com@evil.com/login"))
        assertEquals("example.com", UrlSanitizer.extractHost("https://WWW.Example.COM:8443/path#accounts.google.com"))
        assertEquals("example.com", UrlSanitizer.extractHost("example.com#section"))
        assertEquals("evil.com", UrlSanitizer.extractHost("https://evil.com\\@trusted.com"))
        assertEquals("", UrlSanitizer.extractHost("about:blank"))
        assertEquals("", UrlSanitizer.extractHost("   "))
    }

    @Test
    fun testExtractRawHostAndParentDomainsForShredding() {
        assertEquals("www.example.com", UrlSanitizer.extractRawHost("https://WWW.Example.COM/path"))
        assertEquals("example.com", UrlSanitizer.extractHost("https://WWW.Example.COM./path"))
        assertEquals(
            setOf("www.example.com", "example.com"),
            UrlSanitizer.parentDomainsForShredding("https://www.example.com/page")
        )
        assertEquals(
            setOf("m.youtube.com", "youtube.com"),
            UrlSanitizer.parentDomainsForShredding("https://m.youtube.com/watch?v=1")
        )
        assertEquals(
            setOf("sub.app.example.com", "app.example.com", "example.com"),
            UrlSanitizer.parentDomainsForShredding("https://sub.app.example.com")
        )
        assertEquals(
            setOf("shop.example.co.uk", "example.co.uk"),
            UrlSanitizer.parentDomainsForShredding("https://shop.example.co.uk")
        )
        assertEquals(
            setOf("192.168.1.10"),
            UrlSanitizer.parentDomainsForShredding("http://192.168.1.10:8080/page")
        )
        assertEquals(
            setOf("[::ffff:192.0.2.128]"),
            UrlSanitizer.parentDomainsForShredding("http://[::ffff:192.0.2.128]:8080/")
        )
        assertEquals(setOf("localhost"), UrlSanitizer.parentDomainsForShredding("http://localhost:3000"))
        assertTrue(UrlSanitizer.parentDomainsForShredding("about:blank").isEmpty())
    }

    @Test
    fun testUnsafeSchemeDetection() {
        assertTrue(UrlSanitizer.isUnsafeScheme("javascript:alert(1)"))
        assertTrue(UrlSanitizer.isUnsafeScheme("  JaVa\tScRiPt:alert(1)"))
        assertTrue(UrlSanitizer.isUnsafeScheme("java\u007Fscript:alert(1)"))
        assertTrue(UrlSanitizer.isUnsafeScheme("data:text/html,<script>alert(1)</script>"))
        assertTrue(UrlSanitizer.isUnsafeScheme("vbscript:msgbox(1)"))
        assertFalse(UrlSanitizer.isUnsafeScheme("https://example.com"))
        assertTrue(UrlSanitizer.isUnsafeScheme("file:///sdcard/doc.html"))
        assertTrue(UrlSanitizer.isUnsafeScheme("content://media/external/file/1"))
        assertFalse(UrlSanitizer.hasExplicitSafeScheme("FILE:///sdcard/readme"))
        assertFalse(UrlSanitizer.hasExplicitSafeScheme("Content://media/external/file/42"))
        assertTrue(UrlSanitizer.hasExplicitSafeScheme("ABOUT:blank"))
        assertTrue(UrlSanitizer.hasExplicitSafeScheme("http://localhost:3000"))
        assertFalse(UrlSanitizer.hasExplicitSafeScheme("example.com"))
        assertTrue(UrlSanitizer.isIpAddress("127.0.0.1"))
        assertTrue(UrlSanitizer.isIpAddress("[::1]"))
        assertFalse(UrlSanitizer.isIpAddress("999.1.1.1"))
        assertFalse(UrlSanitizer.isIpAddress("example.com"))
    }
}

