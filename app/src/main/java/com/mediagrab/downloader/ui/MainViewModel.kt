package com.mediagrab.downloader.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mediagrab.downloader.MediaGrabApp
import com.mediagrab.downloader.data.AppSettings
import com.mediagrab.downloader.data.CollectionEntity
import com.mediagrab.downloader.data.DownloadEntity
import com.mediagrab.downloader.data.Presets
import com.mediagrab.downloader.data.mediaTypeEnum
import com.mediagrab.downloader.data.platformEnum
import com.mediagrab.downloader.data.statusEnum
import com.mediagrab.downloader.data.tagList
import com.mediagrab.downloader.download.MediaDetails
import com.mediagrab.downloader.download.NameBuilder
import com.mediagrab.downloader.download.StorageInfo
import com.mediagrab.downloader.model.DownloadStatus
import com.mediagrab.downloader.model.MediaInfo
import com.mediagrab.downloader.model.MediaType
import com.mediagrab.downloader.model.ParsedLink
import com.mediagrab.downloader.model.Platform
import com.mediagrab.downloader.network.ExtractionException
import com.mediagrab.downloader.network.LinkParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale

sealed interface PreviewState {
    data object Loading : PreviewState
    data class Ready(val infos: List<MediaInfo>, val alreadyHave: Set<String>) : PreviewState {
        val allDuplicates: Boolean get() = infos.isNotEmpty() && infos.all { it.key in alreadyHave }
    }
    data class Failed(val message: String) : PreviewState
}

data class PreviewItem(
    val id: Long,
    val link: ParsedLink,
    val state: PreviewState,
    val selected: Boolean,
)

enum class LibrarySort(val label: String) {
    NEWEST("Newest"),
    OLDEST("Oldest"),
    LARGEST("Largest"),
    SMALLEST("Smallest"),
    TYPE("Media type"),
}

data class LibraryFilter(
    val query: String = "",
    val type: MediaType? = null,
    val platform: Platform? = null,
    val favoritesOnly: Boolean = false,
    val collectionId: Long? = null,
    val sort: LibrarySort = LibrarySort.NEWEST,
)

