package com.example.peachbrowser.webview

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.webkit.ValueCallback
import android.webkit.WebChromeClient.FileChooserParams
import androidx.activity.result.ActivityResult

/** Only accept explicit selections from the system picker. No camera or storage permission needed. */
internal class PageFiles {
    private var pending: ValueCallback<Array<Uri>>? = null
    private var multiple = false
    private var launched = false

    fun cancel() {
        val callback = pending
        pending = null
        callback?.onReceiveValue(null)
    }

    fun open(params: FileChooserParams, result: ValueCallback<Array<Uri>>, launch: (Intent) -> Unit) {
        if (launched || params.mode !in setOf(FileChooserParams.MODE_OPEN, FileChooserParams.MODE_OPEN_MULTIPLE)) {
            result.onReceiveValue(null)
            return
        }
        val types = params.acceptTypes.flatMap { it.split(',') }.mapNotNull {
            val value = it.trim().lowercase()
            if (value.startsWith('.')) MimeTypeMap.getSingleton().getMimeTypeFromExtension(value.drop(1))
            else value.takeIf { '/' in it }
        }.distinct()
        multiple = params.mode == FileChooserParams.MODE_OPEN_MULTIPLE
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = types.singleOrNull() ?: "*/*"
            if (types.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        pending = result
        launched = true
        try {
            launch(intent)
        } catch (_: RuntimeException) {
            launched = false
            cancel()
        }
    }

    fun receive(context: Context, result: ActivityResult) {
        launched = false
        val callback = pending ?: return
        pending = null
        val data = result.data
        val uris = if (data == null || result.resultCode != Activity.RESULT_OK) null else buildList {
            data.data?.let { add(it) }
            data.clipData?.let { clips ->
                for (i in 0 until clips.itemCount) clips.getItemAt(i).uri?.let { add(it) }
            }
        }.distinct().filter { uri ->
            uri.scheme == "content" && !uri.authority.isNullOrEmpty() &&
                context.packageManager.resolveContentProvider(uri.authority!!, 0)?.packageName != context.packageName &&
                context.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }.take(if (multiple) Int.MAX_VALUE else 1).takeIf { it.isNotEmpty() }?.toTypedArray()
        callback.onReceiveValue(uris)
    }
}
