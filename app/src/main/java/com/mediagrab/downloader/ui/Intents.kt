package com.mediagrab.downloader.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.mediagrab.downloader.data.DownloadEntity
import com.mediagrab.downloader.download.MimeTypes

fun mimeOf(e: DownloadEntity): String {
    val ext = e.fileName?.substringAfterLast('.', "")?.ifEmpty { null } ?: e.extension
    return MimeTypes.forExtension(ext)
}

/** Reads the first item on the clipboard as text, or null. */
fun readClipboard(context: Context): String? = try {
    val cm = context.getSystemService(ClipboardManager::class.java)
    val clip = cm?.primaryClip
    if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(context)?.toString() else null
} catch (ignored: Exception) {
    null
}

fun copyText(context: Context, label: String, text: String) {
    try {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
    } catch (ignored: Exception) {
        Toast.makeText(context, "Couldn't copy", Toast.LENGTH_SHORT).show()
    }
}

/** Opens a saved file in whatever app the user picks. With [edit] it asks for editing apps first. */
fun openMedia(context: Context, e: DownloadEntity, edit: Boolean = false) {
    val uri = e.fileUri?.let { Uri.parse(it) } ?: return
    val mime = mimeOf(e)
    fun launch(action: String): Boolean {
        val intent = Intent(action).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            clipData = ClipData.newRawUri("media", uri)
        }
        return try {
            context.startActivity(
                Intent.createChooser(intent, if (action == Intent.ACTION_EDIT) "Edit with" else "Open with")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            true
        } catch (ignored: ActivityNotFoundException) {
            false
        } catch (ignored: SecurityException) {
            false
        }
    }
    val ok = if (edit) launch(Intent.ACTION_EDIT) || launch(Intent.ACTION_VIEW) else launch(Intent.ACTION_VIEW)
    if (!ok) Toast.makeText(context, "No app found to open this file.", Toast.LENGTH_SHORT).show()
}

fun shareMedia(context: Context, items: List<DownloadEntity>) {
    val uris = items.mapNotNull { e -> e.fileUri?.let { Uri.parse(it) } }
    if (uris.isEmpty()) return
    val mimes = items.map { mimeOf(it).substringBefore('/') }.distinct()
    val type = if (mimes.size == 1) "${mimes[0]}/*" else "*/*"
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).apply {
            this.type = mimeOf(items.first())
            putExtra(Intent.EXTRA_STREAM, uris[0])
            clipData = ClipData.newRawUri("media", uris[0])
        }
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            this.type = type
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            val clip = ClipData.newRawUri("media", uris[0])
            uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            clipData = clip
        }
    }
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(Intent.createChooser(intent, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (ignored: Exception) {
        Toast.makeText(context, "Couldn't share these files.", Toast.LENGTH_SHORT).show()
    }
}
