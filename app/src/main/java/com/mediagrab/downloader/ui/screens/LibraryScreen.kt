package com.mediagrab.downloader.ui.screens

import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediagrab.downloader.data.DownloadEntity
import com.mediagrab.downloader.data.mediaTypeEnum
import com.mediagrab.downloader.data.platformEnum
import com.mediagrab.downloader.data.tagList
import com.mediagrab.downloader.download.MediaDetails
import com.mediagrab.downloader.model.MediaType
import com.mediagrab.downloader.model.Platform
import com.mediagrab.downloader.ui.EmptyState
import com.mediagrab.downloader.ui.LibrarySort
import com.mediagrab.downloader.ui.MainViewModel
import com.mediagrab.downloader.ui.MediaThumbnail
import com.mediagrab.downloader.ui.PlatformBadge
import com.mediagrab.downloader.ui.Pill
import com.mediagrab.downloader.ui.copyText
import com.mediagrab.downloader.ui.formatBytes
import com.mediagrab.downloader.ui.formatDate
import com.mediagrab.downloader.ui.formatDuration
import com.mediagrab.downloader.ui.formatResolution
import com.mediagrab.downloader.ui.openMedia
import com.mediagrab.downloader.ui.shareMedia
import coil.compose.SubcomposeAsyncImage

