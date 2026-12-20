package com.cbx.reader

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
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
import java.io.File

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

    fun prefetchComicPages(
        comicUri: Uri,
        fileName: String,
        pages: List<Int>,
        readingMode: ReadingMode
    ) {
        val metrics = resources.displayMetrics
        val targetW = metrics.widthPixels.coerceIn(480, 1600)
        val screenH = metrics.heightPixels.coerceIn(720, 2560)
        val isWebtoon = readingMode == ReadingMode.WEBTOON
        val targetH = if (isWebtoon) (targetW * 3).coerceAtMost(3200) else screenH
        val loader = Coil.imageLoader(this)

        appScope.launch {
            val pagesDir = File(cacheDir, "comic_pages").apply { mkdirs() }
            val key = ArchiveCacheManager.sha256Short(comicUri.toString())
            val reader = readerFactory.getOrCreateCached(comicUri, fileName.ifBlank { null }) ?: return@launch

            for (pageIndex in pages) {
                val cachedFile = File(pagesDir, "${key}_$pageIndex")
                if (!cachedFile.exists() || cachedFile.length() == 0L) {
                    val ok = reader.extractPageToFile(pageIndex, cachedFile)
                    if (!ok) {
                        cachedFile.delete()
                        continue
                    }
                    Log.d("CBX_READER", "prefetch extracted pág=$pageIndex")
                }

                val request = ImageRequest.Builder(this@CbxApplication)
                    .data(
                        ComicPageRequest(
                            comicUri = comicUri,
                            pageIndex = pageIndex,
                            fileNameHint = fileName
                        )
                    )
                    .size(targetW, targetH)
                    .allowHardware(!isWebtoon)
                    .precision(Precision.INEXACT)
                    .build()
                loader.enqueue(request)
            }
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
