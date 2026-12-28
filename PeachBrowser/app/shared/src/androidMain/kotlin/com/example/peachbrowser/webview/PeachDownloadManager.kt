package com.example.peachbrowser.webview

import android.app.DownloadManager
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.util.Base64
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import android.widget.Toast
import com.example.peachbrowser.currentTimeMillis
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.mvi.DownloadItem
import com.example.peachbrowser.presentation.viewmodel.BrowserViewModel
import com.example.peachbrowser.util.UrlSanitizer
import com.example.peachbrowser.util.sanitizeDownloadFileName
import java.io.File
import java.io.FileOutputStream

internal fun enqueuePeachDownload(
    ctx: Context,
    downloadUrl: String,
    userAgent: String?,
    contentDisposition: String?,
    mimetype: String?,
    browserViewModel: BrowserViewModel
) {
    try {
        val now = currentTimeMillis()
        if (downloadUrl.startsWith("blob:")) {
            Toast.makeText(ctx, "Blob download handled by page", Toast.LENGTH_SHORT).show()
            return
        }
        if (downloadUrl.startsWith("data:")) {
            if (downloadUrl.length > 8 * 1024 * 1024) {
                Toast.makeText(ctx, "Image too large for inline download", Toast.LENGTH_SHORT).show()
                return
            }
            val commaIndex = downloadUrl.indexOf(',')
            if (commaIndex != -1) {
                val meta = downloadUrl.substring(5, commaIndex)
                val dataPart = downloadUrl.substring(commaIndex + 1)
                val mime = meta.substringBefore(';').ifBlank { "image/png" }
                val rawExt = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "png"
                val ext = rawExt.filter { it.isLetterOrDigit() }.ifBlank { "bin" }
                val fileName = "peach_image_$now.$ext"
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                downloadsDir.mkdirs()
                val destFile = File(downloadsDir, fileName)
                val bytes = if (meta.contains("base64", ignoreCase = true)) {
                    Base64.decode(dataPart, Base64.DEFAULT)
                } else {
                    Uri.decode(dataPart).toByteArray()
                }
                FileOutputStream(destFile).use { it.write(bytes) }
                MediaScannerConnection.scanFile(ctx, arrayOf(destFile.absolutePath), arrayOf(mime), null)
                browserViewModel.processIntent(
                    BrowserIntent.AddDownload(
                        DownloadItem(
                            id = -now,
                            fileName = fileName,
                            url = "data:$mime",
                            mimeType = mime,
                            progress = 100,
                            isCompleted = true,
                            localUri = Uri.fromFile(destFile).toString(),
                            filePath = destFile.absolutePath,
                            bytesDownloaded = bytes.size.toLong(),
                            totalBytes = bytes.size.toLong(),
                            timestamp = now
                        )
                    )
                )
                Toast.makeText(ctx, "Saved $fileName", Toast.LENGTH_SHORT).show()
            }
            return
        }

        if (!downloadUrl.startsWith("https://", true) || !UrlSanitizer.isWebUrl(downloadUrl)) {
            Toast.makeText(ctx, "Downloads require a secure link", Toast.LENGTH_SHORT).show()
            return
        }
        val resolvedMime = if (!mimetype.isNullOrBlank() && mimetype != "application/octet-stream") {
            mimetype
        } else {
            val ext = MimeTypeMap.getFileExtensionFromUrl(downloadUrl)
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase()) ?: (mimetype ?: "*/*")
        }
        val rawGuessedName = URLUtil.guessFileName(downloadUrl, contentDisposition, resolvedMime)
        val guessedFileName = sanitizeDownloadFileName(rawGuessedName) ?: "download_$now"
        val destFile = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            guessedFileName
        )

        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request = DownloadManager.Request(Uri.parse(downloadUrl)).apply {
            if (resolvedMime.isNotBlank()) {
                setMimeType(resolvedMime)
            }
            // DownloadManager may follow cross-origin redirects. Never forward session cookies.
            if (!userAgent.isNullOrBlank()) {
                addRequestHeader("User-Agent", userAgent)
            }
            setDescription("Peach Browser download")
            setTitle(guessedFileName)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, guessedFileName)
        }
        val downloadId = dm.enqueue(request)
        browserViewModel.processIntent(
            BrowserIntent.AddDownload(
                DownloadItem(
                    id = downloadId,
                    fileName = guessedFileName,
                    url = downloadUrl.substringBefore('?').substringBefore('#'),
                    mimeType = resolvedMime,
                    progress = 0,
                    isCompleted = false,
                    localUri = null,
                    filePath = destFile.absolutePath,
                    timestamp = now
                )
            )
        )
        Toast.makeText(ctx, "Downloading $guessedFileName", Toast.LENGTH_SHORT).show()
    } catch (e: Exception) {
        Toast.makeText(ctx, "Download failed", Toast.LENGTH_SHORT).show()
    }
}
