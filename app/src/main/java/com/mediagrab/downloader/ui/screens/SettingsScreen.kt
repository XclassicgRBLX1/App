package com.mediagrab.downloader.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediagrab.downloader.BuildConfig
import com.mediagrab.downloader.data.AppSettings
import com.mediagrab.downloader.data.Presets
import com.mediagrab.downloader.model.ImageFormat
import com.mediagrab.downloader.model.ImageQuality
import com.mediagrab.downloader.model.OrganizeBy
import com.mediagrab.downloader.model.ThemeMode
import com.mediagrab.downloader.model.VideoQuality
import com.mediagrab.downloader.ui.GlassCard
import com.mediagrab.downloader.ui.MainViewModel
import com.mediagrab.downloader.ui.SectionTitle
import com.mediagrab.downloader.ui.formatBytes
import com.mediagrab.downloader.ui.theme.Accents

@Composable
fun SettingsScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val s by vm.settings.collectAsStateWithLifecycle()
    val storage by vm.storage.collectAsStateWithLifecycle()
    var confirmClearHistory by remember { mutableStateOf(false) }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) vm.say("Notifications are blocked in Android settings, so none will be shown.")
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
                vm.setSaveFolder(uri)
                vm.say("Save folder updated.")
            } catch (ignored: Exception) {
                vm.say("Android didn't allow access to that folder. Pick another one.")
            }
        }
    }

    fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val folderName = remember(s.saveTreeUri) {
        s.saveTreeUri?.let { DocumentFile.fromTreeUri(context, Uri.parse(it))?.name ?: "Custom folder" }
    }

    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(16.dp),
    ) {
        item { Text("Settings", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 8.dp)) }

        item {
            SectionTitle("Presets")
            GlassCard(Modifier.fillMaxWidth()) {
                Text(
                    "Apply a group of settings in one tap.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Presets.all.forEachIndexed { i, p ->
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.applyPreset(i) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.titleMedium)
                            Text(p.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        FilledTonalButton(onClick = { vm.applyPreset(i) }) { Text("Apply") }
                    }
                }
            }
        }

        item {
            SectionTitle("Quality")
            GlassCard(Modifier.fillMaxWidth(), content = {
                ChoiceSetting("Default video quality", VideoQuality.entries, s.videoQuality, { it.label }) { v ->
                    vm.updateSettings { it.copy(videoQuality = v) }
                }
                ChoiceSetting("Default image quality", ImageQuality.entries, s.imageQuality, { it.label }) { v ->
                    vm.updateSettings { it.copy(imageQuality = v) }
                }
                ChoiceSetting("Convert images to", ImageFormat.entries, s.imageFormat, { it.label }) { v ->
                    vm.updateSettings { it.copy(imageFormat = v) }
                }
                SwitchSetting("Prefer no watermark", "Used for TikTok when a clean version exists", s.preferNoWatermark) { v ->
                    vm.updateSettings { it.copy(preferNoWatermark = v) }
                }
                SwitchSetting("Extract audio only", "Saves the soundtrack of videos as M4A", s.audioOnly) { v ->
                    vm.updateSettings { it.copy(audioOnly = v) }
                }
            })
        }

        item {
            SectionTitle("Downloading")
            GlassCard(Modifier.fillMaxWidth(), content = {
                SliderSetting("Simultaneous downloads", s.concurrency, 1..6) { v ->
                    vm.updateSettings { it.copy(concurrency = v) }
                }
                SwitchSetting("Wi-Fi only", "Wait for Wi-Fi before downloading", s.wifiOnly) { v ->
                    vm.updateSettings { it.copy(wifiOnly = v) }
                }
                SwitchSetting("Automatic retry", "Retry failed downloads after network errors", s.autoRetry) { v ->
                    vm.updateSettings { it.copy(autoRetry = v) }
                }
                if (s.autoRetry) {
                    SliderSetting("Maximum retries", s.maxRetries, 1..10) { v ->
                        vm.updateSettings { it.copy(maxRetries = v) }
                    }
                }
                SwitchSetting(
                    "Background downloads",
                    "Keep downloading when you leave the app (shows a notification)",
                    s.backgroundDownloads,
                ) { v ->
                    vm.updateSettings { it.copy(backgroundDownloads = v) }
                    if (v) requestNotificationPermission()
                }
            })
        }

        item {
            SectionTitle("Files and storage")
            GlassCard(Modifier.fillMaxWidth(), content = {
                Text("Save location", style = MaterialTheme.typography.titleMedium)
                Text(
                    folderName?.let { "Folder: $it" } ?: "Default: Movies, Pictures and Music / MediaGrab",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { folderPicker.launch(null) }) { Text("Choose folder") }
                    if (s.saveTreeUri != null) {
                        OutlinedButton(onClick = { vm.setSaveFolder(null) }) { Text("Use default") }
                    }
                }
                Spacer(Modifier.height(8.dp))
                ChoiceSetting("Organize into folders", OrganizeBy.entries, s.organizeBy, { it.label }) { v ->
                    vm.updateSettings { it.copy(organizeBy = v) }
                }
                NamingTemplateSetting(s.namingTemplate) { v -> vm.updateSettings { it.copy(namingTemplate = v) } }
                SliderSetting("Low-storage warning (MB)", s.lowStorageMb / 100, 1..20, valueLabel = { "${it * 100} MB" }) { v ->
                    vm.updateSettings { it.copy(lowStorageMb = v * 100) }
                }
                ChoiceSetting(
                    "Automatic file cleanup",
                    listOf(0, 7, 30, 90),
                    s.autoCleanupDays,
                    { if (it == 0) "Off" else "Delete files older than $it days (favorites are kept)" },
                ) { v -> vm.updateSettings { it.copy(autoCleanupDays = v) } }
                if (s.autoCleanupDays > 0) {
                    OutlinedButton(onClick = { vm.runCleanupNow() }) { Text("Run cleanup now") }
                }
                Spacer(Modifier.height(8.dp))
                val info = storage
                if (info != null) {
                    Text(
                        "Downloaded media: ${formatBytes(info.appBytes)}" +
                            if (info.freeBytes >= 0) "  |  Free: ${formatBytes(info.freeBytes)}" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { vm.clearCache() }) { Text("Clear cache") }
            })
        }

        item {
            SectionTitle("Notifications and clipboard")
            GlassCard(Modifier.fillMaxWidth(), content = {
                SwitchSetting("Notifications", "Show download notifications", s.notificationsEnabled) { v ->
                    vm.updateSettings { it.copy(notificationsEnabled = v) }
                    if (v) requestNotificationPermission()
                }
                if (s.notificationsEnabled) {
                    SwitchSetting("Notify when finished", "A notification for each completed download", s.notifyOnComplete) { v ->
                        vm.updateSettings { it.copy(notifyOnComplete = v) }
                    }
                }
                SwitchSetting(
                    "Clipboard detection",
                    "When you open the app, look for a copied TikTok or Pinterest link and offer to paste it. Nothing is read in the background.",
                    s.clipboardDetection,
                ) { v -> vm.updateSettings { it.copy(clipboardDetection = v) } }
            })
        }

        item {
            SectionTitle("Appearance")
            GlassCard(Modifier.fillMaxWidth(), content = {
                ChoiceSetting("Theme", ThemeMode.entries, s.themeMode, { it.label }) { v ->
                    vm.updateSettings { it.copy(themeMode = v) }
                }
                Spacer(Modifier.height(8.dp))
                Text("Accent color", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Accents.forEachIndexed { i, accent ->
                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(accent.color)
                                .then(
                                    if (s.accentIndex == i) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                    else Modifier,
                                )
                                .clickable { vm.updateSettings { it.copy(accentIndex = i) } },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (s.accentIndex == i) Icon(Icons.Filled.Check, accent.name, tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            })
        }

        item {
            SectionTitle("Privacy")
            GlassCard(Modifier.fillMaxWidth(), content = {
                SwitchSetting("Keep download history", "Turn off to stop listing finished downloads in the Downloads tab", s.keepHistory) { v ->
                    vm.updateSettings { it.copy(keepHistory = v) }
                }
                SwitchSetting(
                    "Hide app in recent apps",
                    "Blocks screenshots and hides content in the app switcher",
                    s.secureScreen,
                ) { v -> vm.updateSettings { it.copy(secureScreen = v) } }
                OutlinedButton(onClick = { confirmClearHistory = true }) { Text("Clear download history") }
                Spacer(Modifier.height(8.dp))
                Text(
                    "MediaGrab has no account, ads or analytics. Your library stays on this device. Links you paste are sent only to TikTok, Pinterest and, as a fallback for TikTok, tikwm.com in order to find the media.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            })
        }

        item {
            SectionTitle("About")
            GlassCard(Modifier.fillMaxWidth(), content = {
                Text("MediaGrab", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Only download content you have the right to use. Respect creators' copyright and the terms of TikTok and Pinterest. Private or removed posts can't be downloaded.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            })
        }
        item { Spacer(Modifier.height(8.dp)) }
    }

    if (confirmClearHistory) {
        AlertDialog(
            onDismissRequest = { confirmClearHistory = false },
            title = { Text("Clear download history?") },
            text = { Text("Finished entries are removed from the Downloads tab. Files stay on your device and in the library.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearHistory()
                    confirmClearHistory = false
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClearHistory = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SwitchSetting(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun <T> ChoiceSetting(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(label(selected), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(label(option)) },
                    onClick = {
                        onSelect(option)
                        open = false
                    },
                )
            }
        }
    }
}

@Composable
private fun SliderSetting(
    title: String,
    value: Int,
    range: IntRange,
    valueLabel: (Int) -> String = { it.toString() },
    onChange: (Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(valueLabel(value.coerceIn(range)), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(range).toFloat(),
            onValueChange = { onChange(it.toInt().coerceIn(range)) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = (range.last - range.first - 1).coerceAtLeast(0),
        )
    }
}

@Composable
private fun NamingTemplateSetting(template: String, onChange: (String) -> Unit) {
    var text by remember(template) { mutableStateOf(template) }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text("File naming", style = MaterialTheme.typography.titleMedium)
        Text(
            "Placeholders: {platform} {author} {title} {id} {index} {type} {date} {time}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                if (it.isNotBlank()) onChange(it)
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
        )
    }
}