private enum class LibraryDialog { NONE, TAG, COLLECTION_PICK, COLLECTION_NEW, RENAME, DELETE }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val items by vm.library.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val collections by vm.collections.collectAsStateWithLifecycle()
    val all by vm.downloads.collectAsStateWithLifecycle()

    var selected by remember { mutableStateOf(setOf<Long>()) }
    var detailId by remember { mutableStateOf<Long?>(null) }
    var dialog by remember { mutableStateOf(LibraryDialog.NONE) }
    var sortMenu by remember { mutableStateOf(false) }
    val selecting = selected.isNotEmpty()

    // Drop selections that no longer exist (deleted or renamed away).
    LaunchedEffect(items) {
        val ids = items.map { it.id }.toSet()
        if (selected.any { it !in ids }) selected = selected.filter { it in ids }.toSet()
    }

    Column(modifier) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
            Text("Media library", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = filter.query,
                onValueChange = { q -> vm.updateFilter { it.copy(query = q) } },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search title, creator, file name or tag") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = {
                    if (filter.query.isNotEmpty()) {
                        IconButton(onClick = { vm.updateFilter { it.copy(query = "") } }) { Icon(Icons.Filled.Close, "Clear search") }
                    }
                },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
            )
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item {
                FilterChip(selected = filter.type == null, onClick = { vm.updateFilter { it.copy(type = null) } }, label = { Text("All") })
            }
            item {
                FilterChip(selected = filter.type == MediaType.VIDEO, onClick = { vm.updateFilter { it.copy(type = MediaType.VIDEO) } }, label = { Text("Videos") })
            }
            item {
                FilterChip(selected = filter.type == MediaType.IMAGE, onClick = { vm.updateFilter { it.copy(type = MediaType.IMAGE) } }, label = { Text("Images") })
            }
            item {
                FilterChip(selected = filter.type == MediaType.AUDIO, onClick = { vm.updateFilter { it.copy(type = MediaType.AUDIO) } }, label = { Text("Audio") })
            }
            item {
                FilterChip(
                    selected = filter.platform == Platform.TIKTOK,
                    onClick = { vm.updateFilter { it.copy(platform = if (it.platform == Platform.TIKTOK) null else Platform.TIKTOK) } },
                    label = { Text("TikTok") },
                )
            }
            item {
                FilterChip(
                    selected = filter.platform == Platform.PINTEREST,
                    onClick = { vm.updateFilter { it.copy(platform = if (it.platform == Platform.PINTEREST) null else Platform.PINTEREST) } },
                    label = { Text("Pinterest") },
                )
            }
            item {
                FilterChip(
                    selected = filter.favoritesOnly,
                    onClick = { vm.updateFilter { it.copy(favoritesOnly = !it.favoritesOnly) } },
                    label = { Text("Favorites") },
                    leadingIcon = { Icon(Icons.Filled.Favorite, null, Modifier.size(16.dp)) },
                )
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item {
                Box {
                    TextButton(onClick = { sortMenu = true }) { Text("Sort: ${filter.sort.label}") }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                        LibrarySort.entries.forEach { s ->
                            DropdownMenuItem(
                                text = { Text(s.label) },
                                onClick = {
                                    vm.updateFilter { it.copy(sort = s) }
                                    sortMenu = false
                                },
                            )
                        }
                    }
                }
            }
            items(collections, key = { it.id }) { c ->
                FilterChip(
                    selected = filter.collectionId == c.id,
                    onClick = { vm.updateFilter { it.copy(collectionId = if (it.collectionId == c.id) null else c.id) } },
                    label = { Text(c.name) },
                    leadingIcon = { Icon(Icons.Filled.Folder, null, Modifier.size(16.dp)) },
                )
            }
            item {
                TextButton(onClick = { dialog = LibraryDialog.COLLECTION_NEW }) {
                    Icon(Icons.Filled.CreateNewFolder, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("New collection")
                }
            }
        }

        if (selecting) {
            val chosen = items.filter { it.id in selected }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp).background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.medium),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Filled.Close, "Cancel selection") }
                Text("${selected.size}", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { selected = items.map { it.id }.toSet() }) { Text("All") }
                IconButton(onClick = { shareMedia(context, chosen) }) { Icon(Icons.Filled.Share, "Share") }
                IconButton(onClick = {
                    val makeFavorite = chosen.any { !it.favorite }
                    vm.setFavorite(selected, makeFavorite)
                }) { Icon(Icons.Filled.Favorite, "Favorite") }
                IconButton(onClick = { dialog = LibraryDialog.TAG }) { Icon(Icons.Filled.Sell, "Add tags") }
                IconButton(onClick = { dialog = LibraryDialog.COLLECTION_PICK }) { Icon(Icons.Filled.FolderOpen, "Add to collection") }
                IconButton(onClick = { dialog = LibraryDialog.RENAME }) { Icon(Icons.Filled.DriveFileRenameOutline, "Rename") }
                IconButton(onClick = { dialog = LibraryDialog.DELETE }) { Icon(Icons.Filled.Delete, "Delete") }
            }
        }

        if (items.isEmpty()) {
            val filtering = filter.query.isNotBlank() || filter.type != null || filter.platform != null ||
                filter.favoritesOnly || filter.collectionId != null
            EmptyState(
                Icons.Filled.PhotoLibrary,
                if (filtering) "No matches" else "Your library is empty",
                if (filtering) "Try removing a filter or searching for something else." else "Finished downloads appear here for previewing, tagging and sharing.",
                Modifier.weight(1f),
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(112.dp),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items, key = { it.id }) { e ->
                    val isSelected = e.id in selected
                    Box(
                        Modifier
                            .aspectRatio(0.75f)
                            .clip(MaterialTheme.shapes.medium)
                            .combinedClickable(
                                onClick = {
                                    if (selecting) selected = if (isSelected) selected - e.id else selected + e.id
                                    else detailId = e.id
                                },
                                onLongClick = { selected = selected + e.id },
                            ),
                    ) {
                        MediaThumbnail(e.fileUri, e.mediaTypeEnum, Modifier.fillMaxSize(), cornerRadius = 16.dp)
                        if (e.favorite) {
                            Icon(
                                Icons.Filled.Favorite,
                                "Favorite",
                                tint = Color(0xFFFF4D7D),
                                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(18.dp),
                            )
                        }
                        if (e.mediaTypeEnum == MediaType.VIDEO && e.durationMs > 0) {
                            Text(
                                formatDuration(e.durationMs),
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(6.dp)
                                    .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                        if (selecting) {
                            Box(
                                Modifier
                                    .align(Alignment.TopStart)
                                    .padding(6.dp)
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(if (isSelected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.45f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isSelected) Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    // --- Dialogs for bulk actions --------------------------------------------------------------------

    when (dialog) {
        LibraryDialog.TAG -> TextInputDialog(
            title = "Add tags",
            label = "Tags, separated by commas",
            confirm = "Add",
            onConfirm = {
                vm.addTags(selected, it)
                dialog = LibraryDialog.NONE
            },
            onDismiss = { dialog = LibraryDialog.NONE },
        )
        LibraryDialog.COLLECTION_NEW -> TextInputDialog(
            title = "New collection",
            label = "Collection name",
            confirm = "Create",
            onConfirm = {
                vm.createCollection(it, selected)
                dialog = LibraryDialog.NONE
            },
            onDismiss = { dialog = LibraryDialog.NONE },
        )
        LibraryDialog.RENAME -> TextInputDialog(
            title = "Rename ${selected.size} file${if (selected.size == 1) "" else "s"}",
            label = "Base name (adds _001, _002, ...)",
            confirm = "Rename",
            onConfirm = {
                vm.bulkRename(items.filter { e -> e.id in selected }.map { e -> e.id }, it)
                dialog = LibraryDialog.NONE
                selected = emptySet()
            },
            onDismiss = { dialog = LibraryDialog.NONE },
        )
        LibraryDialog.COLLECTION_PICK -> AlertDialog(
            onDismissRequest = { dialog = LibraryDialog.NONE },
            title = { Text("Add to collection") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (collections.isEmpty()) Text("You have no collections yet.", style = MaterialTheme.typography.bodyMedium)
                    collections.forEach { c ->
                        TextButton(
                            onClick = {
                                vm.setCollection(selected, c.id)
                                dialog = LibraryDialog.NONE
                                selected = emptySet()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(c.name, modifier = Modifier.fillMaxWidth()) }
                    }
                    TextButton(
                        onClick = {
                            vm.setCollection(selected, null)
                            dialog = LibraryDialog.NONE
                            selected = emptySet()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Remove from collection", modifier = Modifier.fillMaxWidth()) }
                    TextButton(onClick = { dialog = LibraryDialog.COLLECTION_NEW }, modifier = Modifier.fillMaxWidth()) {
                        Text("New collection...", modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { dialog = LibraryDialog.NONE }) { Text("Close") } },
        )
        LibraryDialog.DELETE -> AlertDialog(
            onDismissRequest = { dialog = LibraryDialog.NONE },
            title = { Text("Delete ${selected.size} file${if (selected.size == 1) "" else "s"}?") },
            text = { Text("The files are deleted from your device. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.remove(selected, deleteFiles = true)
                    selected = emptySet()
                    dialog = LibraryDialog.NONE
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { dialog = LibraryDialog.NONE }) { Text("Cancel") } },
        )
        LibraryDialog.NONE -> Unit
    }

    // --- Single item detail ----------------------------------------------------------------------------

    val detail = all.firstOrNull { it.id == detailId }
    if (detail != null) {
        MediaDetailDialog(
            entity = detail,
            collectionName = collections.firstOrNull { it.id == detail.collectionId }?.name,
            vm = vm,
            onDismiss = { detailId = null },
        )
    }
}

@Composable
private fun MediaDetailDialog(
    entity: DownloadEntity,
    collectionName: String?,
    vm: MainViewModel,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var details by remember(entity.id) { mutableStateOf<MediaDetails?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var addTag by remember { mutableStateOf(false) }
    val type = entity.mediaTypeEnum

    LaunchedEffect(entity.id, entity.fileUri) { details = vm.inspect(entity) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    entity.fileName ?: entity.title,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Close") }
            }

            val uri = entity.fileUri?.let { Uri.parse(it) }
            Box(
                Modifier.fillMaxWidth().height(340.dp).clip(MaterialTheme.shapes.large).background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    uri == null -> Text("File not available", color = Color.White)
                    type == MediaType.VIDEO -> AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                setVideoURI(uri)
                                val controller = MediaController(ctx)
                                controller.setAnchorView(this)
                                setMediaController(controller)
                                setOnPreparedListener { mp ->
                                    mp.isLooping = true
                                    start()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    type == MediaType.AUDIO -> Text("Audio file", color = Color.White)
                    else -> SubcomposeAsyncImage(
                        model = uri,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { openMedia(context, entity) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.OpenInNew, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Open")
                }
                OutlinedButton(onClick = { openMedia(context, entity, edit = true) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Edit, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Edit in app")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { shareMedia(context, listOf(entity)) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Share, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Share")
                }
                OutlinedButton(
                    onClick = { vm.setFavorite(listOf(entity.id), !entity.favorite) },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(if (entity.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (entity.favorite) "Favorited" else "Favorite")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { copyText(context, "Path", entity.relativePath ?: entity.fileUri.orEmpty()) },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.ContentCopy, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy path")
                }
                OutlinedButton(onClick = { addTag = true }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Sell, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add tag")
                }
            }

            val tags = entity.tagList
            if (tags.isNotEmpty() || collectionName != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    collectionName?.let { Pill("Collection: $it", tint = MaterialTheme.colorScheme.secondary) }
                    tags.take(6).forEach { Pill("#$it") }
                    if (tags.isNotEmpty()) TextButton(onClick = { vm.clearTags(listOf(entity.id)) }) { Text("Clear tags") }
                }
            }

            Text("Details", style = MaterialTheme.typography.titleMedium)
            val d = details
            MetaRow("Source", entity.platformEnum.label)
            MetaRow("Creator", "@${entity.author}")
            MetaRow("Type", type.label + (d?.mime?.let { " ($it)" } ?: ""))
            val width = d?.width?.takeIf { it > 0 } ?: entity.width
            val height = d?.height?.takeIf { it > 0 } ?: entity.height
            if (type != MediaType.AUDIO) MetaRow("Resolution", formatResolution(width, height))
            val duration = d?.durationMs?.takeIf { it > 0 } ?: entity.durationMs
            if (duration > 0) MetaRow("Duration", formatDuration(duration))
            val fps = d?.fps?.takeIf { it > 0f } ?: entity.fps
            if (type == MediaType.VIDEO && fps > 0f) MetaRow("Frame rate", String.format(java.util.Locale.US, "%.0f fps", fps))
            if (d != null && d.bitrate > 0) MetaRow("Bitrate", "${d.bitrate / 1000} kbps")
            MetaRow("File size", formatBytes(d?.size?.takeIf { it > 0 } ?: entity.fileSize))
            MetaRow("Saved", formatDate(entity.completedAt))
            entity.relativePath?.let { MetaRow("Location", it) }
            MetaRow("Source link", entity.sourceUrl)
            d?.extra?.forEach { (k, v) -> MetaRow(k, v) }

            OutlinedButton(
                onClick = { confirmDelete = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.Delete, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(6.dp))
                Text("Delete file", color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (addTag) {
        TextInputDialog(
            title = "Add tags",
            label = "Tags, separated by commas",
            confirm = "Add",
            onConfirm = {
                vm.addTags(listOf(entity.id), it)
                addTag = false
            },
            onDismiss = { addTag = false },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this file?") },
            text = { Text("It is deleted from your device and can't be recovered.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.remove(listOf(entity.id), deleteFiles = true)
                    confirmDelete = false
                    onDismiss()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun MetaRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(96.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
fun TextInputDialog(
    title: String,
    label: String,
    confirm: String,
    initial: String = "",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }, enabled = value.isNotBlank()) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
