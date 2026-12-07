package com.mediagrab.downloader.network

import com.mediagrab.downloader.model.MediaInfo
import com.mediagrab.downloader.model.MediaType
import com.mediagrab.downloader.model.MediaVariant
import com.mediagrab.downloader.model.Platform
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/**
 * Resolves public Pinterest Pin links (pinterest.* and pin.it short links).
 *
 * Order of attempts: Pinterest's public pin resource endpoint, then the JSON embedded in the
 * pin's web page, then the page's Open Graph tags. Everything used here is publicly visible
 * without logging in. Pinterest can change any of these at any time.
 */
class PinterestExtractor {

    private val pinIdRegex = Regex("""/pin/(?:[^/]*--)?(\d+)""", RegexOption.IGNORE_CASE)
    private val pwsScriptRegex = Regex(
        """<script[^>]*id="__PWS_(?:INITIAL_PROPS|DATA)__"[^>]*>(.*?)</script>""",
        setOf(RegexOption.DOT_MATCHES_ALL),
    )

    fun resolve(sourceUrl: String): List<MediaInfo> {
        var html: String? = null
        var canonicalUrl = sourceUrl
        var pinId = pinIdRegex.find(sourceUrl)?.groupValues?.get(1)

        if (pinId == null) {
            // pin.it short link: follow the redirect to find the real pin id.
            val page = try {
                Http.getPage(sourceUrl, Http.UA_DESKTOP)
            } catch (e: IOException) {
                throw ExtractionException("Couldn't reach Pinterest. Check your internet connection.", e)
            }
            html = page.body
            canonicalUrl = page.finalUrl
            pinId = pinIdRegex.find(page.finalUrl)?.groupValues?.get(1)
                ?: throw ExtractionException("This link doesn't lead to a Pinterest Pin.")
        }

        var data: JSONObject? = try {
            fromResourceEndpoint(pinId)
        } catch (ignored: Exception) {
            null
        }

        if (data == null) {
            if (html == null) {
                html = try {
                    Http.getPage("https://www.pinterest.com/pin/$pinId/", Http.UA_DESKTOP).body
                } catch (e: IOException) {
                    throw ExtractionException("Couldn't reach Pinterest. Check your internet connection.", e)
                }
            }
            data = try {
                findInPage(html, pinId)
            } catch (ignored: JSONException) {
                null
            }
        }

        if (data != null) {
            val infos = build(data, pinId, canonicalUrl)
            if (infos.isNotEmpty()) return infos
        }

        return fromOpenGraph(html.orEmpty(), pinId, canonicalUrl)
    }

    // ---------------------------------------------------------------------------------------------
    // Data sources
    // ---------------------------------------------------------------------------------------------

    private fun fromResourceEndpoint(pinId: String): JSONObject? {
        val options = """{"options":{"id":"$pinId","field_set_key":"detailed"},"context":{}}"""
        val url = "https://www.pinterest.com/resource/PinResource/get/".toHttpUrl().newBuilder()
            .addQueryParameter("source_url", "/pin/$pinId/")
            .addQueryParameter("data", options)
            .build()
            .toString()
        val page = Http.getPage(
            url,
            Http.UA_DESKTOP,
            mapOf(
                "Accept" to "application/json",
                "X-Requested-With" to "XMLHttpRequest",
                "X-Pinterest-AppState" to "active",
            ),
        )
        if (page.code != 200) return null
        return JSONObject(page.body).optJSONObject("resource_response")?.optJSONObject("data")
    }

    private fun findInPage(html: String, pinId: String): JSONObject? {
        for (match in pwsScriptRegex.findAll(html)) {
            val root = try {
                JSONObject(match.groupValues[1])
            } catch (ignored: JSONException) {
                continue
            }
            findPin(root, pinId)?.let { return it }
        }
        return null
    }

    private fun findPin(node: Any?, pinId: String): JSONObject? {
        when (node) {
            is JSONObject -> {
                if (node.optString("id") == pinId &&
                    (node.has("videos") || node.has("images") || node.has("story_pin_data"))
                ) {
                    return node
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    findPin(node.opt(keys.next()), pinId)?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findPin(node.opt(i), pinId)?.let { return it }
                }
            }
        }
        return null
    }

    // ---------------------------------------------------------------------------------------------
    // Building MediaInfo
    // ---------------------------------------------------------------------------------------------

