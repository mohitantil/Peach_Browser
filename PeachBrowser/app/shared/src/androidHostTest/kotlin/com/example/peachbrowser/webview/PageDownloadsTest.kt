package com.example.peachbrowser.webview

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PageDownloadsTest {
    @Test
    fun pageTransfersRequireTheSameHttpsOrigin() {
        val page = "https://receipts.invalid/orders"
        assertTrue(sameDownloadOrigin(page, "https://RECEIPTS.invalid:443/file.pdf"))
        assertTrue(sameDownloadOrigin(page, "blob:https://receipts.invalid/document"))
        assertTrue(sameDownloadOrigin("https://receipts.invalid:8443/", "https://receipts.invalid:8443/file.pdf"))

        for (target in listOf(
            "https://receipts.invalid:8443/file.pdf",
            "https://cdn.receipts.invalid/file.pdf",
            "blob:https://other.invalid/document",
            "blob:null/document",
            "https://user@receipts.invalid/file.pdf",
            "http://receipts.invalid/file.pdf",
            "file:///download.pdf",
            "invalid address"
        )) {
            assertFalse(sameDownloadOrigin(page, target), target)
        }
        assertFalse(sameDownloadOrigin(null, page))
        assertFalse(sameDownloadOrigin("http://receipts.invalid/", page))
    }
}
