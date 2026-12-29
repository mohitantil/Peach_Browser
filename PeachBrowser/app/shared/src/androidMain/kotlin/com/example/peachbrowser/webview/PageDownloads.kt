package com.example.peachbrowser.webview

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import android.util.Base64
import android.webkit.URLUtil
import android.widget.Toast
import com.example.peachbrowser.currentTimeMillis
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.mvi.DownloadItem
import com.example.peachbrowser.presentation.viewmodel.BrowserViewModel
import com.example.peachbrowser.util.sanitizeDownloadFileName
import kotlinx.coroutines.*
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URI
import java.util.UUID
import kotlin.coroutines.resume

private const val MAX_BYTES = 64 * 1024 * 1024
private const val CHUNK = 96 * 1024

internal fun sameDownloadOrigin(page: String?, target: String): Boolean = runCatching {
    val origin = URI(page ?: return false)
    val file = URI(target.removePrefix("blob:"))
    fun URI.portOrDefault() = if (port == -1) 443 else port
    origin.scheme.equals("https", true) && file.scheme.equals("https", true) &&
        origin.rawUserInfo == null && file.rawUserInfo == null && !origin.host.isNullOrBlank() &&
        origin.host.equals(file.host, true) && origin.portOrDefault() == file.portOrDefault()
}.getOrDefault(false)

// A page often revokes an object URL in the same event that starts its download.
// Keep a short-lived reference only to recently revoked same-origin downloads.
internal const val HOLD_DOWNLOADS = """
    (() => {
        if (self !== top || location.protocol !== 'https:' || window.__peachHeld) return;
        const held = new Map();
        Object.defineProperty(window, '__peachHeld', { value: held });
        const revoke = URL.revokeObjectURL.bind(URL);
        URL.revokeObjectURL = function(url) {
            if (typeof url === 'string' && url.startsWith('blob:' + location.origin + '/') &&
                held.size < 4 && !held.has(url)) {
                held.set(url, true);
                setTimeout(() => { held.delete(url); revoke(url); }, 30000);
            } else revoke(url);
        };
    })();
"""

private suspend fun PeachNativeWebView.evaluate(script: String): String =
    suspendCancellableCoroutine { continuation ->
        evaluateJavascript(script) { result -> continuation.resume(result ?: "null") }
    }

/**
 * Read a bounded file through its originating document. Chromium supplies its own session
 * credentials. A redirect cannot forward them elsewhere. There is no native write bridge.
 */
internal fun PeachNativeWebView.savePageFile(
    target: String, disposition: String?, mime: String?, browser: BrowserViewModel
) {
    if (pageDownload?.isActive == true || !sameDownloadOrigin(url, target)) return
    val ctx = context.applicationContext
    val key = JSONObject.quote(UUID.randomUUID().toString())
    val page = url
    val source = JSONObject.quote(target)
    val now = currentTimeMillis()
    val type = mime?.substringBefore(';')?.takeIf { it.contains('/') } ?: "application/octet-stream"
    val filename = sanitizeDownloadFileName(URLUtil.guessFileName(
        if (target.startsWith("blob:")) "https://download.invalid/document" else target, disposition, type
    )) ?: "download_$now"
    pageDownload = CoroutineScope(Dispatchers.Main.immediate).launch {
        try {
            Toast.makeText(ctx, "Saving $filename", Toast.LENGTH_SHORT).show()
            val sizeAndUri = withTimeout(120_000L) {
                val started = evaluate("""
                    (() => {
                        const url = new URL($source);
                        if (url.origin !== location.origin || location.protocol !== 'https:') return false;
                        const state = window[$key] = { next: null, abort: new AbortController() };
                        (async () => {
                            try {
                                const response = await fetch(url, { credentials: 'same-origin', mode: 'same-origin',
                                    redirect: 'error', signal: state.abort.signal });
                                if (!response.ok || +response.headers.get('content-length') > $MAX_BYTES)
                                    throw Error();
                                const reader = response.body.getReader();
                                let count = 0;
                                while (true) {
                                    const {done, value} = await reader.read();
                                    if (done) break;
                                    count += value.length;
                                    if (count > $MAX_BYTES) throw Error();
                                    for (let start = 0; start < value.length; start += $CHUNK) {
                                        const chunk = value.subarray(start, start + $CHUNK);
                                        let binary = '';
                                        for (let i = 0; i < chunk.length; i += 8192)
                                            binary += String.fromCharCode(...chunk.subarray(i, i + 8192));
                                        await new Promise(resolve => { state.advance = resolve; state.next = btoa(binary); });
                                    }
                                }
                                state.next = 'end';
                            } catch (error) { state.next = 'failed'; }
                        })();
                        return true;
                    })()
                """.trimIndent())
                check(started == "true")
                writePendingFile(ctx, filename, type) {
                    check(isAttachedToWindow && url == page)
                    var next: String
                    do {
                        next = evaluate("""
                            (() => {
                                const s = window[$key];
                                if (!s) return 'failed';
                                const chunk = s.next;
                                if (chunk && s.advance) { s.next = null; s.advance(); s.advance = null; }
                                return chunk;
                            })()
                        """.trimIndent())
                        if (next == "null") delay(20)
                    } while (next == "null")
                    check(next.length <= CHUNK * 2)
                    when (val data = JSONTokener(next).nextValue() as String) {
                        "end" -> null
                        "failed" -> error("Transfer failed")
                        else -> Base64.decode(data, Base64.NO_WRAP)
                    }
                }
            }
            val (count, uri) = sizeAndUri
            browser.processIntent(BrowserIntent.AddDownload(DownloadItem(
                id = -now, fileName = filename, url = "https://${URI(page).host}", mimeType = type,
                progress = 100, isCompleted = true, localUri = uri, bytesDownloaded = count,
                totalBytes = count, timestamp = now
            )))
            Toast.makeText(ctx, "Saved $filename", Toast.LENGTH_SHORT).show()
        } catch (failure: Exception) {
            if (failure !is CancellationException || failure is TimeoutCancellationException)
                Toast.makeText(ctx, "Unable to save file. Secure downloads support up to 64 MB.", Toast.LENGTH_LONG).show()
        } finally {
            if (isAttachedToWindow && url == page) {
                evaluateJavascript("window[$key]?.abort.abort(); delete window[$key];", null)
            }
        }
    }
}

private suspend fun writePendingFile(
    context: Context, filename: String, type: String, next: suspend () -> ByteArray?
): Pair<Long, String> = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, filename)
        put(MediaStore.Downloads.MIME_TYPE, type)
        put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
    var count = 0L
    var published = false
    try {
        checkNotNull(resolver.openOutputStream(uri)).use { stream ->
            while (true) {
                val bytes = withContext(Dispatchers.Main.immediate) { next() } ?: break
                count += bytes.size
                check(bytes.isNotEmpty() && bytes.size <= CHUNK && count <= MAX_BYTES)
                stream.write(bytes)
            }
        }
        ensureActive()
        check(count > 0)
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        check(resolver.update(uri, values, null, null) == 1)
        published = true
        count to uri.toString()
    } finally {
        if (!published) resolver.delete(uri, null, null)
    }
}
