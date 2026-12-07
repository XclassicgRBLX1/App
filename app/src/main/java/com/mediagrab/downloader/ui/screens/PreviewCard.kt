package com.mediagrab.downloader.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mediagrab.downloader.data.AppSettings
import com.mediagrab.downloader.model.MediaType
import com.mediagrab.downloader.ui.GlassCard
import com.mediagrab.downloader.ui.MediaThumbnail
import com.mediagrab.downloader.ui.PlatformBadge
import com.mediagrab.downloader.ui.Pill
import com.mediagrab.downloader.ui.PreviewItem
import com.mediagrab.downloader.ui.PreviewSkeleton
import com.mediagrab.downloader.ui.PreviewState
import com.mediagrab.downloader.ui.formatBytes
import com.mediagrab.downloader.ui.formatDuration
import com.mediagrab.downloader.ui.formatResolution

/** Preview of a resolved link, shown before anything is downloaded. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PreviewCard(
    item: PreviewItem,
    settings: AppSettings,
    onToggle: () -> Unit,
    onRemove: () -> Unit,
    onRetry: () -> Unit,
) {
    when (val state = item.state) {
        PreviewState.Loading -> PreviewSkeleton()
        is PreviewState.Failed -> GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Filled.ErrorOutline, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(22.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PlatformBadge(item.link.platform)
                    Text(item.link.url, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(state.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                }
                if (item.link.problem == null) {
                    IconButton(onClick = onRetry) { Icon(Icons.Filled.Refresh, "Retry") }
                }
                IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, "Remove") }
            }
        }
        is PreviewState.Ready -> {
            val first = state.infos.first()
            val variant = first.pickVariant(settings.videoQuality, settings.imageQuality, settings.preferNoWatermark)
            val totalSize = state.infos.sumOf { info ->
                info.pickVariant(settings.videoQuality, settings.imageQuality, settings.preferNoWatermark)?.sizeBytes?.takeIf { it > 0 } ?: 0L
            }
            GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onToggle, highlight = item.selected) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MediaThumbnail(first.thumbnailUrl, first.mediaType, Modifier.width(84.dp).height(112.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PlatformBadge(first.platform)
                            Spacer(Modifier.weight(1f))
                            Checkbox(checked = item.selected, onCheckedChange = { onToggle() })
                            IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Filled.Close, "Remove", modifier = Modifier.size(18.dp))
                            }
                        }
                        Text(
                            first.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "@${first.author}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Pill(first.mediaType.label)
                            if (state.infos.size > 1) Pill("${state.infos.size} items")
                            val w = variant?.width?.takeIf { it > 0 } ?: first.width
                            val h = variant?.height?.takeIf { it > 0 } ?: first.height
                            if (w > 0 && h > 0) Pill(formatResolution(w, h))
                            else if (variant != null && variant.label.isNotBlank()) Pill(variant.label)
                            if (first.mediaType == MediaType.VIDEO && first.durationMs > 0) Pill(formatDuration(first.durationMs))
                            if (totalSize > 0) Pill(formatBytes(totalSize))
                            if (first.mediaType == MediaType.VIDEO && variant != null) {
                                if (variant.watermarked) Pill("Watermark", tint = MaterialTheme.colorScheme.error)
                                else Pill("No watermark", tint = MaterialTheme.colorScheme.secondary)
                            }
                            if (state.allDuplicates) Pill("Already downloaded", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}