    private fun build(data: JSONObject, pinId: String, canonicalUrl: String): List<MediaInfo> {
        val title = listOf(
            data.optString("title"),
            data.optString("grid_title"),
            data.optString("seo_title"),
            data.optString("description").take(80),
        ).firstOrNull { it.isNotBlank() } ?: "Pinterest pin $pinId"
        val pinner = data.optJSONObject("pinner")
        val author = listOf(
            pinner?.optString("username").orEmpty(),
            pinner?.optString("full_name").orEmpty(),
        ).firstOrNull { it.isNotBlank() } ?: "unknown"
        val images = data.optJSONObject("images")
        val thumb = images?.optJSONObject("736x")?.optString("url").orEmpty()
            .ifBlank { images?.optJSONObject("474x")?.optString("url").orEmpty() }
            .ifBlank { images?.optJSONObject("orig")?.optString("url").orEmpty() }
            .ifBlank { null }

        // Idea / story pins consist of several pages.
        val story = data.optJSONObject("story_pin_data")
        val pages = story?.optJSONArray("pages")
        if (pages != null && pages.length() > 0) {
            val out = mutableListOf<MediaInfo>()
            for (p in 0 until pages.length()) {
                val blocks = pages.optJSONObject(p)?.optJSONArray("blocks") ?: continue
                for (b in 0 until blocks.length()) {
                    val block = blocks.optJSONObject(b) ?: continue
                    val videoList = block.optJSONObject("video")?.optJSONObject("video_list")
                    val imageSet = block.optJSONObject("image")?.optJSONObject("images")
                    val idx = out.size
                    when {
                        videoList != null -> {
                            val variants = videoVariants(videoList)
                            if (variants.isNotEmpty()) {
                                out += videoInfo(canonicalUrl, "pinterest:$pinId#$idx", title, author, thumb, variants)
                            }
                        }
                        imageSet != null -> {
                            val variants = imageVariants(imageSet)
                            if (variants.isNotEmpty()) {
                                out += imageInfo(canonicalUrl, "pinterest:$pinId#$idx", title, author, variants)
                            }
                        }
                    }
                }
            }
            if (out.isNotEmpty()) {
                return if (out.size == 1) out else out.mapIndexed { i, m -> m.copy(title = "$title (${i + 1}/${out.size})") }
            }
        }

        val videoList = data.optJSONObject("videos")?.optJSONObject("video_list")
        if (videoList != null && videoList.length() > 0) {
            val variants = videoVariants(videoList)
            if (variants.isEmpty()) {
                throw ExtractionException(
                    "This Pin's video is only offered as a streaming format that can't be downloaded.",
                )
            }
            return listOf(videoInfo(canonicalUrl, "pinterest:$pinId#0", title, author, thumb, variants))
        }

        if (images != null) {
            val variants = imageVariants(images)
            if (variants.isNotEmpty()) {
                return listOf(imageInfo(canonicalUrl, "pinterest:$pinId#0", title, author, variants))
            }
        }
        return emptyList()
    }

    private fun videoVariants(videoList: JSONObject): List<MediaVariant> {
        val out = mutableListOf<MediaVariant>()
        var hlsUrl: String? = null
        val keys = videoList.keys()
        while (keys.hasNext()) {
            val entry = videoList.optJSONObject(keys.next()) ?: continue
            val u = entry.optString("url")
            if (u.isBlank()) continue
            val w = entry.optInt("width")
            val h = entry.optInt("height")
            val q = MediaInfo.shortSide(w, h)
            when {
                u.contains(".mp4") -> out += MediaVariant(u, if (q > 0) "${q}p" else "Video", w, h, -1, false, q)
                u.contains(".m3u8") && hlsUrl == null -> hlsUrl = u
            }
        }
        if (out.isEmpty() && hlsUrl != null) {
            // Pinterest keeps a progressive MP4 next to the HLS playlist; derive and verify it.
            val derived = hlsUrl.replace("/hls/", "/720p/").replace(".m3u8", ".mp4")
            if (derived != hlsUrl && Http.exists(derived)) {
                out += MediaVariant(derived, "720p", 0, 0, -1, false, 720)
            }
        }
        return out.distinctBy { it.url }
    }

