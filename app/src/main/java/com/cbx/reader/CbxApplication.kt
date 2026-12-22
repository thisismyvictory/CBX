package com.cbx.reader

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import coil.Coil
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.ImageRequest
import coil.size.Precision
import com.cbx.reader.data.archive.ArchiveCacheManager
import com.cbx.reader.data.archive.ArchiveExtractor
import com.cbx.reader.data.archive.ArchiveInspector
import com.cbx.reader.data.archive.ComicArchiveReaderFactory
import com.cbx.reader.data.coil.ComicPageFetcher
import com.cbx.reader.data.coil.ComicPageKeyer
import com.cbx.reader.data.coil.ComicPageRequest
import com.cbx.reader.data.local.CbxDatabase
import com.cbx.reader.data.local.UserPreferencesRepository
import com.cbx.reader.data.repository.ComicRepository
import com.cbx.reader.domain.model.ReadingMode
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

    /**
     * Prefetch is TEMPORARILY DISABLED. It used to extract pages straight into the final
     * comic_pages file without a lock or temp file, racing with Coil's fetcher for the
     * same page (the pager already composes N+1 via beyondViewportPageCount). The second
     * writer truncated the file while BitmapFactory was decoding it -> decode error / black page
     * from page ~3 onwards. Extraction now goes through PageFileCache (locked + atomic), and
     * HorizontalPager's beyondViewportPageCount already preloads the neighbour page.
     */
    fun prefetchComicPages(
        comicUri: Uri,
        fileName: String,
        pages: List<Int>,
        readingMode: ReadingMode
    ) {
        if (!PREFETCH_ENABLED) return
        val metrics = resources.displayMetrics
        val targetW = metrics.widthPixels.coerceIn(480, 1600)
        val screenH = metrics.heightPixels.coerceIn(720, 2560)
        val targetH = if (readingMode == ReadingMode.WEBTOON) (targetW * 3).coerceAtMost(3200) else screenH
        val loader = Coil.imageLoader(this)
        for (pageIndex in pages) {
            // Goes through ComicPageFetcher -> PageFileCache, so it is thread-safe.
            val request = ImageRequest.Builder(this)
                .data(ComicPageRequest(comicUri = comicUri, pageIndex = pageIndex, fileNameHint = fileName))
                .size(targetW, targetH)
                .allowHardware(false)
                .precision(Precision.INEXACT)
                .build()
            loader.enqueue(request)
        }
    }

    private companion object {
        const val PREFETCH_ENABLED = false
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