data class Stats(
    val total: Int = 0,
    val tiktok: Int = 0,
    val pinterest: Int = 0,
    val videos: Int = 0,
    val images: Int = 0,
    val bytes: Long = 0,
    val failed: Int = 0,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val graph = (app as MediaGrabApp).graph
    private val dao = graph.db.downloadDao()
    private val collectionDao = graph.db.collectionDao()
    private val manager = graph.manager

    val settings: StateFlow<AppSettings> = graph.settings.state
    val progress = manager.progress
    val waitingReason = manager.waitingReason
    val activeCount = manager.activeCount

    val downloads: StateFlow<List<DownloadEntity>> = dao.observeAll()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val downloadsLoaded = MutableStateFlow(false)

    val collections: StateFlow<List<CollectionEntity>> = collectionDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Index of the selected bottom-navigation tab (kept here so it survives rotation and share intents). */
    val tab = MutableStateFlow(0)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val messages: SharedFlow<String> = _messages

    // --- Link previews / batch ---------------------------------------------------------------------

    private val _previews = MutableStateFlow<List<PreviewItem>>(emptyList())
    val previews: StateFlow<List<PreviewItem>> = _previews
    private var nextPreviewId = 1L
    private val resolveGate = Semaphore(4)

    private val _clipboardLinks = MutableStateFlow<List<ParsedLink>>(emptyList())
    val clipboardLinks: StateFlow<List<ParsedLink>> = _clipboardLinks
    private var dismissedClipboard: String? = null

    // --- Library -----------------------------------------------------------------------------------

    private val _filter = MutableStateFlow(LibraryFilter())
    val filter: StateFlow<LibraryFilter> = _filter

    val library: StateFlow<List<DownloadEntity>> = combine(downloads, _filter) { all, f ->
        applyFilter(all.filter { it.statusEnum == DownloadStatus.COMPLETED && it.fileUri != null }, f)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val stats: StateFlow<Stats> = downloads.map { all ->
        val done = all.filter { it.statusEnum == DownloadStatus.COMPLETED }
        Stats(
            total = done.size,
            tiktok = done.count { it.platformEnum == Platform.TIKTOK },
            pinterest = done.count { it.platformEnum == Platform.PINTEREST },
            videos = done.count { it.mediaTypeEnum == MediaType.VIDEO },
            images = done.count { it.mediaTypeEnum == MediaType.IMAGE || it.mediaTypeEnum == MediaType.GIF },
            bytes = done.sumOf { it.fileSize.coerceAtLeast(0) },
            failed = all.count { it.statusEnum == DownloadStatus.FAILED },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, Stats())

    private val _storage = MutableStateFlow<StorageInfo?>(null)
    val storage: StateFlow<StorageInfo?> = _storage

    init {
        viewModelScope.launch { manager.events.collect { _messages.emit(it) } }
        viewModelScope.launch {
            downloads.collect { downloadsLoaded.value = true }
        }
        viewModelScope.launch(Dispatchers.IO) {
            runAutoCleanup()
            refreshStorage()
        }
        viewModelScope.launch {
            // Refresh the storage numbers whenever the set of completed files changes.
            stats.collect { refreshStorage() }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Messages
    // ---------------------------------------------------------------------------------------------

    fun say(message: String) {
        _messages.tryEmit(message)
    }

    // ---------------------------------------------------------------------------------------------
    // Adding links
    // ---------------------------------------------------------------------------------------------

    /** Finds TikTok / Pinterest links in [text] and starts resolving them. Returns how many were added. */
    fun addText(text: String): Int {
        val result = LinkParser.parse(text)
        if (result.links.isEmpty()) {
            say(
                if (result.unsupported.isNotEmpty()) "Only TikTok and Pinterest links are supported."
                else "No TikTok or Pinterest link found in that text.",
            )
            return 0
        }
        val existing = _previews.value.map { LinkParser.normalize(it.link.url) }.toSet()
        var added = 0
        var already = result.duplicatesRemoved
        for (link in result.links) {
            if (LinkParser.normalize(link.url) in existing) {
                already++
                continue
            }
            val id = nextPreviewId++
            if (link.problem != null) {
                _previews.update { it + PreviewItem(id, link, PreviewState.Failed(link.problem), false) }
            } else {
                _previews.update { it + PreviewItem(id, link, PreviewState.Loading, false) }
                resolveLink(id, link.url)
            }
            added++
        }
        if (already > 0) say("$already duplicate link${if (already == 1) "" else "s"} skipped.")
        return added
    }

    private fun resolveLink(id: Long, url: String) {
        viewModelScope.launch {
            val state: PreviewState = try {
                resolveGate.withPermit {
                    val infos = graph.resolver.resolve(url)
                    val have = infos.filter { info ->
                        val e = dao.getByKey(info.key)
                        e != null && e.statusEnum != DownloadStatus.FAILED && e.statusEnum != DownloadStatus.CANCELLED
                    }.map { it.key }.toSet()
                    PreviewState.Ready(infos, have)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ExtractionException) {
                PreviewState.Failed(e.message ?: "Couldn't read this link.")
            } catch (e: IOException) {
                PreviewState.Failed("Couldn't reach the server. Check your connection and tap retry.")
            } catch (e: Exception) {
                PreviewState.Failed("Something went wrong reading this link (${e.javaClass.simpleName}).")
            }
            updatePreview(id) {
                it.copy(state = state, selected = state is PreviewState.Ready && !state.allDuplicates)
            }
        }
    }

    private fun updatePreview(id: Long, transform: (PreviewItem) -> PreviewItem) {
        _previews.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    fun retryPreview(id: Long) {
        val item = _previews.value.firstOrNull { it.id == id } ?: return
        if (item.link.problem != null) return
        updatePreview(id) { it.copy(state = PreviewState.Loading, selected = false) }
        resolveLink(id, item.link.url)
    }

    fun togglePreview(id: Long) = updatePreview(id) {
        if (it.state is PreviewState.Ready) it.copy(selected = !it.selected) else it
    }

    fun selectAllPreviews(selected: Boolean) {
        _previews.update { list ->
            list.map { if (it.state is PreviewState.Ready) it.copy(selected = selected) else it }
        }
    }

    fun removePreview(id: Long) {
        _previews.update { list -> list.filterNot { it.id == id } }
    }

    fun clearPreviews() {
        _previews.value = emptyList()
    }

    /** Queues every selected, ready preview. */
    fun downloadSelected() {
        val chosen = _previews.value.filter { it.selected && it.state is PreviewState.Ready }
        if (chosen.isEmpty()) {
            say("Select at least one link to download.")
            return
        }
        viewModelScope.launch {
            val infos = chosen.flatMap { (it.state as PreviewState.Ready).infos }
            val result = manager.enqueue(infos)
            val ids = chosen.map { it.id }.toSet()
            _previews.update { list -> list.filterNot { it.id in ids } }
            say(
                when {
                    result.added == 0 && result.duplicates > 0 -> "Already downloaded: nothing new was added."
                    result.duplicates > 0 -> "Added ${result.added} to the queue (${result.duplicates} duplicate${if (result.duplicates == 1) "" else "s"} skipped)."
                    else -> "Added ${result.added} to the queue."
                },
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Clipboard
    // ---------------------------------------------------------------------------------------------

    /** Looks for links in clipboard text. Called when the app comes to the foreground. */
    fun onClipboardText(text: String?, force: Boolean = false) {
        if (text.isNullOrBlank()) {
            if (force) say("The clipboard is empty.")
            _clipboardLinks.value = emptyList()
            return
        }
        if (!force && text == dismissedClipboard) return
        val links = LinkParser.parse(text).links
        val known = _previews.value.map { LinkParser.normalize(it.link.url) }.toSet()
        _clipboardLinks.value = links.filter { LinkParser.normalize(it.url) !in known }
        if (force && links.isEmpty()) say("No TikTok or Pinterest link found on the clipboard.")
        if (force) dismissedClipboard = null
        lastClipboard = text
    }

    private var lastClipboard: String? = null

    fun useClipboardLinks() {
        val links = _clipboardLinks.value
        if (links.isEmpty()) return
        addText(links.joinToString("\n") { it.url })
        _clipboardLinks.value = emptyList()
        dismissedClipboard = lastClipboard
    }

    fun dismissClipboard() {
        _clipboardLinks.value = emptyList()
        dismissedClipboard = lastClipboard
    }

    // ---------------------------------------------------------------------------------------------
    // Queue controls
    // ---------------------------------------------------------------------------------------------

    fun pause(ids: Collection<Long>) = manager.pause(ids)
    fun resume(ids: Collection<Long>) = manager.resume(ids)
    fun cancel(ids: Collection<Long>) = manager.cancel(ids)
    fun retry(ids: Collection<Long>) = manager.retry(ids)
    fun pauseAll() = manager.pauseAll()
    fun resumeAll() = manager.resumeAll()
    fun retryAllFailed() = manager.retryAllFailed()
    fun clearHistory() {
        manager.clearHistory()
        say("History cleared. Your files were kept.")
    }

    /** Hides finished items from the Downloads lists without touching the files or the library. */
    fun hideFromHistory(ids: Collection<Long>) {
        viewModelScope.launch { dao.setInHistory(ids.toList(), false) }
    }

    fun remove(ids: Collection<Long>, deleteFiles: Boolean) {
        manager.remove(ids, deleteFiles)
        say(if (deleteFiles) "Deleted ${ids.size} file${if (ids.size == 1) "" else "s"}." else "Removed from the list.")
    }

    /** Plain text list of completed downloads (source link per line) for exporting. */
    fun exportCompleted(): String {
        val done = downloads.value.filter { it.statusEnum == DownloadStatus.COMPLETED }
        return buildString {
            appendLine("# MediaGrab export - ${done.size} completed downloads")
            for (e in done) {
                appendLine(e.sourceUrl)
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Library
    // ---------------------------------------------------------------------------------------------

    fun updateFilter(transform: (LibraryFilter) -> LibraryFilter) = _filter.update(transform)

    private fun applyFilter(items: List<DownloadEntity>, f: LibraryFilter): List<DownloadEntity> {
        val q = f.query.trim().lowercase(Locale.getDefault())
        val filtered = items.filter { e ->
            (f.type == null || e.mediaTypeEnum == f.type || (f.type == MediaType.IMAGE && e.mediaTypeEnum == MediaType.GIF)) &&
                (f.platform == null || e.platformEnum == f.platform) &&
                (!f.favoritesOnly || e.favorite) &&
                (f.collectionId == null || e.collectionId == f.collectionId) &&
                (q.isEmpty() ||
                    e.title.lowercase().contains(q) ||
                    e.author.lowercase().contains(q) ||
                    (e.fileName?.lowercase()?.contains(q) == true) ||
                    e.tags.lowercase().contains(q))
        }
        return when (f.sort) {
            LibrarySort.NEWEST -> filtered.sortedByDescending { it.completedAt }
            LibrarySort.OLDEST -> filtered.sortedBy { it.completedAt }
            LibrarySort.LARGEST -> filtered.sortedByDescending { it.fileSize }
            LibrarySort.SMALLEST -> filtered.sortedBy { it.fileSize }
            LibrarySort.TYPE -> filtered.sortedWith(compareBy({ it.mediaType }, { -it.completedAt }))
        }
    }

    fun setFavorite(ids: Collection<Long>, favorite: Boolean) {
        viewModelScope.launch { dao.setFavorite(ids.toList(), favorite) }
    }

    fun addTags(ids: Collection<Long>, raw: String) {
        val newTags = raw.split(',', ' ', '#').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (newTags.isEmpty()) return
        viewModelScope.launch {
            for (e in dao.getAll(ids.toList())) {
                val merged = (e.tagList + newTags).distinct().joinToString(",")
                dao.setTags(listOf(e.id), merged)
            }
            say("Tagged ${ids.size} item${if (ids.size == 1) "" else "s"}.")
        }
    }

    fun clearTags(ids: Collection<Long>) {
        viewModelScope.launch { dao.setTags(ids.toList(), "") }
    }

    fun setCollection(ids: Collection<Long>, collectionId: Long?) {
        viewModelScope.launch {
            dao.setCollection(ids.toList(), collectionId)
            say(if (collectionId == null) "Removed from collection." else "Added to collection.")
        }
    }

    fun createCollection(name: String, thenAdd: Collection<Long> = emptyList()) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val id = collectionDao.insert(CollectionEntity(name = clean.take(40), createdAt = System.currentTimeMillis()))
            if (thenAdd.isNotEmpty()) dao.setCollection(thenAdd.toList(), id)
            say("Collection \"${clean.take(40)}\" created.")
        }
    }

    fun deleteCollection(id: Long) {
        viewModelScope.launch {
            collectionDao.clearFromDownloads(id)
            collectionDao.delete(id)
            if (_filter.value.collectionId == id) _filter.update { it.copy(collectionId = null) }
        }
    }

    fun renameCollection(id: Long, name: String) {
        val clean = name.trim().take(40)
        if (clean.isEmpty()) return
        viewModelScope.launch { collectionDao.rename(id, clean) }
    }

    /** Renames files to "<base>_001.ext", "<base>_002.ext" ... in the order the items are given. */
    fun bulkRename(ids: List<Long>, base: String) {
        val clean = NameBuilder.sanitize(base)
        viewModelScope.launch(Dispatchers.IO) {
            var ok = 0
            var failed = 0
            val items = dao.getAll(ids).sortedBy { it.completedAt }
            for ((i, e) in items.withIndex()) {
                val uri = e.fileUri?.let { Uri.parse(it) } ?: continue
                val ext = e.fileName?.substringAfterLast('.', "") ?: e.extension
                val newName = "${clean}_${String.format(Locale.US, "%03d", i + 1)}.$ext"
                try {
                    val (newUri, shownName) = graph.storage.rename(uri, newName)
                    val dir = e.relativePath?.substringBeforeLast('/', "").orEmpty()
                    dao.setFile(e.id, shownName, newUri.toString(), if (dir.isEmpty()) shownName else "$dir/$shownName")
                    ok++
                } catch (ignored: Exception) {
                    failed++
                }
            }
            say(
                if (failed == 0) "Renamed $ok file${if (ok == 1) "" else "s"}."
                else "Renamed $ok, couldn't rename $failed (Android can block renaming some files).",
            )
        }
    }

    suspend fun inspect(entity: DownloadEntity): MediaDetails = withContext(Dispatchers.IO) {
        val uri = entity.fileUri?.let { Uri.parse(it) } ?: return@withContext MediaDetails()
        graph.inspector.inspect(uri, entity.mediaTypeEnum)
    }

    // ---------------------------------------------------------------------------------------------
    // Settings & storage
    // ---------------------------------------------------------------------------------------------

    fun updateSettings(transform: (AppSettings) -> AppSettings) = graph.settings.update(transform)

    fun applyPreset(index: Int) {
        val preset = Presets.all.getOrNull(index) ?: return
        graph.settings.update(preset.apply)
        say("Preset \"${preset.name}\" applied.")
    }

    fun setSaveFolder(uri: Uri?) {
        graph.settings.update { it.copy(saveTreeUri = uri?.toString()) }
    }

    private suspend fun refreshStorage() {
        val bytes = withContext(Dispatchers.IO) { dao.completedBytes() }
        _storage.value = withContext(Dispatchers.IO) { graph.storage.storageInfo(bytes, settings.value.lowStorageMb) }
    }

    fun clearCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val busy = activeCount.value > 0
            var freed = 0L
            fun sizeOf(f: File): Long = if (f.isDirectory) f.listFiles()?.sumOf { sizeOf(it) } ?: 0L else f.length()
            val roots = listOfNotNull(app.cacheDir, app.externalCacheDir)
            for (root in roots) {
                for (child in root.listFiles().orEmpty()) {
                    // Keep partial downloads that are still in progress.
                    if (child.name == "downloads" && busy) continue
                    freed += sizeOf(child)
                    child.deleteRecursively()
                }
            }
            say("Cache cleared (${formatBytes(freed)} freed).")
            refreshStorage()
        }
    }

    private suspend fun runAutoCleanup() {
        val days = settings.value.autoCleanupDays
        if (days <= 0) return
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        val old = dao.completedOlderThan(cutoff)
        if (old.isEmpty()) return
        for (e in old) e.fileUri?.let { graph.storage.delete(Uri.parse(it)) }
        dao.deleteByIds(old.map { it.id })
        say("Auto-cleanup removed ${old.size} file${if (old.size == 1) "" else "s"} older than $days days.")
    }

    fun runCleanupNow() {
        viewModelScope.launch(Dispatchers.IO) { runAutoCleanup() }
    }
}