    private fun imageVariants(images: JSONObject): List<MediaVariant> {
        val out = mutableListOf<MediaVariant>()
        val orig = images.optJSONObject("orig") ?: images.optJSONObject("originals")
        if (orig != null) {
            val u = orig.optString("url")
            if (u.isNotBlank()) {
                val w = orig.optInt("width")
                val h = orig.optInt("height")
                out += MediaVariant(u, "Original", w, h, -1, false, MediaInfo.shortSide(w, h).coerceAtLeast(1000))
            }
        }
        val isGif = out.firstOrNull()?.url?.substringBefore('?')?.endsWith(".gif", ignoreCase = true) == true
        if (!isGif) {
            val medium = images.optJSONObject("736x")
            val u = medium?.optString("url").orEmpty()
            if (u.isNotBlank()) {
                val w = medium?.optInt("width") ?: 0
                val h = medium?.optInt("height") ?: 0
                out += MediaVariant(u, "Medium (736px)", w, h, -1, false, 736)
            }
        }
        return out.distinctBy { it.url }
    }

    private fun videoInfo(
        sourceUrl: String,
        key: String,
        title: String,
        author: String,
        thumb: String?,
        variants: List<MediaVariant>,
    ): MediaInfo {
        val best = variants.maxByOrNull { it.quality }
        return MediaInfo(
            sourceUrl = sourceUrl,
            key = key,
            platform = Platform.PINTEREST,
            mediaType = MediaType.VIDEO,
            title = title,
            author = author,
            thumbnailUrl = thumb,
            width = best?.width ?: 0,
            height = best?.height ?: 0,
            durationMs = 0,
            variants = variants,
            audioUrl = null,
            extension = "mp4",
        )
    }

    private fun imageInfo(
        sourceUrl: String,
        key: String,
        title: String,
        author: String,
        variants: List<MediaVariant>,
    ): MediaInfo {
        val best = variants.maxByOrNull { it.quality }
        val ext = extensionOf(best?.url.orEmpty())
        return MediaInfo(
            sourceUrl = sourceUrl,
            key = key,
            platform = Platform.PINTEREST,
            mediaType = if (ext == "gif") MediaType.GIF else MediaType.IMAGE,
            title = title,
            author = author,
            thumbnailUrl = variants.minByOrNull { it.quality }?.url,
            width = best?.width ?: 0,
            height = best?.height ?: 0,
            durationMs = 0,
            variants = variants,
            audioUrl = null,
            extension = ext,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Open Graph fallback
    // ---------------------------------------------------------------------------------------------

    private fun fromOpenGraph(html: String, pinId: String, canonicalUrl: String): List<MediaInfo> {
        val title = meta(html, "og:title") ?: meta(html, "twitter:title") ?: "Pinterest pin $pinId"
        val video = meta(html, "og:video") ?: meta(html, "og:video:url") ?: meta(html, "twitter:player:stream")
        val image = meta(html, "og:image") ?: meta(html, "twitter:image")

        if (video != null && video.contains(".mp4")) {
            val v = MediaVariant(video, "Video", 0, 0, -1, false, 720)
            return listOf(videoInfo(canonicalUrl, "pinterest:$pinId#0", title, "unknown", image, listOf(v)))
        }
        if (image != null) {
            val variants = mutableListOf<MediaVariant>()
            val originalUrl = image.replace(Regex("""i\.pinimg\.com/[^/]+/"""), "i.pinimg.com/originals/")
            if (originalUrl != image && Http.exists(originalUrl)) {
                variants += MediaVariant(originalUrl, "Original", 0, 0, -1, false, 2000)
            }
            variants += MediaVariant(image, "Medium", 0, 0, -1, false, 736)
            return listOf(imageInfo(canonicalUrl, "pinterest:$pinId#0", title, "unknown", variants))
        }
        throw ExtractionException(
            "Couldn't read this Pin. It may be private, removed, or Pinterest asked for a login.",
        )
    }

    private fun meta(html: String, name: String): String? {
        val n = Regex.escape(name)
        val forward = Regex("""<meta[^>]+(?:property|name)=["']$n["'][^>]+content=["']([^"']*)["']""", RegexOption.IGNORE_CASE)
        val reverse = Regex("""<meta[^>]+content=["']([^"']*)["'][^>]+(?:property|name)=["']$n["']""", RegexOption.IGNORE_CASE)
        val value = forward.find(html)?.groupValues?.get(1) ?: reverse.find(html)?.groupValues?.get(1)
        return value?.let { unescapeHtml(it) }?.takeIf { it.isNotBlank() }
    }

    private fun unescapeHtml(s: String): String = s
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")

    private fun extensionOf(url: String): String {
        val ext = url.substringBefore('?').substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg", "jpeg" -> "jpg"
            "png" -> "png"
            "webp" -> "webp"
            "gif" -> "gif"
            else -> "jpg"
        }
    }
}
