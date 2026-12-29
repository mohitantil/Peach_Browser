package com.example.peachbrowser

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.util.Base64
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PREVIEW_LIMIT = 2 * 1024 * 1024

internal fun previewMimeType(declared: String?, providerType: () -> String?): String? {
    val mime = (declared?.takeIf { it.isNotBlank() } ?: providerType())
        ?.substringBefore(';')?.trim()?.lowercase()
    return when (mime) {
        "text/plain" -> "text/plain"
        "text/html", "application/xhtml+xml" -> "text/html"
        else -> null
    }
}

/** Documents never enter the tab pool, history, or a script-enabled origin. */
internal fun MainActivity.previewDocument(uri: Uri, type: String?) {
    if (uri.scheme != "content" || uri.authority.isNullOrBlank()) return
    val access = checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
    if (access != PackageManager.PERMISSION_GRANTED) return

    lifecycleScope.launch {
        val document = withContext(Dispatchers.IO) {
            runCatching {
                val mime = previewMimeType(type) { contentResolver.getType(uri) } ?: return@runCatching null
                contentResolver.openInputStream(uri)?.use { stream ->
                    val bytes = ByteArray(PREVIEW_LIMIT + 1)
                    var size = 0
                    while (size < bytes.size) {
                        val count = stream.read(bytes, size, bytes.size - size)
                        if (count <= 0) break
                        size += count
                    }
                    if (size > PREVIEW_LIMIT) null else mime to Base64.encodeToString(bytes, 0, size, Base64.NO_WRAP)
                }
            }.getOrNull()
        }
        if (isFinishing || isDestroyed) return@launch
        if (document == null) {
            Toast.makeText(this@previewDocument, "Cannot preview this file. Limit 2 MB.", Toast.LENGTH_SHORT).show()
            return@launch
        }
        val (mime, encoded) = document
        val preview = WebView(this@previewDocument).apply {
            settings.apply {
                javaScriptEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                blockNetworkLoads = true
            }
        }
        val dialog = AlertDialog.Builder(this@previewDocument)
            .setTitle("Document preview")
            .setView(preview)
            .setPositiveButton("Close", null)
            .setOnDismissListener {
                (preview.parent as? ViewGroup)?.removeView(preview)
                preview.destroy()
            }
            .create()
        preview.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                dialog.dismiss()
                Toast.makeText(this@previewDocument, "Document preview closed. Reopen the file to try again.",
                    Toast.LENGTH_SHORT).show()
                return true
            }
        }
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        preview.loadData(encoded, mime, "base64")
    }
}
