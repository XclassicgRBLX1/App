package com.mediagrab.downloader.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediagrab.downloader.data.DownloadEntity
import com.mediagrab.downloader.data.mediaTypeEnum
import com.mediagrab.downloader.data.platformEnum
import com.mediagrab.downloader.data.statusEnum
import com.mediagrab.downloader.download.LiveProgress
import com.mediagrab.downloader.model.DownloadStatus
import com.mediagrab.downloader.model.Platform
import com.mediagrab.downloader.ui.AnimatedProgressBar
import com.mediagrab.downloader.ui.EmptyState
import com.mediagrab.downloader.ui.GlassCard
import com.mediagrab.downloader.ui.MainViewModel
import com.mediagrab.downloader.ui.MediaThumbnail
import com.mediagrab.downloader.ui.PlatformBadge
import com.mediagrab.downloader.ui.formatBytes
import com.mediagrab.downloader.ui.formatDate
import com.mediagrab.downloader.ui.formatSpeed
import com.mediagrab.downloader.ui.openMedia

private enum class DownloadTab(val label: String) {
    ACTIVE("Active"),
    QUEUED("Queued"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    HISTORY("History"),
}

@Composable
fun DownloadsScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val storage by vm.storage.collectAsStateWithLifecycle()
    val waiting by vm.waitingReason.collectAsStateWithLifecycle()
    val loaded by vm.downloadsLoaded.collectAsStateWithLifecycle()
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    var platformFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val tab = DownloadTab.entries[tabIndex]

    fun inTab(e: DownloadEntity, t: DownloadTab): Boolean = when (t) {
        DownloadTab.ACTIVE -> e.statusEnum == DownloadStatus.DOWNLOADING || e.statusEnum == DownloadStatus.PROCESSING
        DownloadTab.QUEUED -> e.statusEnum == DownloadStatus.QUEUED || e.statusEnum == DownloadStatus.PAUSED
        DownloadTab.COMPLETED -> e.statusEnum == DownloadStatus.COMPLETED && e.inHistory
        DownloadTab.FAILED -> e.statusEnum == DownloadStatus.FAILED || e.statusEnum == DownloadStatus.CANCELLED
        DownloadTab.HISTORY -> e.inHistory && (e.statusEnum == DownloadStatus.COMPLETED ||
            e.statusEnum == DownloadStatus.FAILED || e.statusEnum == DownloadStatus.CANCELLED)
    }

    val byPlatform = downloads.filter { platformFilter == null || it.platform == platformFilter }
    val shown = byPlatform.filter { inTab(it, tab) }.let { list ->
        when (tab) {
            DownloadTab.COMPLETED, DownloadTab.HISTORY -> list.sortedByDescending { maxOf(it.completedAt, it.createdAt) }
            else -> list
        }
    }

