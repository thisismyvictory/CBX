package com.cbx.reader.data.coil

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import com.cbx.reader.data.archive.ArchiveCacheManager
import com.cbx.reader.data.archive.ComicArchiveReaderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath
import java.io.File
import java.io.FileOutputStream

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
        val tag = if (data.isCover) "thumb" else "page"
        return "cbx:${data.comicUri}:$tag:${data.pageIndex}"
    }
}

/**
 * Custom Coil [Fetcher] that:
 * - For covers (`isCover = true`): serves a pre-compressed <=400px JPEG from `cacheDir/thumbnails/`
 *   if present, or extracts and compresses it under a [Semaphore(2)] concurrency limit.
 * - For full pages (`isCover = false`): extracts the page into `cacheDir/comic_pages/` using
 *   cached O(1) archive access and hands an [ImageSource] to Coil for downsampled decoding.
 */
class ComicPageFetcher(
    private val context: Context,
    private val data: ComicPageRequest,
    private val readerFactory: ComicArchiveReaderFactory
) : Fetcher {

    companion object {
        private const val TAG = "CBX_THUMB"
        private const val THUMB_MAX_WIDTH = 400
        private const val THUMB_JPEG_QUALITY = 82
        private val coverSemaphore = Semaphore(2)
    }

    override suspend fun fetch(): FetchResult {
        if (data.isCover) {
            return fetchCoverThumbnail()
        }
        return fetchFullPage()
    }

    private suspend fun fetchCoverThumbnail(): FetchResult {
        val thumbsDir = File(context.cacheDir, "thumbnails").apply { mkdirs() }
        val key = ArchiveCacheManager.sha256Short(data.comicUri.toString())
        val thumbFile = File(thumbsDir, "$key.jpg")

        // Fast path: already cached on disk
        if (thumbFile.exists() && thumbFile.length() > 0L) {
            return SourceResult(
                source = ImageSource(
                    file = thumbFile.toOkioPath(),
                    diskCacheKey = "cbx_thumb:$key"
                ),
                mimeType = "image/jpeg",
                dataSource = DataSource.DISK
            )
        }

        // Limit concurrent cover extractions to avoid saturating I/O and CPU on scroll.
        // Once a permit is acquired, NonCancellable ensures atomic completion of the thumbnail file.
        return coverSemaphore.withPermit {
            withContext(Dispatchers.IO + NonCancellable) {
                if (thumbFile.exists() && thumbFile.length() > 0L) {
                    return@withContext SourceResult(
                        source = ImageSource(
                            file = thumbFile.toOkioPath(),
                            diskCacheKey = "cbx_thumb:$key"
                        ),
                        mimeType = "image/jpeg",
                        dataSource = DataSource.DISK
                    )
                }

                val rawTemp = File(thumbsDir, "${key}_raw.tmp")
                val jpegTemp = File(thumbsDir, "${key}_thumb.tmp")
                val displayName = data.fileNameHint ?: data.comicUri.toString()
                try {
                    val reader = readerFactory.create(data.comicUri, data.fileNameHint)
                        ?: error("Formato no soportado para portada: $displayName")

                    val extracted = reader.use { it.extractPageToFile(0, rawTemp) }
                    if (!extracted || !rawTemp.exists() || rawTemp.length() == 0L) {
                        error("No se pudo extraer la portada de $displayName")
                    }

                    val downsampled = decodeDownsampledBitmap(rawTemp, THUMB_MAX_WIDTH)
                    if (downsampled == null) {
                        // Fallback: if BitmapFactory couldn't decode (e.g. AVIF/unusual), rename atomically
                        if (thumbFile.exists()) thumbFile.delete()
                        if (!rawTemp.renameTo(thumbFile)) {
                            error("No se pudo guardar portada raw de $displayName")
                        }
                    } else {
                        try {
                            FileOutputStream(jpegTemp).use { out ->
                                val ok = downsampled.compress(Bitmap.CompressFormat.JPEG, THUMB_JPEG_QUALITY, out)
                                out.flush()
                                if (!ok) error("Error comprimiendo JPEG para $displayName")
                            }
                            if (thumbFile.exists()) thumbFile.delete()
                            if (!jpegTemp.renameTo(thumbFile)) {
                                error("No se pudo renombrar miniatura de $displayName")
                            }
                        } finally {
                            downsampled.recycle()
                        }
                    }

                    SourceResult(
                        source = ImageSource(
                            file = thumbFile.toOkioPath(),
                            diskCacheKey = "cbx_thumb:$key"
                        ),
                        mimeType = "image/jpeg",
                        dataSource = DataSource.DISK
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Fallo portada de $displayName", e)
                    jpegTemp.delete()
                    throw e
                } finally {
                    rawTemp.delete()
                }
            }
        }
    }

    private suspend fun fetchFullPage(): FetchResult {
        val pagesDir = File(context.cacheDir, "comic_pages").apply { mkdirs() }
        val key = ArchiveCacheManager.sha256Short(data.comicUri.toString())
        val cachedFile = File(pagesDir, "${key}_${data.pageIndex}")

        if (!cachedFile.exists() || cachedFile.length() == 0L) {
            val reader = readerFactory.create(data.comicUri, data.fileNameHint)
                ?: error("Formato no soportado: ${data.comicUri}")
            reader.use {
                val extracted = it.extractPageToFile(data.pageIndex, cachedFile)
                if (!extracted) {
                    cachedFile.delete()
                    error("No se pudo extraer página ${data.pageIndex} de ${data.comicUri}")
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

    private fun decodeDownsampledBitmap(file: File, maxWidth: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while ((bounds.outWidth / (sampleSize * 2)) >= maxWidth) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
        if (decoded.width <= maxWidth) return decoded

        val targetHeight = ((decoded.height.toFloat() / decoded.width.toFloat()) * maxWidth).toInt()
            .coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(decoded, maxWidth, targetHeight, true)
        if (scaled != decoded) {
            decoded.recycle()
        }
        return scaled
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
