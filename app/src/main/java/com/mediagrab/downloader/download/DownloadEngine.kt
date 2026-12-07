package com.mediagrab.downloader.download

import com.mediagrab.downloader.network.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** The server answered with an error status. */
class HttpFailure(val code: Int) : IOException("HTTP $code")

/** The server sent a web page (e.g. a block page) instead of media. */
class NotMediaException(contentType: String) : IOException("Server returned $contentType instead of media")

/**
 * Streams a URL into a file. Supports resuming (HTTP Range) so paused or interrupted downloads
 * continue where they stopped instead of starting over.
 */
class DownloadEngine(private val client: OkHttpClient = Http.client) {

    /**
     * @param onCall receives the in-flight call so the owner can cancel it to unblock a stalled read
     * @param onProgress (bytesSoFar, totalBytesOrMinusOne)
     * @return total size of the finished file
     */
    suspend fun download(
        url: String,
        target: File,
        headers: Map<String, String>,
        onCall: (Call) -> Unit,
        onProgress: (Long, Long) -> Unit,
    ): Long = withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        var attemptedWithoutRange = false
        var result = RETRY_FROM_SCRATCH
        while (result == RETRY_FROM_SCRATCH) {
            val existing = if (target.exists()) target.length() else 0L
            val builder = Request.Builder()
                .url(url)
                .header("User-Agent", Http.UA_MOBILE)
                .header("Accept", "*/*")
            headers.forEach { (k, v) -> builder.header(k, v) }
            if (existing > 0 && !attemptedWithoutRange) builder.header("Range", "bytes=$existing-")

            val call = client.newCall(builder.build())
            onCall(call)
            val outcome = call.execute().use { response ->
                if (response.code == 416 && existing > 0) {
                    // The partial file doesn't match the server's copy; start over once.
                    return@use RETRY_FROM_SCRATCH
                }
                if (!response.isSuccessful) throw HttpFailure(response.code)
                val body = response.body ?: throw IOException("Empty response")
                val type = body.contentType()?.toString().orEmpty()
                if (type.startsWith("text/") || type.contains("json", ignoreCase = true)) throw NotMediaException(type)

                val resumed = response.code == 206 && existing > 0
                val startAt = if (resumed) existing else 0L
                val length = body.contentLength()
                val total = if (length >= 0) startAt + length else -1L

                var written = startAt
                var lastReport = 0L
                FileOutputStream(target, resumed).use { out ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            written += read
                            val now = System.nanoTime()
                            if (now - lastReport > REPORT_INTERVAL_NS) {
                                lastReport = now
                                onProgress(written, total)
                            }
                        }
                    }
                }
                if (total > 0 && written != total) throw IOException("Download ended early ($written of $total bytes)")
                onProgress(written, if (total > 0) total else written)
                written
            }
            if (outcome == RETRY_FROM_SCRATCH) {
                target.delete()
                attemptedWithoutRange = true
            }
            result = outcome
        }
        result
    }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
        const val REPORT_INTERVAL_NS = 250_000_000L
        const val RETRY_FROM_SCRATCH = -2L
    }
}
