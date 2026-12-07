package com.mediagrab.downloader.network

import com.mediagrab.downloader.model.MediaInfo
import com.mediagrab.downloader.model.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** Turns a TikTok / Pinterest link into [MediaInfo]. All network work happens off the main thread. */
class MediaResolver(
    private val tiktok: TikTokExtractor = TikTokExtractor(),
    private val pinterest: PinterestExtractor = PinterestExtractor(),
) {

    /** Referer/cookie headers a CDN needs in order to serve the media file. */
    fun downloadHeaders(platform: Platform): Map<String, String> = when (platform) {
        Platform.TIKTOK -> buildMap {
            put("Referer", "https://www.tiktok.com/")
            Http.cookieJar.headerFor("https://www.tiktok.com/")?.let { put("Cookie", it) }
        }
        Platform.PINTEREST -> mapOf("Referer" to "https://www.pinterest.com/")
        Platform.UNKNOWN -> emptyMap()
    }

    suspend fun resolve(url: String): List<MediaInfo> = withContext(Dispatchers.IO) {
        val platform = LinkParser.detectPlatform(url)
        val infos = when (platform) {
            Platform.TIKTOK -> tiktok.resolve(url)
            Platform.PINTEREST -> pinterest.resolve(url)
            Platform.UNKNOWN -> throw ExtractionException("Only TikTok and Pinterest links are supported.")
        }
        fillSizes(infos, platform)
    }

    /** Looks up file sizes for variants that don't report one, so previews can show them. */
    private suspend fun fillSizes(infos: List<MediaInfo>, platform: Platform): List<MediaInfo> = coroutineScope {
        val headers = downloadHeaders(platform)
        infos.map { info ->
            async {
                val variants = info.variants.take(4).map { v ->
                    if (v.sizeBytes > 0) v else v.copy(sizeBytes = Http.probeSize(v.url, headers))
                } + info.variants.drop(4)
                info.copy(variants = variants)
            }
        }.awaitAll()
    }
}
