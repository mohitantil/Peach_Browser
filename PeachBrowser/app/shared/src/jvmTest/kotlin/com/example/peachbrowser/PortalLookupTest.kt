package com.example.peachbrowser

import com.example.peachbrowser.util.ExamPortalWarning.Portal
import com.example.peachbrowser.util.PortalLookup
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PortalLookupTest {
    private fun answer(value: String) =
        """{"Infobox":{"content":[{"data_type":"official_website","value":"$value"}]}}"""

    @Test
    fun answersMustIndependentlyMatchTheFixedHttpsDestination() {
        val lookup = PortalLookup { null }
        assertTrue(lookup.matches(Portal.NTA, answer("https://nta.ac.in")))
        assertTrue(lookup.matches(Portal.SSC, answer("https://www.ssc.gov.in/")))
        for (domain in listOf("http://ssc.gov.in", "https://jobs.example/", "https://ssc.gov.in.invalid",
            "https://ssc.gov.in@evil.example", "https://ssc.gov.in/redirect", "https://ssc.gov.in:8888")) {
            assertFalse(lookup.matches(Portal.SSC, answer(domain)))
        }
        for (body in listOf(null, "{}", "<html>", "x".repeat(65537))) {
            assertFalse(lookup.matches(Portal.SSC, body))
        }
    }

    @Test
    fun simultaneousLookupsAndRetriesAreBoundedEvenOffline() = runBlocking {
        val queries = mutableListOf<String>()
        val lookup = PortalLookup {
            queries.add(it.topic)
            delay(1)
            null
        }
        val replies = List(16) { async { lookup.corroborates(Portal.RRB) } }.awaitAll()
        assertTrue(replies.none { it })
        assertEquals(listOf("Railway Recruitment Board"), queries)
        lookup.clearSession()
        assertFalse(lookup.corroborates(Portal.RRB))
        assertEquals(2, queries.size)
    }
}
