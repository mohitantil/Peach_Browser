package com.example.peachbrowser.util

import android.Manifest
import android.app.Activity
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.peachbrowser.presentation.mvi.DownloadItem
import java.io.File
import java.lang.ref.WeakReference

object AndroidContextHolder {
    @Volatile
    var context: Context? = null
    @Volatile
    var currentActivity: WeakReference<Activity>? = null
    @Volatile
    var isSensorConsentFlowActive: Boolean = false
    @Volatile
    var hasRequestedNotificationPermission: Boolean = false
}

private const val SENSOR_NOTIFICATION_ID = 8080
private const val SENSOR_CHANNEL_ID = "peach_sensors_channel"
private const val NOTIFICATION_PERMISSION_REQUEST_CODE = 9001

fun revokeOsSensorPermissionsOnKill(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        try {
            val appCtx = context.applicationContext ?: context
            val sensorPerms = listOf(
                Manifest.permission.CAMERA,
                Manifest.permission.RECORD_AUDIO
            )
            val granted = sensorPerms.filter { perm ->
                ContextCompat.checkSelfPermission(appCtx, perm) == PackageManager.PERMISSION_GRANTED
            }
            if (granted.isNotEmpty()) {
                appCtx.revokeSelfPermissionsOnKill(granted)
            }
        } catch (_: SecurityException) {
        } catch (_: IllegalArgumentException) {
        } catch (_: Exception) {
        }
    }
}

fun requestPostNotificationsLazilyIfNeeded(activity: Activity?) {
    if (activity == null || activity.isFinishing || activity.isDestroyed) return
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    if (AndroidContextHolder.isSensorConsentFlowActive) return
    if (AndroidContextHolder.hasRequestedNotificationPermission) return
    if (ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    ) {
        AndroidContextHolder.hasRequestedNotificationPermission = true
        return
    }
    AndroidContextHolder.hasRequestedNotificationPermission = true
    ActivityCompat.requestPermissions(
        activity,
        arrayOf(Manifest.permission.POST_NOTIFICATIONS),
        NOTIFICATION_PERMISSION_REQUEST_CODE
    )
}

internal fun sanitizeDownloadFileName(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val cleaned = raw.filter { it >= ' ' && it != '\u007F' }.replace('\\', '/')
    val name = File(cleaned).name.trim()
    return name.takeIf { it.isNotBlank() && it != "." && it != ".." }
}

