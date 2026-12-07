package com.mediagrab.downloader.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediagrab.downloader.data.statusEnum
import com.mediagrab.downloader.model.DownloadStatus
import com.mediagrab.downloader.ui.AnimatedProgressBar
import com.mediagrab.downloader.ui.EmptyState
import com.mediagrab.downloader.ui.GlassCard
import com.mediagrab.downloader.ui.MainViewModel
import com.mediagrab.downloader.ui.PreviewState
import com.mediagrab.downloader.ui.SectionTitle
import com.mediagrab.downloader.ui.readClipboard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BatchScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val previews by vm.previews.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val content = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        // Cap at 2 MB so a wrong file can't freeze the app.
                        String(input.readNBytesCompat(2 * 1024 * 1024), Charsets.UTF_8)
                    }
                } catch (ignored: Exception) {
                    null
                }
            }
            if (content == null) vm.say("Couldn't read that file.") else {
                val added = vm.addText(content)
                if (added > 0) vm.say("Imported $added link${if (added == 1) "" else "s"} from the file.")
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(vm.exportCompleted().toByteArray(Charsets.UTF_8)) }
                    true
                } catch (ignored: Exception) {
                    false
                }
            }
            vm.say(if (ok) "Exported the list of completed downloads." else "Couldn't write the export file.")
        }
    }

    val ready = previews.filter { it.state is PreviewState.Ready }
    val loading = previews.count { it.state is PreviewState.Loading }
    val failed = previews.count { it.state is PreviewState.Failed }
    val selected = previews.count { it.selected && it.state is PreviewState.Ready }
    val allSelected = ready.isNotEmpty() && ready.all { it.selected }

    val batch = downloads.filter {
        it.statusEnum == DownloadStatus.DOWNLOADING || it.statusEnum == DownloadStatus.QUEUED ||
            it.statusEnum == DownloadStatus.PROCESSING || it.statusEnum == DownloadStatus.PAUSED
    }
    val finishedCount = downloads.count { it.statusEnum == DownloadStatus.COMPLETED }

    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(16.dp),
    ) {
        item {
            Text("Batch downloader", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 8.dp))
            Text(
                "Paste many links at once, mix TikTok and Pinterest, or import a .txt file.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            GlassCard(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth().height(150.dp),
                    placeholder = { Text("One link per line, or paste a whole message") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    shape = MaterialTheme.shapes.medium,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(
                        onClick = {
                            val clip = readClipboard(context)
                            if (clip.isNullOrBlank()) vm.say("The clipboard is empty.")
                            else text = if (text.isBlank()) clip else text.trimEnd() + "\n" + clip
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.ContentPaste, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Paste")
                    }
                    FilledTonalButton(
                        onClick = { importLauncher.launch(arrayOf("text/plain", "text/*")) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.FileUpload, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import .txt")
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { if (vm.addText(text) > 0) text = "" },
                    enabled = text.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.PlaylistAdd, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Find links and preview")
                }
            }
        }

        if (previews.isNotEmpty()) {
            item {
                SectionTitle("${previews.size} link${if (previews.size == 1) "" else "s"}") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { vm.selectAllPreviews(!allSelected) }, enabled = ready.isNotEmpty()) {
                            Text(if (allSelected) "Deselect all" else "Select all")
                        }
                        TextButton(onClick = { vm.clearPreviews() }) { Text("Clear") }
                    }
                }
                Text(
                    buildString {
                        append("${ready.size} ready")
                        if (loading > 0) append(", $loading loading")
                        if (failed > 0) append(", $failed can't be downloaded")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
                    enabled = selected > 0,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Icon(Icons.Filled.Download, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (selected == 0) "Select links to download" else "Download $selected selected")
                }
            }
        } else {
            item {
                EmptyState(
                    Icons.Filled.PlaylistAdd,
                    "No links yet",
                    "Paste several links above. Duplicates are removed automatically and each link is checked before downloading.",
                )
            }
        }

        item {
            SectionTitle("Batch progress")
        }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                if (batch.isEmpty()) {
                    Text(
                        "No downloads running. $finishedCount completed so far.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    val known = progress.values.filter { it.total > 0 }
                    val fraction = if (known.isNotEmpty()) known.sumOf { it.bytes }.toFloat() / known.sumOf { it.total }.toFloat() else null
                    Text("${batch.size} in progress or waiting", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    AnimatedProgressBar(fraction)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Up to ${settings.concurrency} at the same time. Manage them in the Downloads tab.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { exportLauncher.launch("mediagrab-downloads.txt") }, enabled = finishedCount > 0) {
                    Text("Export completed list")
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

/** InputStream.readNBytes needs API 33; this works everywhere. */
private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var total = 0
    while (total < max) {
        val n = read(buffer, 0, minOf(buffer.size, max - total))
        if (n < 0) break
        out.write(buffer, 0, n)
        total += n
    }
    return out.toByteArray()
}
