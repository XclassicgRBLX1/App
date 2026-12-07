package com.mediagrab.downloader.data

import android.content.Context
import android.content.SharedPreferences
import com.mediagrab.downloader.model.ImageFormat
import com.mediagrab.downloader.model.ImageQuality
import com.mediagrab.downloader.model.OrganizeBy
import com.mediagrab.downloader.model.ThemeMode
import com.mediagrab.downloader.model.VideoQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class AppSettings(
    val videoQuality: VideoQuality = VideoQuality.BEST,
    val imageQuality: ImageQuality = ImageQuality.ORIGINAL,
    val imageFormat: ImageFormat = ImageFormat.ORIGINAL,
    val preferNoWatermark: Boolean = true,
    val audioOnly: Boolean = false,
    val concurrency: Int = 3,
    /** Null = public Movies/Pictures/Music folders; otherwise a folder picked with the system picker. */
    val saveTreeUri: String? = null,
    val organizeBy: OrganizeBy = OrganizeBy.PLATFORM,
    val namingTemplate: String = DEFAULT_TEMPLATE,
    val clipboardDetection: Boolean = false,
    val backgroundDownloads: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val notifyOnComplete: Boolean = true,
    val wifiOnly: Boolean = false,
    val autoRetry: Boolean = true,
    val maxRetries: Int = 3,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val accentIndex: Int = 0,
    val autoCleanupDays: Int = 0,
    val lowStorageMb: Int = 500,
    val secureScreen: Boolean = false,
    val keepHistory: Boolean = true,
) {
    companion object {
        const val DEFAULT_TEMPLATE = "{platform}_{author}_{id}"
    }
}

/** A named bundle of settings that can be applied in one tap. */
data class DownloadPreset(
    val name: String,
    val description: String,
    val apply: (AppSettings) -> AppSettings,
)

object Presets {
    val all: List<DownloadPreset> = listOf(
        DownloadPreset(
            "Editor",
            "Best quality, no watermark, originals kept, sorted by platform and type",
        ) {
            it.copy(
                videoQuality = VideoQuality.BEST,
                imageQuality = ImageQuality.ORIGINAL,
                imageFormat = ImageFormat.ORIGINAL,
                preferNoWatermark = true,
                audioOnly = false,
                organizeBy = OrganizeBy.PLATFORM_AND_TYPE,
                namingTemplate = "{platform}_{author}_{id}",
            )
        },
        DownloadPreset(
            "Quick share",
            "HD video, medium images saved as JPG, single folder",
        ) {
            it.copy(
                videoQuality = VideoQuality.HD,
                imageQuality = ImageQuality.MEDIUM,
                imageFormat = ImageFormat.JPG,
                audioOnly = false,
                organizeBy = OrganizeBy.NONE,
                namingTemplate = "{platform}_{id}",
            )
        },
        DownloadPreset(
            "Audio only",
            "Extracts the soundtrack of videos as M4A",
        ) {
            it.copy(audioOnly = true, organizeBy = OrganizeBy.PLATFORM_AND_TYPE, namingTemplate = "{author}_{title}")
        },
        DownloadPreset(
            "Image pack",
            "Original resolution images converted to WebP",
        ) {
            it.copy(
                imageQuality = ImageQuality.ORIGINAL,
                imageFormat = ImageFormat.WEBP,
                audioOnly = false,
                organizeBy = OrganizeBy.PLATFORM_AND_TYPE,
            )
        },
    )
}

/** SharedPreferences-backed settings exposed as a StateFlow. */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppSettings> = _state

    val value: AppSettings get() = _state.value

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_state.value)
        _state.value = next
        save(next)
    }

    private inline fun <reified E : Enum<E>> SharedPreferences.enum(key: String, default: E): E {
        val name = getString(key, null) ?: return default
        return enumValues<E>().firstOrNull { it.name == name } ?: default
    }

    private fun load(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            videoQuality = prefs.enum("videoQuality", d.videoQuality),
            imageQuality = prefs.enum("imageQuality", d.imageQuality),
            imageFormat = prefs.enum("imageFormat", d.imageFormat),
            preferNoWatermark = prefs.getBoolean("preferNoWatermark", d.preferNoWatermark),
            audioOnly = prefs.getBoolean("audioOnly", d.audioOnly),
            concurrency = prefs.getInt("concurrency", d.concurrency).coerceIn(1, 6),
            saveTreeUri = prefs.getString("saveTreeUri", null),
            organizeBy = prefs.enum("organizeBy", d.organizeBy),
            namingTemplate = prefs.getString("namingTemplate", d.namingTemplate) ?: d.namingTemplate,
            clipboardDetection = prefs.getBoolean("clipboardDetection", d.clipboardDetection),
            backgroundDownloads = prefs.getBoolean("backgroundDownloads", d.backgroundDownloads),
            notificationsEnabled = prefs.getBoolean("notificationsEnabled", d.notificationsEnabled),
            notifyOnComplete = prefs.getBoolean("notifyOnComplete", d.notifyOnComplete),
            wifiOnly = prefs.getBoolean("wifiOnly", d.wifiOnly),
            autoRetry = prefs.getBoolean("autoRetry", d.autoRetry),
            maxRetries = prefs.getInt("maxRetries", d.maxRetries).coerceIn(0, 10),
            themeMode = prefs.enum("themeMode", d.themeMode),
            accentIndex = prefs.getInt("accentIndex", d.accentIndex),
            autoCleanupDays = prefs.getInt("autoCleanupDays", d.autoCleanupDays),
            lowStorageMb = prefs.getInt("lowStorageMb", d.lowStorageMb),
            secureScreen = prefs.getBoolean("secureScreen", d.secureScreen),
            keepHistory = prefs.getBoolean("keepHistory", d.keepHistory),
        )
    }

    private fun save(s: AppSettings) {
        prefs.edit()
            .putString("videoQuality", s.videoQuality.name)
            .putString("imageQuality", s.imageQuality.name)
            .putString("imageFormat", s.imageFormat.name)
            .putBoolean("preferNoWatermark", s.preferNoWatermark)
            .putBoolean("audioOnly", s.audioOnly)
            .putInt("concurrency", s.concurrency)
            .putString("saveTreeUri", s.saveTreeUri)
            .putString("organizeBy", s.organizeBy.name)
            .putString("namingTemplate", s.namingTemplate)
            .putBoolean("clipboardDetection", s.clipboardDetection)
            .putBoolean("backgroundDownloads", s.backgroundDownloads)
            .putBoolean("notificationsEnabled", s.notificationsEnabled)
            .putBoolean("notifyOnComplete", s.notifyOnComplete)
            .putBoolean("wifiOnly", s.wifiOnly)
            .putBoolean("autoRetry", s.autoRetry)
            .putInt("maxRetries", s.maxRetries)
            .putString("themeMode", s.themeMode.name)
            .putInt("accentIndex", s.accentIndex)
            .putInt("autoCleanupDays", s.autoCleanupDays)
            .putInt("lowStorageMb", s.lowStorageMb)
            .putBoolean("secureScreen", s.secureScreen)
            .putBoolean("keepHistory", s.keepHistory)
            .apply()
    }
}
