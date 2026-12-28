package com.example.peachbrowser.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.CookieHandler
import java.net.URL
import javax.net.ssl.HttpsURLConnection

// Separate from WebView. No referrer, cookies, raw address, redirects, or disk cache.
val duckDuckGoLookup = PortalLookup { portal ->
    withContext(Dispatchers.IO) {
        if (CookieHandler.getDefault() != null) return@withContext null
        val topic = portal.topic.replace(' ', '+')
        val endpoint = "https://api.duckduckgo.com/?q=$topic&format=json&no_html=1&no_redirect=1&t=peachbrowser"
        try {
            val connection = URL(endpoint).openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = 2000
                connection.readTimeout = 2000
                connection.setRequestProperty("Accept", "application/json")
                if (connection.responseCode != 200) return@withContext null
                connection.inputStream.use { stream ->
                    val bytes = ByteArray(65537)
                    var size = 0
                    while (size < bytes.size) {
                        val read = stream.read(bytes, size, bytes.size - size)
                        if (read < 0) return@withContext bytes.decodeToString(0, size)
                        size += read
                    }
                    null
                }
            } finally {
                connection.disconnect()
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }
}
