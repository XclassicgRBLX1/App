package com.mediagrab.downloader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Queue
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mediagrab.downloader.ui.MainViewModel
import com.mediagrab.downloader.ui.readClipboard
import com.mediagrab.downloader.ui.screens.BatchScreen
import com.mediagrab.downloader.ui.screens.DownloadsScreen
import com.mediagrab.downloader.ui.screens.HomeScreen
import com.mediagrab.downloader.ui.screens.LibraryScreen
import com.mediagrab.downloader.ui.screens.SettingsScreen
import com.mediagrab.downloader.ui.theme.MediaGrabTheme
import kotlinx.coroutines.launch

private data class Destination(val label: String, val icon: ImageVector)

private val destinations = listOf(
    Destination("Home", Icons.Filled.Home),
    Destination("Batch", Icons.Filled.Queue),
    Destination("Downloads", Icons.Filled.Download),
    Destination("Library", Icons.Filled.PhotoLibrary),
    Destination("Settings", Icons.Filled.Settings),
)

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleShare(intent)

        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            val tab by vm.tab.collectAsStateWithLifecycle()
            val activeCount by vm.activeCount.collectAsStateWithLifecycle()
            val snackbar = remember { SnackbarHostState() }
            val scope = rememberCoroutineScope()

            val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
            LaunchedEffect(Unit) {
                val wanted = buildList {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
                    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }.filter { ContextCompat.checkSelfPermission(this@MainActivity, it) != PackageManager.PERMISSION_GRANTED }
                if (wanted.isNotEmpty()) permissions.launch(wanted.toTypedArray())
            }

            LaunchedEffect(Unit) {
                vm.messages.collect { message ->
                    snackbar.currentSnackbarData?.dismiss()
                    scope.launch { snackbar.showSnackbar(message) }
                }
            }

            LaunchedEffect(settings.secureScreen) {
                if (settings.secureScreen) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }

            MediaGrabTheme(settings.themeMode, settings.accentIndex) {
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    snackbarHost = { SnackbarHost(snackbar) },
                    bottomBar = {
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                            destinations.forEachIndexed { index, d ->
                                NavigationBarItem(
                                    selected = tab == index,
                                    onClick = { vm.tab.value = index },
                                    icon = {
                                        if (index == 2 && activeCount > 0) {
                                            BadgedBox(badge = { Badge { Text(activeCount.toString()) } }) { Icon(d.icon, d.label) }
                                        } else {
                                            Icon(d.icon, d.label)
                                        }
                                    },
                                    label = { Text(d.label) },
                                    colors = NavigationBarItemDefaults.colors(
                                        indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                                    ),
                                )
                            }
                        }
                    },
                ) { inner ->
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f), Color.Transparent),
                                    endY = 900f,
                                ),
                            )
                            .padding(inner)
                            .statusBarsPadding(),
                    ) {
                        AnimatedContent(
                            targetState = tab,
                            transitionSpec = {
                                (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 24 }) togetherWith fadeOut(tween(120))
                            },
                            label = "tabs",
                        ) { page ->
                            val m = Modifier.fillMaxSize()
                            when (page) {
                                0 -> HomeScreen(vm, onOpenDownloads = { vm.tab.value = 2 }, onOpenLibrary = { vm.tab.value = 3 }, modifier = m)
                                1 -> BatchScreen(vm, m)
                                2 -> DownloadsScreen(vm, m)
                                3 -> LibraryScreen(vm, m)
                                else -> SettingsScreen(vm, m)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android only lets the focused app read the clipboard, so this is the right moment.
        if (hasFocus && vm.settings.value.clipboardDetection) {
            vm.onClipboardText(readClipboard(this))
        }
    }

    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        vm.tab.value = 0
        vm.addText(text)
    }
}
