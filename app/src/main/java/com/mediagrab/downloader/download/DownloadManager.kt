package com.mediagrab.downloader.download

import android.content.Context
import android.net.Uri
import com.mediagrab.downloader.data.AppDatabase
import com.mediagrab.downloader.data.AppSettings
import com.mediagrab.downloader.data.DownloadEntity
import com.mediagrab.downloader.data.SettingsStore
import com.mediagrab.downloader.data.mediaTypeEnum
import com.mediagrab.downloader.data.platformEnum
import com.mediagrab.downloader.data.statusEnum
import com.mediagrab.downloader.model.DownloadStatus
import com.mediagrab.downloader.model.ImageFormat
import com.mediagrab.downloader.model.MediaInfo
import com.mediagrab.downloader.model.MediaType
import com.mediagrab.downloader.network.ExtractionException
import com.mediagrab.downloader.network.MediaResolver
import com.mediagrab.downloader.network.NetworkMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap

/** What happened when a batch of resolved media was added to the queue. */
data class EnqueueResult(val added: Int, val duplicates: Int)

/** Speed / progress numbers the UI shows for a running download. */
data class LiveProgress(val bytes: Long, val total: Long, val bytesPerSecond: Long)

/**
 * Owns the download queue. Persists everything in Room so the queue survives app restarts, runs up to
 * `concurrency` downloads in parallel, and supports pause, resume (HTTP Range), cancel and retry.
 */
