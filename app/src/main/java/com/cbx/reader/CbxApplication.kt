package com.cbx.reader

import android.app.Application
import android.graphics.Bitmap
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.cbx.reader.data.archive.ArchiveCacheManager
import com.cbx.reader.data.archive.ArchiveExtractor
import com.cbx.reader.data.archive.ArchiveInspector
import com.cbx.reader.data.archive.ComicArchiveReaderFactory
import com.cbx.reader.data.coil.ComicPageFetcher
import com.cbx.reader.data.coil.ComicPageKeyer
import com.cbx.reader.data.local.CbxDatabase
import com.cbx.reader.data.local.UserPreferencesRepository
import com.cbx.reader.data.repository.ComicRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class CbxApplication : Application(), ImageLoaderFactory {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            ArchiveCacheManager.pruneAppCaches(this@CbxApplication)
        }
    }

    fun pruneComicPagesAsync() {
        appScope.launch {
            ArchiveCacheManager.pruneComicPages(this@CbxApplication)
        }
    }

    val database: CbxDatabase by lazy { CbxDatabase.create(this) }
    val preferencesRepository: UserPreferencesRepository by lazy { UserPreferencesRepository(this) }
    val readerFactory: ComicArchiveReaderFactory by lazy { ComicArchiveReaderFactory(this) }
    val archiveInspector: ArchiveInspector by lazy { ArchiveInspector(this, readerFactory) }
    val archiveExtractor: ArchiveExtractor by lazy { ArchiveExtractor(this, readerFactory) }

    val comicRepository: ComicRepository by lazy {
        ComicRepository(
            context = this,
            comicDao = database.comicDao(),
            readingHistoryDao = database.readingHistoryDao(),
            preferences = preferencesRepository,
            readerFactory = readerFactory,
            archiveInspector = archiveInspector,
            archiveExtractor = archiveExtractor
        )
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .components {
                add(ComicPageKeyer())
                add(ComicPageFetcher.Factory(this@CbxApplication, readerFactory))
            }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("coil_image_cache"))
                    .maxSizeBytes(250L * 1024L * 1024L)
                    .build()
            }
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowHardware(true)
            .crossfade(true)
            .build()
    }
}
