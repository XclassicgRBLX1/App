package com.mediagrab.downloader.download

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.media.ExifInterface
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import com.mediagrab.downloader.data.AppSettings
import com.mediagrab.downloader.data.DownloadEntity
import com.mediagrab.downloader.model.ImageFormat
import com.mediagrab.downloader.model.MediaType
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Builds file names from the user's naming template. */
object NameBuilder {
    private val illegal = Regex("""[\\/:*?"<>|\p{Cntrl}]""")
    private val whitespace = Regex("""\s+""")

    fun sanitize(raw: String, maxLength: Int = 100): String {
        val cleaned = raw.replace(illegal, "").replace(whitespace, "_").trim('_', '.', ' ')
        return cleaned.take(maxLength).trim('_', '.', ' ').ifBlank { "media" }
    }

    fun build(template: String, e: DownloadEntity, extension: String): String {
        val id = e.dedupKey.substringAfter(':').substringBefore('#')
        val index = (e.dedupKey.substringAfter('#', "0").toIntOrNull() ?: 0) + 1
        val created = Date(e.createdAt)
        val pattern = template.ifBlank { AppSettings.DEFAULT_TEMPLATE }
        val name = pattern
            .replace("{platform}", e.platform.lowercase(Locale.US))
            .replace("{author}", sanitize(e.author, 40))
            .replace("{title}", sanitize(e.title, 50))
            .replace("{id}", id)
            .replace("{index}", index.toString())
            .replace("{type}", e.mediaType.lowercase(Locale.US))
            .replace("{date}", SimpleDateFormat("yyyyMMdd", Locale.US).format(created))
            .replace("{time}", SimpleDateFormat("HHmmss", Locale.US).format(created))
        return "${sanitize(name)}.$extension"
    }
}

/** Offline processing that runs on a finished download: image conversion and audio extraction. */
class PostProcessor {

    /**
     * Converts a still image to the requested format. Returns null when no conversion is needed or
     * possible; the caller then keeps the original file untouched.
     */
    @Suppress("DEPRECATION")
    fun convertImage(src: File, format: ImageFormat, outDir: File): File? {
        val ext = format.extension ?: return null
        return try {
            val bitmap = BitmapFactory.decodeFile(src.absolutePath) ?: return null
            val prepared = if (format == ImageFormat.JPG && bitmap.hasAlpha()) flattenOnWhite(bitmap) else bitmap
            val out = File(outDir, "${src.nameWithoutExtension}.$ext")
            val compressFormat = when (format) {
                ImageFormat.JPG -> Bitmap.CompressFormat.JPEG
                ImageFormat.PNG -> Bitmap.CompressFormat.PNG
                else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY
                else Bitmap.CompressFormat.WEBP
            }
            val ok = FileOutputStream(out).use { prepared.compress(compressFormat, 95, it) }
            if (prepared !== bitmap) prepared.recycle()
            bitmap.recycle()
            if (ok && out.length() > 0) out else {
                out.delete()
                null
            }
        } catch (ignored: Throwable) {
            null
        }
    }

    private fun flattenOnWhite(src: Bitmap): Bitmap {
        val result = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(src, 0f, 0f, null)
        return result
    }

    /**
     * Copies the audio track of a video into an .m4a file without re-encoding.
     * Returns null if the video has no audio track or the audio codec can't be stored in M4A.
     */
    fun extractAudio(src: File, outDir: File): File? {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        val out = File(outDir, "${src.nameWithoutExtension}.m4a")
        var started = false
        return try {
            extractor.setDataSource(src.absolutePath)
            var audioIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioIndex = i
                    audioFormat = f
                    break
                }
            }
            if (audioIndex < 0 || audioFormat == null) return null
            extractor.selectTrack(audioIndex)
            val m = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            val track = m.addTrack(audioFormat)
            m.start()
            started = true
            val buffer = ByteBuffer.allocate(1 shl 20)
            val info = MediaCodec.BufferInfo()
            while (true) {
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = extractor.sampleTime
                info.flags = extractor.sampleFlags
                m.writeSampleData(track, buffer, info)
                extractor.advance()
            }
            m.stop()
            started = false
            if (out.length() > 0) out else null
        } catch (ignored: Throwable) {
            out.delete()
            null
        } finally {
            try {
                if (started) muxer?.stop()
            } catch (ignored: Exception) {
            }
            try {
                muxer?.release()
            } catch (ignored: Exception) {
            }
            extractor.release()
        }
    }
}

data class MediaDetails(
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0,
    val fps: Float = 0f,
    val bitrate: Long = 0,
    val mime: String? = null,
    val size: Long = -1,
    val extra: List<Pair<String, String>> = emptyList(),
)

/** Reads real metadata (resolution, duration, FPS, EXIF) from a saved file. */
class MediaInspector(private val context: Context) {

    fun inspect(uri: Uri, type: MediaType): MediaDetails = try {
        when (type) {
            MediaType.VIDEO -> inspectVideo(uri)
            MediaType.AUDIO -> inspectAudio(uri)
            MediaType.IMAGE, MediaType.GIF -> inspectImage(uri)
        }
    } catch (ignored: Throwable) {
        MediaDetails()
    }

    private fun inspectVideo(uri: Uri): MediaDetails {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) {
                val t = w
                w = h
                h = t
            }
            val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val bitrate = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
            var fps = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull() ?: 0f
            if (fps <= 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && duration > 0) {
                val frames = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toLongOrNull()
                if (frames != null && frames > 0) fps = frames * 1000f / duration
            }
            val mime = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            return MediaDetails(w, h, duration, fps, bitrate, mime, sizeOf(uri))
        } finally {
            try {
                r.release()
            } catch (ignored: Exception) {
            }
        }
    }

    private fun inspectAudio(uri: Uri): MediaDetails {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val bitrate = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
            val mime = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            return MediaDetails(durationMs = duration, bitrate = bitrate, mime = mime, size = sizeOf(uri))
        } finally {
            try {
                r.release()
            } catch (ignored: Exception) {
            }
        }
    }

    private fun inspectImage(uri: Uri): MediaDetails {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        val extra = mutableListOf<Pair<String, String>>()
        try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                fun add(label: String, tag: String) {
                    exif.getAttribute(tag)?.takeIf { it.isNotBlank() }?.let { extra += label to it }
                }
                add("Camera make", ExifInterface.TAG_MAKE)
                add("Camera model", ExifInterface.TAG_MODEL)
                add("Software", ExifInterface.TAG_SOFTWARE)
                add("Date taken", ExifInterface.TAG_DATETIME)
                add("Orientation", ExifInterface.TAG_ORIENTATION)
            }
        } catch (ignored: Exception) {
            // Not every format carries EXIF data.
        }
        return MediaDetails(
            width = opts.outWidth.coerceAtLeast(0),
            height = opts.outHeight.coerceAtLeast(0),
            mime = opts.outMimeType,
            size = sizeOf(uri),
            extra = extra,
        )
    }

    private fun sizeOf(uri: Uri): Long = try {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    } catch (ignored: Exception) {
        -1L
    }
}
