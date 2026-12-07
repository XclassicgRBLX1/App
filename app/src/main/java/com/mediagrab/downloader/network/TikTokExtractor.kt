package com.mediagrab.downloader.network

import com.mediagrab.downloader.model.MediaInfo
import com.mediagrab.downloader.model.MediaType
import com.mediagrab.downloader.model.MediaVariant
import com.mediagrab.downloader.model.Platform
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

/**
 * Resolves public TikTok links.
 *
 * 1. Reads the data TikTok embeds in the public web page (no login, no private API).
 * 2. If that fails (layout change, bot check), falls back to the public tikwm.com
 *    resolver, which also offers watermark-free and HD renditions.
 *
 * Both depend on third-party services/markup that can change at any time.
 */
class TikTokExtractor {

    private class UnavailableException(message: String) : Exception(message)

    private val scriptRegex = Regex(
        """<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__"[^>]*>(.*?)</script>""",
        RegexOption.DOT_MATCHES_ALL,
    )

    fun resolve(sourceUrl: String): List<MediaInfo> {
        var pageError: String? = null
        try {
            return fromPage(sourceUrl)
        } catch (e: UnavailableException) {
            throw ExtractionException(e.message ?: "This video is private, removed or unavailable.", e)
        } catch (e: ExtractionException) {
            pageError = e.message
        } catch (e: IOException) {
            pageError = "Couldn't reach TikTok."
        } catch (e: JSONException) {
            pageError = "TikTok returned data in an unexpected format."
        }

        try {
            return fromTikwm(sourceUrl)
        } catch (e: ExtractionException) {
            throw e
        } catch (e: IOException) {
            throw ExtractionException("Couldn't reach TikTok. Check your internet connection and try again.", e)
        } catch (e: JSONException) {
            throw ExtractionException("${pageError ?: "TikTok lookup failed."} The fallback service also failed.", e)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Source 1: the public web page
    // ---------------------------------------------------------------------------------------------

    private fun fromPage(url: String): List<MediaInfo> {
        val page = Http.getPage(url, Http.UA_DESKTOP, mapOf("Referer" to "https://www.tiktok.com/"))
        val json = scriptRegex.find(page.body)?.groupValues?.get(1)
            ?: throw ExtractionException("TikTok didn't return video data for this link.")
        val root = JSONObject(json)
        val detail = root.optJSONObject("__DEFAULT_SCOPE__")?.optJSONObject("webapp.video-detail")
            ?: throw ExtractionException("TikTok didn't return video data for this link.")
        val status = detail.optInt("statusCode", 0)
        if (status != 0) {
            throw UnavailableException("This video is private, removed, age-restricted or unavailable in your region.")
        }
        val item = detail.optJSONObject("itemInfo")?.optJSONObject("itemStruct")
            ?: throw ExtractionException("TikTok didn't return video data for this link.")
        return buildFromItem(item, page.finalUrl)
    }

    private fun buildFromItem(item: JSONObject, finalUrl: String): List<MediaInfo> {
        val id = item.optString("id")
        if (id.isBlank()) throw ExtractionException("TikTok didn't return video data for this link.")
        val desc = item.optString("desc")
        val authorObj = item.optJSONObject("author")
        val author = authorObj?.optString("uniqueId").orEmpty().ifBlank { authorObj?.optString("nickname").orEmpty() }
            .ifBlank { "unknown" }
        val title = desc.ifBlank { "TikTok by @$author" }
        val video = item.optJSONObject("video")
        val cover = video?.optString("originCover").orEmpty().ifBlank { video?.optString("cover").orEmpty() }
            .ifBlank { null }

        val imagePost = item.optJSONObject("imagePost")
        if (imagePost != null) {
            val images = imagePost.optJSONArray("images")
            val out = mutableListOf<MediaInfo>()
            if (images != null) {
                for (i in 0 until images.length()) {
                    val img = images.optJSONObject(i) ?: continue
                    val imgUrl = img.optJSONObject("imageURL")?.optJSONArray("urlList")?.optString(0).orEmpty()
                    if (imgUrl.isBlank()) continue
                    val w = img.optInt("imageWidth")
                    val h = img.optInt("imageHeight")
                    out += MediaInfo(
                        sourceUrl = finalUrl,
                        key = "tiktok:$id#$i",
                        platform = Platform.TIKTOK,
                        mediaType = MediaType.IMAGE,
                        title = if (images.length() > 1) "$title (${i + 1}/${images.length()})" else title,
                        author = author,
                        thumbnailUrl = imgUrl,
                        width = w,
                        height = h,
                        durationMs = 0,
                        variants = listOf(
                            MediaVariant(imgUrl, "Original", w, h, -1, false, MediaInfo.shortSide(w, h).coerceAtLeast(1000)),
                        ),
                        audioUrl = null,
                        extension = "jpg",
                    )
                }
            }
            if (out.isEmpty()) throw ExtractionException("This photo post has no downloadable images.")
            return out
        }

        if (video == null) throw ExtractionException("TikTok didn't return video data for this link.")
        val variants = mutableListOf<MediaVariant>()
        val info = video.optJSONArray("bitrateInfo")
        if (info != null) {
            for (i in 0 until info.length()) {
                val entry = info.optJSONObject(i) ?: continue
                val play = entry.optJSONObject("PlayAddr") ?: continue
                val urlList = play.optJSONArray("UrlList") ?: continue
                val u = urlList.optString(0)
                if (u.isBlank()) continue
                val w = play.optInt("Width")
                val h = play.optInt("Height")
                val size = play.optString("DataSize").toLongOrNull() ?: play.optLong("DataSize", -1)
                val q = MediaInfo.shortSide(w, h)
                variants += MediaVariant(
                    url = u,
                    label = if (q > 0) "${q}p" else entry.optString("GearName").ifBlank { "Video" },
                    width = w,
                    height = h,
                    sizeBytes = if (size > 0) size else -1,
                    watermarked = false,
                    quality = q,
                )
            }
        }
        val playAddr = video.optString("playAddr")
        if (playAddr.isNotBlank()) {
            val w = video.optInt("width")
            val h = video.optInt("height")
            val q = MediaInfo.shortSide(w, h)
            variants += MediaVariant(playAddr, if (q > 0) "${q}p" else "Standard", w, h, -1, false, q)
        }
        val distinct = variants.distinctBy { it.url }
        if (distinct.isEmpty()) throw ExtractionException("No downloadable video was found for this link.")

        val w = video.optInt("width")
        val h = video.optInt("height")
        val duration = video.optLong("duration") * 1000
        val music = item.optJSONObject("music")?.optString("playUrl").orEmpty().ifBlank { null }
        return listOf(
            MediaInfo(
                sourceUrl = finalUrl,
                key = "tiktok:$id#0",
                platform = Platform.TIKTOK,
                mediaType = MediaType.VIDEO,
                title = title,
                author = author,
                thumbnailUrl = cover,
                width = w,
                height = h,
                durationMs = duration,
                variants = distinct,
                audioUrl = music,
                extension = "mp4",
            ),
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Source 2: tikwm.com public resolver
    // ---------------------------------------------------------------------------------------------

    private fun fromTikwm(url: String): List<MediaInfo> {
        val api = "https://www.tikwm.com/api/?hd=1&url=" + URLEncoder.encode(url, "UTF-8")
        var json = JSONObject(Http.getPage(api, Http.UA_MOBILE).body)
        if (json.optInt("code", -1) != 0 && json.optString("msg").contains("limit", ignoreCase = true)) {
            Thread.sleep(1500)
            json = JSONObject(Http.getPage(api, Http.UA_MOBILE).body)
        }
        if (json.optInt("code", -1) != 0) {
            val msg = json.optString("msg")
            throw ExtractionException(
                if (msg.isBlank()) "Couldn't read this TikTok link. It may be private or removed."
                else "Couldn't read this TikTok link: $msg",
            )
        }
        val d = json.optJSONObject("data") ?: throw ExtractionException("Couldn't read this TikTok link.")
        val id = d.optString("id")
        if (id.isBlank()) throw ExtractionException("Couldn't read this TikTok link.")
        val authorObj = d.optJSONObject("author")
        val author = authorObj?.optString("unique_id").orEmpty().ifBlank { authorObj?.optString("nickname").orEmpty() }
            .ifBlank { "unknown" }
        val title = d.optString("title").ifBlank { "TikTok by @$author" }
        val cover = abs(d.optString("origin_cover").ifBlank { d.optString("cover") }).ifBlank { null }

        val images = d.optJSONArray("images")
        if (images != null && images.length() > 0) {
            val out = mutableListOf<MediaInfo>()
            for (i in 0 until images.length()) {
                val u = abs(images.optString(i))
                if (u.isBlank()) continue
                out += MediaInfo(
                    sourceUrl = url,
                    key = "tiktok:$id#$i",
                    platform = Platform.TIKTOK,
                    mediaType = MediaType.IMAGE,
                    title = if (images.length() > 1) "$title (${i + 1}/${images.length()})" else title,
                    author = author,
                    thumbnailUrl = u,
                    width = 0,
                    height = 0,
                    durationMs = 0,
                    variants = listOf(MediaVariant(u, "Original", 0, 0, -1, false, 1000)),
                    audioUrl = null,
                    extension = "jpg",
                )
            }
            if (out.isNotEmpty()) return out
        }

        val variants = mutableListOf<MediaVariant>()
        val hd = abs(d.optString("hdplay"))
        val sd = abs(d.optString("play"))
        val wm = abs(d.optString("wmplay"))
        if (hd.isNotBlank()) variants += MediaVariant(hd, "HD (no watermark)", 0, 0, d.optLong("hd_size", -1), false, 1080)
        if (sd.isNotBlank()) variants += MediaVariant(sd, "Standard (no watermark)", 0, 0, d.optLong("size", -1), false, 576)
        if (wm.isNotBlank()) variants += MediaVariant(wm, "With watermark", 0, 0, d.optLong("wm_size", -1), true, 540)
        if (variants.isEmpty()) throw ExtractionException("No downloadable video was found for this link.")

        val music = abs(d.optString("music").ifBlank { d.optJSONObject("music_info")?.optString("play").orEmpty() })
            .ifBlank { null }
        return listOf(
            MediaInfo(
                sourceUrl = url,
                key = "tiktok:$id#0",
                platform = Platform.TIKTOK,
                mediaType = MediaType.VIDEO,
                title = title,
                author = author,
                thumbnailUrl = cover,
                width = 0,
                height = 0,
                durationMs = d.optLong("duration") * 1000,
                variants = variants,
                audioUrl = music,
                extension = "mp4",
            ),
        )
    }

    private fun abs(u: String): String = if (u.startsWith("/")) "https://www.tikwm.com$u" else u
}
