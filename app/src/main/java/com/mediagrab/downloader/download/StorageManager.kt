package com.mediagrab.downloader.download

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.mediagrab.downloader.data.AppSettings
import com.mediagrab.downloader.model.MediaType
import com.mediagrab.downloader.model.OrganizeBy
import com.mediagrab.downloader.model.Platform
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

class StorageException(message: String, cause: Throwable? = null) : IOException(message, cause)

data class SavedFile(val uri: Uri, val displayName: String, val relativePath: String, val size: Long)

data class StorageInfo(val freeBytes: Long, val totalBytes: Long, val appBytes: Long, val lowThresholdBytes: Long) {
    val isLow: Boolean get() = freeBytes in 0 until lowThresholdBytes
}

object MimeTypes {
    fun forExtension(ext: String): String = when (ext.lowercase()) {
        "mp4" -> "video/mp4"
        "m4a" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> "application/octet-stream"
    }
}

/**
 * Saves finished downloads either into the public Movies / Pictures / Music folders (via MediaStore,
 * which needs no storage permission on Android 10+) or into a folder the user picked with the
 * system folder picker (Storage Access Framework).
 */
class StorageManager(private val context: Context) {
    private val resolver = context.contentResolver

    fun hasWritePermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED

    fun save(
        temp: File,
        displayName: String,
        mime: String,
        platform: Platform,
        type: MediaType,
        settings: AppSettings,
    ): SavedFile {
        val sub = subFolder(platform, type, settings.organizeBy)
        val tree = settings.saveTreeUri
        return if (tree != null) {
            saveToTree(temp, displayName, mime, sub, Uri.parse(tree))
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveToMediaStore(temp, displayName, mime, sub, type)
        } else {
            saveLegacy(temp, displayName, mime, sub, type)
        }
    }

