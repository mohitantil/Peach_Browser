package com.example.peachbrowser.util

import com.example.peachbrowser.util.ExamPortalWarning.Portal
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A search answer can only corroborate a published address. It cannot supply UI text,
 * select a link, revoke a warning or change a permission. Only four fixed topics can
 * reach the transport. Cache even negative answers so a redirect loop cannot flood it.
 */
class PortalLookup(private val fetch: suspend (Portal) -> String?) {
    private class Session {
        val mutex = Mutex()
        val answers = mutableMapOf<Portal, Boolean>()
    }

    private val current = MutableStateFlow(Session())

    fun clearSession() {
        current.value = Session()
    }

    suspend fun corroborates(portal: Portal): Boolean {
        val session = current.value
        return session.mutex.withLock {
            if (session !== current.value) return@withLock false
            session.answers[portal]?.let { return@withLock it }
            // A navigation may cancel a request after it was sent. Do not retry on every redirect.
            session.answers[portal] = false
            val matched = matches(portal, fetch(portal)) && session === current.value
            session.answers[portal] = matched
            matched
        }
    }

    internal fun matches(portal: Portal, body: String?): Boolean {
        if (body == null || body.length > 65536) return false
        return runCatching {
            val fields = Json.parseToJsonElement(body).jsonObject["Infobox"]?.jsonObject
                ?.get("content")?.jsonArray ?: return false
            val website = fields.singleOrNull { it.jsonObject["data_type"]?.jsonPrimitive?.content == "official_website" }
                ?.jsonObject?.get("value")?.jsonPrimitive?.content ?: return false
            val url = website.removeSuffix("/").lowercase()
            url == "https://${portal.domain}" || url == "https://www.${portal.domain}"
        }.getOrDefault(false)
    }
}