class DownloadManager(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val storage: StorageManager,
    private val network: NetworkMonitor,
    private val resolver: MediaResolver,
    private val notifier: Notifier,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dao = db.downloadDao()
    private val engine = DownloadEngine()
    private val post = PostProcessor()
    private val schedulerLock = Mutex()

    private class Running(val job: Job, @Volatile var call: Call?) {
        @Volatile var stopReason: StopReason = StopReason.NONE
    }

    private enum class StopReason { NONE, PAUSE, CANCEL, WAITING_FOR_NETWORK }

    private val running = ConcurrentHashMap<Long, Running>()

    private val _progress = MutableStateFlow<Map<Long, LiveProgress>>(emptyMap())
    val progress: StateFlow<Map<Long, LiveProgress>> = _progress

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    /** One-shot messages for the UI (snackbars). */
    val events: SharedFlow<String> = _events

    private val _activeCount = MutableStateFlow(0)
    val activeCount: StateFlow<Int> = _activeCount

    private val _waitingReason = MutableStateFlow<String?>(null)
    /** Non-null when queued downloads are held back (offline / Wi-Fi only). */
    val waitingReason: StateFlow<String?> = _waitingReason

    init {
        scope.launch {
            dao.resetInterrupted()
            scheduleNext()
        }
        // Re-evaluate the queue whenever the network or relevant settings change.
        scope.launch {
            network.state.collectLatest { state ->
                val s = settings.value
                if (!canRun(state.online, state.unmetered, s)) {
                    running.forEach { (_, r) ->
                        r.stopReason = StopReason.WAITING_FOR_NETWORK
                        r.call?.cancel()
                        r.job.cancel()
                    }
                }
                scheduleNext()
            }
        }
        scope.launch {
            settings.state.collectLatest { scheduleNext() }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Adding downloads
    // ---------------------------------------------------------------------------------------------

    suspend fun enqueue(infos: List<MediaInfo>): EnqueueResult {
        val s = settings.value
        var added = 0
        var duplicates = 0
        for (info in infos) {
            val existing = dao.getByKey(info.key)
            if (existing != null) {
                val status = existing.statusEnum
                // A failed or cancelled earlier attempt is revived instead of counted as a duplicate.
                if (status == DownloadStatus.FAILED || status == DownloadStatus.CANCELLED) {
                    dao.deleteByIds(listOf(existing.id))
                } else if (status == DownloadStatus.COMPLETED && existing.fileUri != null && !storage.exists(Uri.parse(existing.fileUri))) {
                    // File was deleted outside the app; allow downloading it again.
                    dao.deleteByIds(listOf(existing.id))
                } else {
                    duplicates++
                    continue
                }
            }
            val variant = info.pickVariant(s.videoQuality, s.imageQuality, s.preferNoWatermark)
            if (variant == null) {
                duplicates += 0
                continue
            }
            val audioOnly = s.audioOnly && info.mediaType == MediaType.VIDEO
            val id = dao.insert(
                DownloadEntity(
                    dedupKey = info.key,
                    sourceUrl = info.sourceUrl,
                    platform = info.platform.name,
                    mediaType = info.mediaType.name,
                    title = info.title,
                    author = info.author,
                    thumbnailUrl = info.thumbnailUrl,
                    mediaUrl = variant.url,
                    extension = info.extension,
                    status = DownloadStatus.QUEUED.name,
                    totalBytes = variant.sizeBytes,
                    width = variant.width.takeIf { it > 0 } ?: info.width,
                    height = variant.height.takeIf { it > 0 } ?: info.height,
                    durationMs = info.durationMs,
                    watermarked = variant.watermarked,
                    audioOnly = audioOnly,
                    createdAt = System.currentTimeMillis(),
                ),
            )
            if (id > 0) added++ else duplicates++
        }
        if (added > 0) scheduleNext()
        return EnqueueResult(added, duplicates)
    }

    // ---------------------------------------------------------------------------------------------
    // Controls
    // ---------------------------------------------------------------------------------------------

    fun pause(ids: Collection<Long>) = scope.launch {
        for (id in ids) {
            val r = running[id]
            if (r != null) {
                r.stopReason = StopReason.PAUSE
                r.call?.cancel()
                r.job.cancel()
            } else {
                val e = dao.get(id) ?: continue
                if (e.statusEnum == DownloadStatus.QUEUED) dao.setStatus(id, DownloadStatus.PAUSED.name, null)
            }
        }
    }

    fun resume(ids: Collection<Long>) = scope.launch {
        for (id in ids) {
            val e = dao.get(id) ?: continue
            if (e.statusEnum == DownloadStatus.PAUSED) dao.setStatus(id, DownloadStatus.QUEUED.name, null)
        }
        scheduleNext()
    }

    fun pauseAll() = scope.launch {
        val all = dao.byStatus(DownloadStatus.DOWNLOADING.name) + dao.byStatus(DownloadStatus.QUEUED.name)
        pause(all.map { it.id })
    }

    fun resumeAll() = scope.launch {
        resume(dao.byStatus(DownloadStatus.PAUSED.name).map { it.id })
    }

    fun cancel(ids: Collection<Long>) = scope.launch {
        for (id in ids) {
            val r = running[id]
            if (r != null) {
                r.stopReason = StopReason.CANCEL
                r.call?.cancel()
                r.job.cancel()
            } else {
                val e = dao.get(id) ?: continue
                val st = e.statusEnum
                if (st != DownloadStatus.COMPLETED && st != DownloadStatus.CANCELLED) {
                    dao.setStatus(id, DownloadStatus.CANCELLED.name, "Cancelled")
                    tempFile(id).delete()
                }
            }
        }
    }

    fun retry(ids: Collection<Long>) = scope.launch {
        for (id in ids) {
            val e = dao.get(id) ?: continue
            val st = e.statusEnum
            if (st == DownloadStatus.FAILED || st == DownloadStatus.CANCELLED) {
                dao.update(e.copy(status = DownloadStatus.QUEUED.name, message = null, retryCount = 0, bytesDownloaded = 0))
                tempFile(id).delete()
            }
        }
        scheduleNext()
    }

    fun retryAllFailed() = scope.launch {
        retry(dao.byStatus(DownloadStatus.FAILED.name).map { it.id })
    }

    /** Removes entries from the list. With [deleteFiles] the saved media files are deleted too. */
    fun remove(ids: Collection<Long>, deleteFiles: Boolean) = scope.launch {
        cancel(ids).join()
        val entities = dao.getAll(ids.toList())
        for (e in entities) {
            running[e.id]?.job?.join()
            tempFile(e.id).delete()
            if (deleteFiles && e.fileUri != null) storage.delete(Uri.parse(e.fileUri))
        }
        dao.deleteByIds(ids.toList())
    }

    fun clearHistory() = scope.launch {
        dao.hideFinishedFromHistory()
        dao.deleteFailedAndCancelled()
    }

    // ---------------------------------------------------------------------------------------------
    // Scheduler
    // ---------------------------------------------------------------------------------------------

    private fun canRun(online: Boolean, unmetered: Boolean, s: AppSettings): Boolean =
        online && (!s.wifiOnly || unmetered)

    private suspend fun scheduleNext(): Unit = schedulerLock.withLock {
        val s = settings.value
        val net = network.state.value
        val queued = dao.byStatus(DownloadStatus.QUEUED.name)
        if (!canRun(net.online, net.unmetered, s)) {
            _waitingReason.value = when {
                queued.isEmpty() -> null
                !net.online -> "Waiting for a network connection"
                else -> "Waiting for Wi-Fi (Wi-Fi only is on)"
            }
            publishActive()
            return@withLock
        }
        _waitingReason.value = null
        var free = s.concurrency - running.size
        for (entity in queued) {
            if (free <= 0) break
            if (running.containsKey(entity.id)) continue
            start(entity)
            free--
        }
        publishActive()
    }

    private fun publishActive() {
        _activeCount.value = running.size
        if (running.isEmpty()) notifier.onIdle()
    }

    private fun start(entity: DownloadEntity) {
        val id = entity.id
        val holder = arrayOfNulls<Running>(1)
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { run(id, holder[0]!!) }
        val r = Running(job, null)
        holder[0] = r
        running[id] = r
        job.start()
    }

    private suspend fun run(id: Long, r: Running) {
        var failure: Throwable? = null
        try {
            dao.setStatus(id, DownloadStatus.DOWNLOADING.name, null)
            notifier.onActive()
            execute(id, r)
        } catch (t: Throwable) {
            failure = t
        } finally {
            _progress.value = _progress.value - id
            finish(id, r, failure)
        }
    }

    private suspend fun finish(id: Long, r: Running, failure: Throwable?) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            try {
                when {
                    failure == null -> Unit
                    r.stopReason == StopReason.PAUSE -> dao.setStatus(id, DownloadStatus.PAUSED.name, null)
                    r.stopReason == StopReason.CANCEL -> {
                        dao.setStatus(id, DownloadStatus.CANCELLED.name, "Cancelled")
                        tempFile(id).delete()
                    }
                    r.stopReason == StopReason.WAITING_FOR_NETWORK -> dao.setStatus(id, DownloadStatus.QUEUED.name, null)
                    failure is CancellationException -> dao.setStatus(id, DownloadStatus.QUEUED.name, null)
                    else -> handleFailure(id, failure)
                }
            } catch (ignored: Throwable) {
                // Never let bookkeeping crash the queue.
            } finally {
                running.remove(id)
                scheduleNext()
            }
        }
    }

    private suspend fun handleFailure(id: Long, t: Throwable) {
        val e = dao.get(id) ?: return
        val s = settings.value
        val message = describe(t)
        val retryable = isRetryable(t)
        if (s.autoRetry && retryable && e.retryCount < s.maxRetries) {
            val next = e.retryCount + 1
            dao.setRetry(id, next, "Retrying ($next/${s.maxRetries}): $message")
            dao.setStatus(id, DownloadStatus.QUEUED.name, "Retrying ($next/${s.maxRetries}): $message")
            // Back off without holding a download slot.
            scope.launch {
                delay(minOf(30_000L, 2_000L * (1L shl minOf(next, 4))))
                scheduleNext()
            }
            return
        }
        dao.setStatus(id, DownloadStatus.FAILED.name, message)
        notifier.onFailed(e.title, message)
        _events.tryEmit("Download failed: $message")
    }

    private fun isRetryable(t: Throwable): Boolean = when (t) {
        is HttpFailure -> t.code == 408 || t.code == 429 || t.code >= 500 || t.code == 403
        is UnknownHostException, is SocketTimeoutException -> true
        is StorageException -> false
        is NotMediaException -> true
        is IOException -> true
        else -> false
    }

    private fun describe(t: Throwable): String = when (t) {
        is HttpFailure -> when (t.code) {
            403, 410 -> "The link expired or access was denied (HTTP ${t.code})"
            404 -> "The file no longer exists (HTTP 404)"
            429 -> "Too many requests; the server asked to slow down"
            else -> "Server error (HTTP ${t.code})"
        }
        is UnknownHostException -> "No internet connection"
        is SocketTimeoutException -> "The connection timed out"
        is NotMediaException -> "The server didn't return a media file"
        is ExtractionException -> t.message ?: "Couldn't read this link"
        is StorageException -> t.message ?: "Couldn't save the file"
        is IOException -> t.message?.takeIf { it.isNotBlank() } ?: "Network error"
        else -> t.message ?: "Unexpected error"
    }

    // ---------------------------------------------------------------------------------------------
    // One download
    // ---------------------------------------------------------------------------------------------

    private fun tempFile(id: Long): File = File(File(context.cacheDir, "downloads").apply { mkdirs() }, "$id.part")

    private suspend fun execute(id: Long, r: Running) {
        var e = dao.get(id) ?: return
        val s = settings.value
        val headers = resolver.downloadHeaders(e.platformEnum)
        val temp = tempFile(id)

        // Media links expire. If an old, resumed download was queued a long time ago, fetch a fresh one.
        if (e.retryCount > 0 || System.currentTimeMillis() - e.createdAt > LINK_MAX_AGE_MS) {
            refreshLink(e)?.let { fresh ->
                if (fresh != e.mediaUrl) {
                    dao.setMediaUrl(id, fresh)
                    e = e.copy(mediaUrl = fresh)
                    temp.delete()
                }
            }
        }

        var lastBytes = 0L
        var lastTime = System.nanoTime()
        var speed = 0L
        val size = engine.download(
            url = e.mediaUrl,
            target = temp,
            headers = resolver.downloadHeaders(e.platformEnum) + headers,
            onCall = { r.call = it },
            onProgress = { bytes, total ->
                val now = System.nanoTime()
                val dt = (now - lastTime) / 1e9
                if (dt >= 0.5) {
                    speed = ((bytes - lastBytes) / dt).toLong().coerceAtLeast(0)
                    lastBytes = bytes
                    lastTime = now
                }
                _progress.value = _progress.value + (id to LiveProgress(bytes, total, speed))
                scope.launch { dao.setProgress(id, bytes, total) }
                notifier.onProgress(_progress.value)
            },
        )

        dao.setStatus(id, DownloadStatus.PROCESSING.name, null)
        val fresh = dao.get(id) ?: return
        var work = temp
        var extension = fresh.extension
        var type = fresh.mediaTypeEnum
        val cleanup = mutableListOf<File>()

        if (fresh.audioOnly && type == MediaType.VIDEO) {
            val audio = post.extractAudio(temp, temp.parentFile!!)
            if (audio != null) {
                work = audio
                extension = "m4a"
                type = MediaType.AUDIO
                cleanup += audio
            } else {
                _events.tryEmit("No audio track could be extracted; saved the video instead.")
            }
        } else if ((type == MediaType.IMAGE) && s.imageFormat != ImageFormat.ORIGINAL) {
            val converted = post.convertImage(temp, s.imageFormat, temp.parentFile!!)
            if (converted != null) {
                work = converted
                extension = converted.extension
                cleanup += converted
            }
        }

        val name = NameBuilder.build(s.namingTemplate, fresh, extension)
        val saved = try {
            storage.save(
                temp = work,
                displayName = name,
                mime = MimeTypes.forExtension(extension),
                platform = fresh.platformEnum,
                type = type,
                settings = s,
            )
        } finally {
            cleanup.forEach { it.delete() }
        }
        temp.delete()

        val inspected = MediaInspector(context).inspect(saved.uri, type)
        dao.update(
            (dao.get(id) ?: return).copy(
                status = DownloadStatus.COMPLETED.name,
                mediaType = type.name,
                extension = extension,
                fileName = saved.displayName,
                fileUri = saved.uri.toString(),
                relativePath = saved.relativePath,
                fileSize = if (saved.size > 0) saved.size else size,
                bytesDownloaded = size,
                totalBytes = size,
                width = inspected.width.takeIf { it > 0 } ?: fresh.width,
                height = inspected.height.takeIf { it > 0 } ?: fresh.height,
                durationMs = inspected.durationMs.takeIf { it > 0 } ?: fresh.durationMs,
                fps = inspected.fps,
                message = null,
                completedAt = System.currentTimeMillis(),
                inHistory = s.keepHistory,
            ),
        )
        notifier.onCompleted(fresh.title, s)
    }

    /** Looks the link up again and returns a fresh media URL of the same kind, or null if unavailable. */
    private suspend fun refreshLink(e: DownloadEntity): String? {
        return try {
            val s = settings.value
            val index = e.dedupKey.substringAfter('#', "0").toIntOrNull() ?: 0
            val infos = resolver.resolve(e.sourceUrl)
            val info = infos.firstOrNull { it.key == e.dedupKey } ?: infos.getOrNull(index) ?: return null
            info.pickVariant(s.videoQuality, s.imageQuality, s.preferNoWatermark)?.url
        } catch (ignored: CancellationException) {
            throw CancellationException("cancelled")
        } catch (ignored: Exception) {
            null
        }
    }

    private companion object {
        const val LINK_MAX_AGE_MS = 15 * 60 * 1000L
    }
}
