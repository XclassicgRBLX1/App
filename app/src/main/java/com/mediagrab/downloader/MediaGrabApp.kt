package com.mediagrab.downloader

import android.app.Application
import android.os.Build
import androidx.room.Room
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.decode.VideoFrameDecoder
import com.mediagrab.downloader.data.AppDatabase
import com.mediagrab.downloader.data.SettingsStore
import com.mediagrab.downloader.download.DownloadManager
import com.mediagrab.downloader.download.MediaInspector
import com.mediagrab.downloader.download.Notifier
import com.mediagrab.downloader.download.StorageManager
import com.mediagrab.downloader.network.MediaResolver
import com.mediagrab.downloader.network.NetworkMonitor

/** Hand-wired dependency container (small enough that a DI framework would be overkill). */
class AppGraph(app: Application) {
    val settings = SettingsStore(app)
    val db: AppDatabase = Room.databaseBuilder(app, AppDatabase::class.java, "mediagrab.db")
        .fallbackToDestructiveMigration()
        .build()
    val storage = StorageManager(app)
    val network = NetworkMonitor(app)
    val resolver = MediaResolver()
    val notifier = Notifier(app, settings)
    val inspector = MediaInspector(app)
    val manager = DownloadManager(app, db, settings, storage, network, resolver, notifier)
}

class MediaGrabApp : Application(), ImageLoaderFactory {
    val graph: AppGraph by lazy { AppGraph(this) }

    /** Image loader that can also decode video frames (thumbnails of saved videos) and GIFs. */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components {
            add(VideoFrameDecoder.Factory())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) add(ImageDecoderDecoder.Factory()) else add(GifDecoder.Factory())
        }
        .crossfade(true)
        .build()

    override fun onCreate() {
        super.onCreate()
        // Create everything now so interrupted downloads are picked up right after launch.
        graph
    }
}