actual fun postSensorNotification(origin: String, sensors: Set<SensorType>) {
    val ctx = AndroidContextHolder.context ?: return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        return
    }
    try {
        val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            SENSOR_CHANNEL_ID,
            "Privacy Sensors",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shows live status when camera or microphone is in use by a webpage"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)

        val sensorLabels = sensors.map {
            when (it) {
                SensorType.MICROPHONE -> "Microphone"
                SensorType.CAMERA -> "Camera"
            }
        }.joinToString(" & ")

        val notification = NotificationCompat.Builder(ctx, SENSOR_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("🔴 Privacy Shield: $sensorLabels Active")
            .setContentText("Close the tab to revoke access")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        manager.notify(SENSOR_NOTIFICATION_ID, notification)
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

actual fun cancelSensorNotification() {
    val ctx = AndroidContextHolder.context ?: return
    try {
        val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(SENSOR_NOTIFICATION_ID)
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

actual fun openDownloadsFolder() {
    val ctx = AndroidContextHolder.context ?: return
    try {
        val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        ctx.startActivity(intent)
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

actual fun openDownloadedFile(item: DownloadItem) {
    val ctx = AndroidContextHolder.context ?: return
    try {
        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
        val contentUri = if (item.id > 0 && dm != null) {
            try {
                dm.getUriForDownloadedFile(item.id)
            } catch (_: Exception) {
                null
            }
        } else null

        val targetUri = contentUri ?: item.localUri?.takeIf { it.startsWith("content://") }?.let { Uri.parse(it) }
        if (targetUri != null) {
            val mime = item.mimeType.ifBlank { dm?.getMimeTypeForDownloadedFile(item.id) ?: "*/*" }
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(targetUri, mime)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
            }
            ctx.startActivity(viewIntent)
            return
        }
    } catch (_: Exception) {}
    openDownloadsFolder()
}

actual fun deleteDownloadedFileFromStorage(item: DownloadItem): Boolean {
    val ctx = AndroidContextHolder.context ?: return false
    return try {
        if (item.id > 0) {
            val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return false
            // A saved path can be a guessed destination, or have been reused by another
            // file. Without the manager's row, let the user verify the file in Downloads.
            dm.remove(item.id) > 0
        } else {
            val uri = item.localUri?.let(Uri::parse)
            val downloadsUri = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
            if (uri != null && uri.lastPathSegment?.toLongOrNull() != null &&
                uri == Uri.withAppendedPath(downloadsUri, uri.lastPathSegment)) {
                return ctx.contentResolver.delete(uri, null, null) == 1
            }
            val file = File(item.filePath ?: return false)
            val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            file.isFile && file.canonicalFile == File(downloads.canonicalFile, item.fileName) &&
                file.name == item.fileName && file.delete()
        }
    } catch (_: Exception) {
        false
    }
}

private fun doesFileExistOnPhone(ctx: Context, item: DownloadItem, resolvedLocalUri: String?): Boolean {
    try {
        // 1. Check explicit filePath in public Downloads directory
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val downloadsCanonical = downloadsDir.canonicalPath + File.separator
        if (!item.filePath.isNullOrBlank()) {
            val f = File(item.filePath)
            if (f.exists() && f.length() > 0L && f.canonicalPath.startsWith(downloadsCanonical)) return true
        }

        // 2. Check resolved localUri from DownloadManager
        val uriStr = resolvedLocalUri ?: item.localUri
        if (!uriStr.isNullOrBlank()) {
            val uri = Uri.parse(uriStr)
            if (uri.scheme == "file") {
                val path = uri.path
                if (!path.isNullOrBlank()) {
                    val f = File(path)
                    return f.exists()
                }
            } else if (uri.scheme == "content") {
                val pfd = ctx.contentResolver.openFileDescriptor(uri, "r")
                if (pfd != null) {
                    pfd.close()
                    return true
                }
            }
        }

        // 3. Check standard public Downloads folder by sanitized fileName
        val safeName = sanitizeDownloadFileName(item.fileName)
        if (safeName != null) {
            val pubFile = File(downloadsDir, safeName)
            if (pubFile.exists() && pubFile.canonicalPath.startsWith(downloadsCanonical)) return true
        }
    } catch (_: Exception) {}
    return false
}

actual fun syncDownloadsWithStorage(items: List<DownloadItem>): List<DownloadItem> {
    val ctx = AndroidContextHolder.context ?: return items
    if (items.isEmpty()) return items
    val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return items

    val syncedList = mutableListOf<DownloadItem>()

    for (item in items) {
        // Direct data-URI or base64 saved files have negative/synthetic IDs
        if (item.id <= 0L) {
            if (doesFileExistOnPhone(ctx, item, item.localUri)) {
                syncedList.add(item.copy(progress = 100, isCompleted = true))
            }
            continue
        }

        var cursorFound = false
        var shouldKeep = true
        var updatedItem = item

        try {
            val query = DownloadManager.Query().setFilterById(item.id)
            dm.query(query)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursorFound = true
                    val statusIdx = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                    val downloadedIdx = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                    val totalIdx = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                    val localUriIdx = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                    val titleIdx = cursor.getColumnIndex(DownloadManager.COLUMN_TITLE)

                    val status = if (statusIdx != -1) cursor.getInt(statusIdx) else DownloadManager.STATUS_RUNNING
                    val bytesSoFar = if (downloadedIdx != -1) cursor.getLong(downloadedIdx) else 0L
                    val totalBytes = if (totalIdx != -1) cursor.getLong(totalIdx) else -1L
                    val localUri = if (localUriIdx != -1) cursor.getString(localUriIdx) else item.localUri
                    val title = if (titleIdx != -1) cursor.getString(titleIdx) else item.fileName

                    val resolvedFilePath = if (!localUri.isNullOrBlank() && localUri.startsWith("file://")) {
                        Uri.parse(localUri).path ?: item.filePath
                    } else {
                        item.filePath
                    }

                    val safeTitle = sanitizeDownloadFileName(title) ?: item.fileName
                    when (status) {
                        DownloadManager.STATUS_SUCCESSFUL -> {
                            val candidate = item.copy(
                                fileName = safeTitle,
                                progress = 100,
                                isCompleted = true,
                                isFailed = false,
                                localUri = localUri ?: item.localUri,
                                filePath = resolvedFilePath,
                                bytesDownloaded = if (totalBytes > 0L) totalBytes else bytesSoFar,
                                totalBytes = totalBytes
                            )
                            if (doesFileExistOnPhone(ctx, candidate, localUri)) {
                                updatedItem = candidate
                            } else {
                                // User deleted the file from phone storage
                                shouldKeep = false
                            }
                        }
                        DownloadManager.STATUS_FAILED -> {
                            updatedItem = item.copy(
                                isCompleted = false,
                                isFailed = true
                            )
                        }
                        DownloadManager.STATUS_RUNNING,
                        DownloadManager.STATUS_PENDING,
                        DownloadManager.STATUS_PAUSED -> {
                            val calcProgress = when {
                                totalBytes > 0L -> ((bytesSoFar * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                else -> 0
                            }
                            updatedItem = item.copy(
                                fileName = safeTitle,
                                progress = calcProgress,
                                isCompleted = false,
                                isFailed = false,
                                localUri = localUri ?: item.localUri,
                                filePath = resolvedFilePath,
                                bytesDownloaded = bytesSoFar,
                                totalBytes = totalBytes
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        if (!cursorFound) {
            // Removed from DownloadManager — check if the file still exists in public Downloads
            if (doesFileExistOnPhone(ctx, item, item.localUri)) {
                updatedItem = item.copy(progress = 100, isCompleted = true)
            } else {
                shouldKeep = false
            }
        }

        if (shouldKeep) {
            syncedList.add(updatedItem)
        }
    }

    return syncedList
}