    private fun subFolder(platform: Platform, type: MediaType, organizeBy: OrganizeBy): String = when (organizeBy) {
        OrganizeBy.NONE -> ""
        OrganizeBy.PLATFORM -> platform.label
        OrganizeBy.PLATFORM_AND_TYPE -> "${platform.label}/${
            when (type) {
                MediaType.VIDEO -> "Videos"
                MediaType.IMAGE -> "Images"
                MediaType.GIF -> "GIFs"
                MediaType.AUDIO -> "Audio"
            }
        }"
    }

    // --- Android 10+ : MediaStore ------------------------------------------------------------------

    private fun saveToMediaStore(temp: File, name: String, mime: String, sub: String, type: MediaType): SavedFile {
        val (collection, baseDir) = when (type) {
            MediaType.VIDEO -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_MOVIES
            MediaType.IMAGE, MediaType.GIF -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_PICTURES
            MediaType.AUDIO -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_MUSIC
        }
        val relative = listOf(baseDir, APP_FOLDER, sub).filter { it.isNotEmpty() }.joinToString("/")
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values)
            ?: throw StorageException("Couldn't create the file in shared storage.")
        try {
            val out = resolver.openOutputStream(uri) ?: throw StorageException("Couldn't open the output file.")
            out.use { stream -> temp.inputStream().use { it.copyTo(stream, 64 * 1024) } }
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (t: Throwable) {
            try {
                resolver.delete(uri, null, null)
            } catch (ignored: Exception) {
            }
            if (t is IOException) throw t
            throw StorageException("Couldn't save the file: ${t.message}", t)
        }
        val finalName = queryName(uri) ?: name
        return SavedFile(uri, finalName, "$relative/$finalName", temp.length())
    }

    // --- Android 8/9 : public directories + MediaStore index ---------------------------------------

    @Suppress("DEPRECATION")
    private fun saveLegacy(temp: File, name: String, mime: String, sub: String, type: MediaType): SavedFile {
        if (!hasWritePermission()) {
            throw StorageException("Storage permission is needed to save files on this Android version.")
        }
        val baseDir = when (type) {
            MediaType.VIDEO -> Environment.DIRECTORY_MOVIES
            MediaType.IMAGE, MediaType.GIF -> Environment.DIRECTORY_PICTURES
            MediaType.AUDIO -> Environment.DIRECTORY_MUSIC
        }
        val dir = File(
            Environment.getExternalStoragePublicDirectory(baseDir),
            listOf(APP_FOLDER, sub).filter { it.isNotEmpty() }.joinToString("/"),
        )
        if (!dir.exists() && !dir.mkdirs()) throw StorageException("Couldn't create the folder ${dir.path}.")
        val target = uniqueFile(dir, name)
        temp.copyTo(target, overwrite = false)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DATA, target.absolutePath)
            put(MediaStore.MediaColumns.DISPLAY_NAME, target.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.SIZE, target.length())
        }
        val collection = when (type) {
            MediaType.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            MediaType.IMAGE, MediaType.GIF -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            MediaType.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
        val uri = resolver.insert(collection, values) ?: Uri.fromFile(target)
        val shown = "${baseDir}/$APP_FOLDER${if (sub.isEmpty()) "" else "/$sub"}/${target.name}"
        return SavedFile(uri, target.name, shown, target.length())
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var i = 1
        while (candidate.exists()) {
            candidate = File(dir, if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext")
            i++
        }
        return candidate
    }

    // --- Custom folder (Storage Access Framework) --------------------------------------------------

    private fun saveToTree(temp: File, name: String, mime: String, sub: String, treeUri: Uri): SavedFile {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw StorageException("The chosen save folder isn't available. Pick it again in Settings.")
        if (!root.exists() || !root.canWrite()) {
            throw StorageException("No permission to write to the chosen folder. Pick it again in Settings.")
        }
        var dir: DocumentFile = root
        for (part in sub.split('/').filter { it.isNotEmpty() }) {
            val existing = dir.findFile(part)
            dir = if (existing != null && existing.isDirectory) {
                existing
            } else {
                dir.createDirectory(part) ?: throw StorageException("Couldn't create the folder \"$part\".")
            }
        }
        val unique = uniqueDocName(dir, name)
        val baseName = unique.substringBeforeLast('.', unique)
        val file = dir.createFile(mime, baseName)
            ?: throw StorageException("Couldn't create the file in the chosen folder.")
        try {
            val out = resolver.openOutputStream(file.uri) ?: throw StorageException("Couldn't open the output file.")
            out.use { stream -> temp.inputStream().use { it.copyTo(stream, 64 * 1024) } }
        } catch (t: Throwable) {
            try {
                file.delete()
            } catch (ignored: Exception) {
            }
            if (t is IOException) throw t
            throw StorageException("Couldn't save the file: ${t.message}", t)
        }
        val finalName = file.name ?: unique
        val shown = listOf(root.name.orEmpty(), sub, finalName).filter { it.isNotEmpty() }.joinToString("/")
        return SavedFile(file.uri, finalName, shown, temp.length())
    }

    private fun uniqueDocName(dir: DocumentFile, name: String): String {
        if (dir.findFile(name) == null) return name
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var i = 1
        while (true) {
            val candidate = if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext"
            if (dir.findFile(candidate) == null) return candidate
            i++
        }
    }

    // --- Operations on saved files -----------------------------------------------------------------

    fun exists(uri: Uri): Boolean = try {
        resolver.openFileDescriptor(uri, "r")?.close()
        true
    } catch (ignored: FileNotFoundException) {
        false
    } catch (ignored: Exception) {
        true
    }

    /** Deletes the file. Returns true if it is gone afterwards (including "was already gone"). */
    fun delete(uri: Uri): Boolean {
        return try {
            val removed = if (uri.authority == MediaStore.AUTHORITY) {
                resolver.delete(uri, null, null) > 0
            } else {
                DocumentsContract.deleteDocument(resolver, uri)
            }
            removed || !exists(uri)
        } catch (ignored: Exception) {
            !exists(uri)
        }
    }

    /** Renames a saved file and returns its new Uri and display name. */
    fun rename(uri: Uri, newName: String): Pair<Uri, String> {
        try {
            if (uri.authority == MediaStore.AUTHORITY) {
                val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
                val rows = resolver.update(uri, values, null, null)
                if (rows <= 0) throw StorageException("Couldn't rename the file.")
                return uri to (queryName(uri) ?: newName)
            }
            val renamed = DocumentsContract.renameDocument(resolver, uri, newName)
                ?: throw StorageException("Couldn't rename the file.")
            return renamed to (queryName(renamed) ?: newName)
        } catch (e: SecurityException) {
            throw StorageException("Android doesn't allow renaming this file (it was not created by this install).", e)
        }
    }

    fun queryName(uri: Uri): String? = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (ignored: Exception) {
        null
    }

    fun querySize(uri: Uri): Long = try {
        resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    } catch (ignored: Exception) {
        -1L
    }

    fun storageInfo(appBytes: Long, lowMb: Int): StorageInfo {
        return try {
            val stat = StatFs(Environment.getExternalStorageDirectory().path)
            StorageInfo(stat.availableBytes, stat.totalBytes, appBytes, lowMb * 1024L * 1024L)
        } catch (ignored: Exception) {
            StorageInfo(-1, -1, appBytes, lowMb * 1024L * 1024L)
        }
    }

    companion object {
        const val APP_FOLDER = "MediaGrab"
    }
}