    Column(modifier) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
            Text("Downloads", style = MaterialTheme.typography.headlineMedium)
            val info = storage
            if (info != null) {
                Spacer(Modifier.height(8.dp))
                val used = info.appBytes
                Text(
                    "Downloaded media: ${formatBytes(used)}" +
                        if (info.freeBytes >= 0) "  |  ${formatBytes(info.freeBytes)} free on device" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (info.isLow) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (info.totalBytes > 0 && info.freeBytes >= 0) {
                    Spacer(Modifier.height(6.dp))
                    AnimatedProgressBar(1f - info.freeBytes.toFloat() / info.totalBytes.toFloat())
                }
            }
            val reason = waiting
            if (reason != null) {
                Spacer(Modifier.height(6.dp))
                Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }

        ScrollableTabRow(
            selectedTabIndex = tabIndex,
            edgePadding = 8.dp,
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            divider = {},
        ) {
            DownloadTab.entries.forEachIndexed { i, t ->
                val count = byPlatform.count { inTab(it, t) }
                Tab(
                    selected = tabIndex == i,
                    onClick = { tabIndex = i },
                    text = { Text(if (count > 0) "${t.label} ($count)" else t.label) },
                )
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(selected = platformFilter == null, onClick = { platformFilter = null }, label = { Text("All") })
            FilterChip(
                selected = platformFilter == Platform.TIKTOK.name,
                onClick = { platformFilter = Platform.TIKTOK.name },
                label = { Text("TikTok") },
            )
            FilterChip(
                selected = platformFilter == Platform.PINTEREST.name,
                onClick = { platformFilter = Platform.PINTEREST.name },
                label = { Text("Pinterest") },
            )
            Spacer(Modifier.weight(1f))
            when (tab) {
                DownloadTab.ACTIVE, DownloadTab.QUEUED -> {
                    TextButton(onClick = { vm.pauseAll() }) { Text("Pause all") }
                    TextButton(onClick = { vm.resumeAll() }) { Text("Resume all") }
                }
                DownloadTab.FAILED -> TextButton(onClick = { vm.retryAllFailed() }) { Text("Retry all") }
                DownloadTab.HISTORY, DownloadTab.COMPLETED -> TextButton(onClick = { confirmClear = true }) { Text("Clear") }
            }
        }

        LazyColumn(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
        ) {
            if (!loaded) {
                items(3) {
                    com.mediagrab.downloader.ui.PreviewSkeleton()
                }
            } else if (shown.isEmpty()) {
                item {
                    EmptyState(
                        Icons.Filled.Download,
                        when (tab) {
                            DownloadTab.ACTIVE -> "Nothing downloading"
                            DownloadTab.QUEUED -> "Queue is empty"
                            DownloadTab.COMPLETED -> "No completed downloads"
                            DownloadTab.FAILED -> "No failed downloads"
                            DownloadTab.HISTORY -> "History is empty"
                        },
                        "Downloads you start from Home or Batch show up here.",
                    )
                }
            } else {
                items(shown, key = { it.id }) { e ->
                    DownloadRow(e, progress[e.id], vm)
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear history?") },
            text = {
                Text("This clears the finished entries from this list and removes failed ones. Your downloaded files stay in the Media Library and on your device.")
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearHistory()
                    confirmClear = false
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DownloadRow(e: DownloadEntity, live: LiveProgress?, vm: MainViewModel) {
    val context = LocalContext.current
    val status = e.statusEnum
    val bytes = live?.bytes ?: e.bytesDownloaded
    val total = live?.total?.takeIf { it > 0 } ?: e.totalBytes
    val fraction: Float? = when {
        status == DownloadStatus.PROCESSING -> null
        total > 0 -> (bytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        status == DownloadStatus.DOWNLOADING -> null
        else -> 0f
    }

    GlassCard(Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            MediaThumbnail(
                if (status == DownloadStatus.COMPLETED && e.fileUri != null) e.fileUri else e.thumbnailUrl,
                e.mediaTypeEnum,
                Modifier.size(64.dp),
                showTypeBadge = false,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(e.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PlatformBadge(e.platformEnum)
                    Text(
                        "@${e.author}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val line = when (status) {
                    DownloadStatus.DOWNLOADING -> buildString {
                        append(formatBytes(bytes))
                        if (total > 0) append(" of ${formatBytes(total)}")
                        val speed = live?.bytesPerSecond ?: 0L
                        if (speed > 0) append("  |  ${formatSpeed(speed)}")
                    }
                    DownloadStatus.PROCESSING -> "Saving file..."
                    DownloadStatus.QUEUED -> e.message ?: "Waiting in queue"
                    DownloadStatus.PAUSED -> "Paused at ${formatBytes(bytes)}"
                    DownloadStatus.COMPLETED -> "${formatBytes(e.fileSize)}  |  ${formatDate(e.completedAt)}"
                    DownloadStatus.FAILED -> e.message ?: "Failed"
                    DownloadStatus.CANCELLED -> "Cancelled"
                }
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (status == DownloadStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (status == DownloadStatus.DOWNLOADING || status == DownloadStatus.PROCESSING) {
            Spacer(Modifier.height(10.dp))
            AnimatedProgressBar(fraction)
        } else if (status == DownloadStatus.PAUSED && fraction != null && fraction > 0f) {
            Spacer(Modifier.height(10.dp))
            AnimatedProgressBar(fraction)
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            when (status) {
                DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
                    IconButton(onClick = { vm.pause(listOf(e.id)) }) { Icon(Icons.Filled.Pause, "Pause") }
                    IconButton(onClick = { vm.cancel(listOf(e.id)) }) { Icon(Icons.Filled.Close, "Cancel") }
                }
                DownloadStatus.PROCESSING -> Unit
                DownloadStatus.PAUSED -> {
                    IconButton(onClick = { vm.resume(listOf(e.id)) }) { Icon(Icons.Filled.PlayArrow, "Resume") }
                    IconButton(onClick = { vm.cancel(listOf(e.id)) }) { Icon(Icons.Filled.Close, "Cancel") }
                }
                DownloadStatus.FAILED, DownloadStatus.CANCELLED -> {
                    IconButton(onClick = { vm.retry(listOf(e.id)) }) { Icon(Icons.Filled.Refresh, "Retry") }
                    IconButton(onClick = { vm.remove(listOf(e.id), deleteFiles = false) }) { Icon(Icons.Filled.Delete, "Remove") }
                }
                DownloadStatus.COMPLETED -> {
                    IconButton(onClick = { openMedia(context, e) }) { Icon(Icons.Filled.OpenInNew, "Open") }
                    IconButton(onClick = { vm.hideFromHistory(listOf(e.id)) }) { Icon(Icons.Filled.Close, "Hide from list") }
                }
            }
        }
    }
}
