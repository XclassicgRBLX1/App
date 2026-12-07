package com.mediagrab.downloader.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediagrab.downloader.data.mediaTypeEnum
import com.mediagrab.downloader.data.statusEnum
import com.mediagrab.downloader.model.DownloadStatus
import com.mediagrab.downloader.ui.AnimatedProgressBar
import com.mediagrab.downloader.ui.EmptyState
import com.mediagrab.downloader.ui.GlassCard
import com.mediagrab.downloader.ui.MainViewModel
import com.mediagrab.downloader.ui.MediaThumbnail
import com.mediagrab.downloader.ui.PreviewState
import com.mediagrab.downloader.ui.SectionTitle
import com.mediagrab.downloader.ui.formatBytes
import com.mediagrab.downloader.ui.openMedia
import com.mediagrab.downloader.ui.readClipboard

@Composable
fun HomeScreen(
    vm: MainViewModel,
    onOpenDownloads: () -> Unit,
    onOpenLibrary: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val previews by vm.previews.collectAsStateWithLifecycle()
    val clipboard by vm.clipboardLinks.collectAsStateWithLifecycle()
    val stats by vm.stats.collectAsStateWithLifecycle()
    val storage by vm.storage.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val waiting by vm.waitingReason.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }

    val recent = remember(downloads) {
        downloads.filter { it.statusEnum == DownloadStatus.COMPLETED && it.fileUri != null }
            .sortedByDescending { it.completedAt }
            .take(12)
    }
    val activeCount = downloads.count { it.statusEnum == DownloadStatus.DOWNLOADING || it.statusEnum == DownloadStatus.PROCESSING }
    val queuedCount = downloads.count { it.statusEnum == DownloadStatus.QUEUED }
    val selectedCount = previews.count { it.selected && it.state is PreviewState.Ready }

    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
    ) {
        item {
            Column(Modifier.padding(top = 8.dp)) {
                Text("MediaGrab", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "TikTok and Pinterest downloads for editors and creators",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        val info = storage
        if (info != null && info.isLow) {
            item {
                GlassCard(Modifier.fillMaxWidth(), highlight = true) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error)
                        Column {
                            Text("Storage is almost full", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Only ${formatBytes(info.freeBytes)} left. Free some space or enable auto-cleanup in Settings.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        if (clipboard.isNotEmpty()) {
            item {
                GlassCard(Modifier.fillMaxWidth(), onClick = { vm.useClipboardLinks() }, highlight = true) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Filled.ContentPaste, null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (clipboard.size == 1) "Link found on clipboard" else "${clipboard.size} links found on clipboard",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                clipboard.first().url,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = { vm.useClipboardLinks() }) { Text("Paste") }
                        TextButton(onClick = { vm.dismissClipboard() }) { Text("Dismiss") }
                    }
                }
            }
        }

        item {
            GlassCard(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Paste a TikTok or Pinterest link") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    maxLines = 4,
                    shape = MaterialTheme.shapes.medium,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(
                        onClick = {
                            val clip = readClipboard(context)
                            if (clip.isNullOrBlank()) vm.say("The clipboard is empty.") else text = clip
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.ContentPaste, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Paste")
                    }
                    Button(
                        onClick = {
                            if (vm.addText(text) > 0) text = ""
                        },
                        enabled = text.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) { Text("Preview") }
                }
            }
        }

        if (previews.isNotEmpty()) {
            item {
                SectionTitle("Ready to download") {
                    TextButton(onClick = { vm.clearPreviews() }) { Text("Clear") }
                }
            }
            items(previews, key = { it.id }) { item ->
                PreviewCard(
                    item = item,
                    settings = settings,
                    onToggle = { vm.togglePreview(item.id) },
                    onRemove = { vm.removePreview(item.id) },
                    onRetry = { vm.retryPreview(item.id) },
                )
            }
            item {
                Button(
                    onClick = { vm.downloadSelected() },
                    enabled = selectedCount > 0,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Icon(Icons.Filled.Download, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (selectedCount == 0) "Select something to download" else "Download $selectedCount")
                }
            }
        }

        if (activeCount > 0 || queuedCount > 0 || waiting != null) {
            item {
                GlassCard(Modifier.fillMaxWidth(), onClick = onOpenDownloads) {
                    val known = progress.values.filter { it.total > 0 }
                    val fraction = if (known.isNotEmpty()) {
                        (known.sumOf { it.bytes }.toFloat() / known.sumOf { it.total }.toFloat())
                    } else null
                    Text(
                        "$activeCount active" + if (queuedCount > 0) ", $queuedCount queued" else "",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (waiting != null) {
                        Text(waiting.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(8.dp))
                    AnimatedProgressBar(fraction)
                }
            }
        }

        item { SectionTitle("Your stats") }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("Downloads", stats.total.toString(), Modifier.weight(1f))
                    StatTile("Storage used", formatBytes(stats.bytes), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("TikTok", stats.tiktok.toString(), Modifier.weight(1f))
                    StatTile("Pinterest", stats.pinterest.toString(), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("Videos", stats.videos.toString(), Modifier.weight(1f))
                    StatTile("Images", stats.images.toString(), Modifier.weight(1f))
                }
            }
        }

        item {
            SectionTitle("Recently downloaded") {
                if (recent.isNotEmpty()) TextButton(onClick = onOpenLibrary) { Text("Open library") }
            }
        }
        if (recent.isEmpty()) {
            item {
                EmptyState(
                    Icons.Filled.Download,
                    "Nothing downloaded yet",
                    "Paste a TikTok or Pinterest link above to get started.",
                )
            }
        } else {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(recent, key = { it.id }) { e ->
                        MediaThumbnail(
                            e.fileUri,
                            e.mediaTypeEnum,
                            Modifier.width(110.dp).height(150.dp).clickable { openMedia(context, e) },
                        )
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    GlassCard(modifier) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
