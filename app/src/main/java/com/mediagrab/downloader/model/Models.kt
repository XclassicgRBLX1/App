package com.mediagrab.downloader.model

import kotlin.math.min

enum class Platform(val label: String) {
    TIKTOK("TikTok"),
    PINTEREST("Pinterest"),
    UNKNOWN("Unknown");

    companion object {
        fun from(name: String?): Platform = entries.firstOrNull { it.name == name } ?: UNKNOWN
    }
}

enum class MediaType(val label: String) {
    VIDEO("Video"),
    IMAGE("Image"),
    GIF("GIF"),
    AUDIO("Audio");

    companion object {
        fun from(name: String?): MediaType = entries.firstOrNull { it.name == name } ?: VIDEO
    }
}

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    PROCESSING,
    COMPLETED,
    FAILED,
    CANCELLED;

    companion object {
        fun from(name: String?): DownloadStatus = entries.firstOrNull { it.name == name } ?: FAILED
    }
}

enum class VideoQuality(val label: String) {
    BEST("Best available (original)"),
    FULL_HD("Full HD (1080p)"),
    HD("HD (720p)"),
    DATA_SAVER("Data saver (smallest)")
}

enum class ImageQuality(val label: String) {
    ORIGINAL("Original (highest resolution)"),
    MEDIUM("Medium (736px)")
}

enum class ImageFormat(val label: String, val extension: String?) {
    ORIGINAL("Keep original", null),
    JPG("JPG", "jpg"),
    PNG("PNG", "png"),
    WEBP("WebP", "webp")
}

enum class OrganizeBy(val label: String) {
    NONE("Single folder"),
    PLATFORM("By platform"),
    PLATFORM_AND_TYPE("By platform and type")
}

enum class ThemeMode(val label: String) {
    SYSTEM("Follow system"),
    DARK("Dark"),
    LIGHT("Light")
}

/** One downloadable rendition of a piece of media. */
data class MediaVariant(
    val url: String,
    val label: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val watermarked: Boolean,
    /** Short side in pixels when known, otherwise an estimate. Used to pick a variant. */
    val quality: Int,
) {
    val resolutionText: String
        get() = if (width > 0 && height > 0) "${width}x$height" else label
}

/** Everything the app learns about a link before downloading. */
data class MediaInfo(
    val sourceUrl: String,
    /** Stable identity used for duplicate detection, e.g. "tiktok:7234#0". */
    val key: String,
    val platform: Platform,
    val mediaType: MediaType,
    val title: String,
    val author: String,
    val thumbnailUrl: String?,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val variants: List<MediaVariant>,
    val audioUrl: String?,
    val extension: String,
) {
    /** Picks the variant that best matches the user's quality settings. */
    fun pickVariant(
        videoQuality: VideoQuality,
        imageQuality: ImageQuality,
        preferNoWatermark: Boolean,
    ): MediaVariant? {
        if (variants.isEmpty()) return null
        var pool = variants
        if (preferNoWatermark) {
            val clean = pool.filter { !it.watermarked }
            if (clean.isNotEmpty()) pool = clean
        }
        val sorted = pool.sortedByDescending { it.quality }
        if (mediaType == MediaType.IMAGE || mediaType == MediaType.GIF) {
            return when (imageQuality) {
                ImageQuality.ORIGINAL -> sorted.first()
                ImageQuality.MEDIUM -> sorted.lastOrNull { it.quality >= 400 } ?: sorted.last()
            }
        }
        return when (videoQuality) {
            VideoQuality.BEST -> sorted.first()
            VideoQuality.FULL_HD -> sorted.firstOrNull { it.quality <= 1080 } ?: sorted.last()
            VideoQuality.HD -> sorted.firstOrNull { it.quality <= 720 } ?: sorted.last()
            VideoQuality.DATA_SAVER -> sorted.last()
        }
    }

    companion object {
        fun shortSide(width: Int, height: Int): Int =
            if (width > 0 && height > 0) min(width, height) else maxOf(width, height)
    }
}

/** A link found in pasted text. */
data class ParsedLink(
    val url: String,
    val platform: Platform,
    /** Null when the link looks fine, otherwise a human-readable reason it can't be used. */
    val problem: String? = null,
)
