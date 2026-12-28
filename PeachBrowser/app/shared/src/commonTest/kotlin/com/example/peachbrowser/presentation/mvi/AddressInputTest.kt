package com.example.peachbrowser.presentation.mvi

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AddressInputTest {
    @Test
    fun resolvesHostsAndSearches() {
        for (host in listOf("example.org/a?b=1", "localhost:8443", "[::1]:9000", "127.0.0.1", "例子.测试")) {
            assertEquals(BrowserIntent.LoadUrl("https://$host"), addressIntent(" $host "))
        }
        for (query in listOf("2.5", "how to use kotlin.io", "site:example.org guides", "peach")) {
            assertEquals(BrowserIntent.SearchQuery(query), addressIntent(query))
        }
    }

    @Test
    fun rejectsMalformedAndLocalLinksWithoutSearching() {
        for (input in listOf(" ", "java\tscript:alert(1)", "file:///secret", "content://provider/a",
            "https://user:pass@example.org", "https:///test", "example.org:99999", "custom://private")) {
            assertNull(addressIntent(input))
        }
    }
}
