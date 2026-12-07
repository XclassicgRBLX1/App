package com.mediagrab.downloader.network

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Thrown when a link can't be turned into downloadable media. The message is safe to show to users. */
class ExtractionException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** In-memory cookie store. TikTok's CDN needs the cookies set by the web page. */
class MemoryCookieJar : CookieJar {
    private val cookies = mutableListOf<Cookie>()

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        for (incoming in cookies) {
            this.cookies.removeAll { it.name == incoming.name && it.domain == incoming.domain && it.path == incoming.path }
            if (incoming.expiresAt > System.currentTimeMillis()) this.cookies.add(incoming)
        }
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        cookies.removeAll { it.expiresAt <= now }
        return cookies.filter { it.matches(url) }
    }

    @Synchronized
    fun headerFor(url: String): String? {
        val parsed = url.toHttpUrl()
        val matching = loadForRequest(parsed)
        if (matching.isEmpty()) return null
        return matching.joinToString("; ") { "${it.name}=${it.value}" }
    }

    @Synchronized
    fun clear() = cookies.clear()
}

object Http {
    const val UA_MOBILE =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/126.0.0.0 Mobile Safari/537.36"
    const val UA_DESKTOP =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/126.0.0.0 Safari/537.36"

    val cookieJar = MemoryCookieJar()

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(cookieJar)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    /** Result of a GET that also reports where redirects ended up. */
    data class Page(val body: String, val finalUrl: String, val code: Int)

    @Throws(IOException::class)
    fun getPage(url: String, userAgent: String, extraHeaders: Map<String, String> = emptyMap()): Page {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
        extraHeaders.forEach { (k, v) -> builder.header(k, v) }
        client.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            return Page(text, response.request.url.toString(), response.code)
        }
    }

    /**
     * Best-effort size lookup. Returns -1 when the server doesn't say.
     * Never throws; failures just mean "unknown size".
     */
    fun probeSize(url: String, headers: Map<String, String> = emptyMap()): Long {
        return try {
            val head = Request.Builder().url(url).head().header("User-Agent", UA_MOBILE)
            headers.forEach { (k, v) -> head.header(k, v) }
            client.newCall(head.build()).execute().use { r ->
                val length = r.header("Content-Length")?.toLongOrNull()
                if (r.isSuccessful && length != null && length > 0) return length
            }
            val ranged = Request.Builder().url(url).header("User-Agent", UA_MOBILE).header("Range", "bytes=0-0")
            headers.forEach { (k, v) -> ranged.header(k, v) }
            client.newCall(ranged.build()).execute().use { r ->
                val total = r.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                if (total != null && total > 0) total else -1L
            }
        } catch (ignored: Exception) {
            -1L
        }
    }

    /** True if the URL answers a HEAD request successfully. */
    fun exists(url: String, headers: Map<String, String> = emptyMap()): Boolean {
        return try {
            val head = Request.Builder().url(url).head().header("User-Agent", UA_DESKTOP)
            headers.forEach { (k, v) -> head.header(k, v) }
            client.newCall(head.build()).execute().use { it.isSuccessful }
        } catch (ignored: Exception) {
            false
        }
    }
}
