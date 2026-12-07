package com.mediagrab.downloader.network

import com.mediagrab.downloader.model.ParsedLink
import com.mediagrab.downloader.model.Platform
import java.net.URI

data class ParseResult(
    val links: List<ParsedLink>,
    /** Links that were found more than once in the same text. */
    val duplicatesRemoved: Int,
    /** Other http(s) links that belong to neither supported platform. */
    val unsupported: List<String>,
)

object LinkParser {

    private val supportedRegex = Regex(
        """(?<![a-z0-9@.\-])(?:https?://)?(?:[a-z0-9-]+\.)*(?:tiktok\.com|pinterest\.[a-z]{2,3}(?:\.[a-z]{2})?|pin\.it)(?:/[^\s<>"'“”]*)?""",
        RegexOption.IGNORE_CASE,
    )
    private val pinterestHost = Regex("""(^|\.)pinterest\.[a-z]{2,3}(\.[a-z]{2})?$""")
    private val anyUrlRegex = Regex("""https?://[^\s<>"'“”]+""", RegexOption.IGNORE_CASE)
    private val trailingJunk = charArrayOf('.', ',', ';', ':', ')', ']', '}', '!', '?', '\'', '"')

    private val tiktokVideoPath = Regex("""/(?:@[^/]+/)?(?:video|photo)/\d+""", RegexOption.IGNORE_CASE)
    private val tiktokLegacyPath = Regex("""^/v/\d+""")
    private val pinterestPinPath = Regex("""/pin/(?:[^/]*--)?\d+""", RegexOption.IGNORE_CASE)

    fun parse(text: String): ParseResult {
        val seen = LinkedHashMap<String, ParsedLink>()
        var duplicates = 0
        val supportedRanges = mutableListOf<IntRange>()

        for (match in supportedRegex.findAll(text)) {
            supportedRanges += match.range
            val cleaned = clean(match.value)
            if (cleaned.isEmpty()) continue
            val url = if (cleaned.startsWith("http", ignoreCase = true)) cleaned else "https://$cleaned"
            val platform = detectPlatform(url)
            if (platform == Platform.UNKNOWN) continue
            val normalized = normalize(url)
            if (seen.containsKey(normalized)) {
                duplicates++
            } else {
                seen[normalized] = ParsedLink(url = url, platform = platform, problem = validate(url, platform))
            }
        }

        val unsupported = anyUrlRegex.findAll(text)
            .filter { m -> supportedRanges.none { it.first <= m.range.first && it.last >= m.range.last } }
            .map { clean(it.value) }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()

        return ParseResult(seen.values.toList(), duplicates, unsupported)
    }

    fun detectPlatform(url: String): Platform {
        val host = hostOf(url) ?: return Platform.UNKNOWN
        return when {
            host == "tiktok.com" || host.endsWith(".tiktok.com") -> Platform.TIKTOK
            host == "pin.it" -> Platform.PINTEREST
            pinterestHost.containsMatchIn(host) -> Platform.PINTEREST
            else -> Platform.UNKNOWN
        }
    }

    /** Returns a human-readable problem, or null if the link looks like a single downloadable post. */
    fun validate(url: String, platform: Platform = detectPlatform(url)): String? {
        val host = hostOf(url) ?: return "This doesn't look like a valid link."
        val path = pathOf(url)
        return when (platform) {
            Platform.TIKTOK -> {
                val isShortHost = host.startsWith("vm.") || host.startsWith("vt.")
                val ok = tiktokVideoPath.containsMatchIn(path) ||
                    tiktokLegacyPath.containsMatchIn(path) ||
                    (isShortHost && path.length > 1) ||
                    (path.startsWith("/t/") && path.length > 3)
                if (ok) null else "This TikTok link doesn't point to a single video. Profiles, tags and sounds can't be downloaded."
            }
            Platform.PINTEREST -> {
                when {
                    host == "pin.it" && path.length > 1 -> null
                    pinterestPinPath.containsMatchIn(path) -> null
                    else -> "Only individual Pinterest Pin links are supported (boards and profiles can't be downloaded)."
                }
            }
            Platform.UNKNOWN -> "Only TikTok and Pinterest links are supported."
        }
    }

    /** Canonical form used to detect the same link pasted twice. */
    fun normalize(url: String): String {
        val withScheme = if (url.startsWith("http", ignoreCase = true)) url else "https://$url"
        return try {
            val uri = URI(withScheme)
            val host = (uri.host ?: return withScheme.lowercase()).lowercase().removePrefix("www.")
            val path = (uri.path ?: "").trimEnd('/')
            "$host$path"
        } catch (ignored: Exception) {
            withScheme.lowercase().substringBefore('?').substringBefore('#').trimEnd('/')
        }
    }

    private fun clean(raw: String): String = raw.trim().trimEnd(*trailingJunk)

    private fun hostOf(url: String): String? = try {
        URI(if (url.startsWith("http", ignoreCase = true)) url else "https://$url").host?.lowercase()
    } catch (ignored: Exception) {
        null
    }

    private fun pathOf(url: String): String = try {
        URI(if (url.startsWith("http", ignoreCase = true)) url else "https://$url").path ?: ""
    } catch (ignored: Exception) {
        ""
    }
}
