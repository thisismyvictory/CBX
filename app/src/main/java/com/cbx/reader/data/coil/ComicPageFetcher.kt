package com.cbx.reader.data.coil

import android.content.Context
import android.net.Uri
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import com.cbx.reader.data.archive.ComicArchiveReaderFactory
import okio.Path.Companion.toOkioPath
import java.io.File

/**
 * Coil request model representing a specific page (or cover) inside a comic archive.
 */
data class ComicPageRequest(
    val comicUri: Uri,
    val pageIndex: Int,
    val fileNameHint: String? = null,
    val isCover: Boolean = false
)

/**
 * Generates a stable cache key for [ComicPageRequest] so Coil caches pages & covers
 * across sessions without re-extracting archives.
 */
class ComicPageKeyer : Keyer<ComicPageRequest> {
    override fun key(data: ComicPageRequest, options: Options): String {
        val tag = if (data.isCover) "cover" else "page"
        return "cbx:${data.comicUri}:$tag:${data.pageIndex}"
    }
}

/**
 * Custom Coil [Fetcher] that extracts a single comic page into an app-managed disk file
 * and hands an [ImageSource] to Coil for downsampled, memory-safe decoding.
 */
class ComicPageFetcher(
    private val context: Context,
    private val data: ComicPageRequest,
    private val readerFactory: ComicArchiveReaderFactory
) : Fetcher {

    override suspend fun fetch(): FetchResult {
        val cacheSubdir = if (data.isCover) "comic_covers" else "comic_pages"
        val cacheDir = File(context.cacheDir, cacheSubdir).apply { mkdirs() }
        val fileKey = "${data.comicUri.toString().hashCode().toUInt()}_${data.pageIndex}"
        val cachedFile = File(cacheDir, fileKey)

        if (!cachedFile.exists() || cachedFile.length() == 0L) {
            val reader = readerFactory.create(data.comicUri, data.fileNameHint)
                ?: error("Unsupported comic archive: ${data.comicUri}")
            reader.use {
                val extracted = it.extractPageToFile(data.pageIndex, cachedFile)
                if (!extracted) {
                    cachedFile.delete()
                    error("Failed to extract page ${data.pageIndex} from ${data.comicUri}")
                }
            }
        }

        return SourceResult(
            source = ImageSource(
                file = cachedFile.toOkioPath(),
                diskCacheKey = "cbx:${data.comicUri}:${data.pageIndex}"
            ),
            mimeType = null,
            dataSource = DataSource.DISK
        )
    }

    class Factory(
        private val context: Context,
        private val readerFactory: ComicArchiveReaderFactory
    ) : Fetcher.Factory<ComicPageRequest> {
        override fun create(
            data: ComicPageRequest,
            options: Options,
            imageLoader: ImageLoader
        ): Fetcher = ComicPageFetcher(context, data, readerFactory)
    }
}
