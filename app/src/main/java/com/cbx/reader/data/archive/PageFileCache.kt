package com.cbx.reader.data.archive

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Single entry point to materialize a comic page on disk (`cacheDir/comic_pages/<key>_<index>`).
 *
 * Guarantees:
 * - Per-page [Mutex]: Coil fetchers (visible page, pager neighbour) and prefetch never extract
 *   the same page concurrently.
 * - Atomic publish: extraction writes to a `.tmp` file and is renamed into place, so a decoder
 *   that already opened the final file never sees it truncated/rewritten underneath it.
 */
object PageFileCache {
    private const val TAG = "CBX_READER"
    private const val PAGES_DIR = "comic_pages"
    private val pageMutexes = ConcurrentHashMap<String, Mutex>()

    fun pageFile(context: Context, comicUri: Uri, pageIndex: Int): File {
        val dir = File(context.cacheDir, PAGES_DIR)
        val key = ArchiveCacheManager.sha256Short(comicUri.toString())
        return File(dir, "${key}_$pageIndex")
    }

    /**
     * Returns the extracted page file, extracting it if needed. Returns null on failure
     * (the cause is logged with tag CBX_READER).
     */
    suspend fun ensurePageFile(
        context: Context,
        readerFactory: ComicArchiveReaderFactory,
        comicUri: Uri,
        fileNameHint: String?,
        pageIndex: Int
    ): File? {
        val target = pageFile(context, comicUri, pageIndex)
        if (target.isFile && target.length() > 0L) return target

        val mutex = pageMutexes.getOrPut(target.name) { Mutex() }
        return mutex.withLock {
            if (target.isFile && target.length() > 0L) {
                return@withLock target
            }
            target.parentFile?.mkdirs()
            val ext = fileNameHint?.substringAfterLast('.', "")?.lowercase().orEmpty()
            val tmp = File(target.parentFile, "${target.name}.${System.nanoTime()}.tmp")
            try {
                val reader = readerFactory.getOrCreateCached(comicUri, fileNameHint)
                if (reader == null) {
                    Log.e(TAG, "Extractor: formato no soportado pág=$pageIndex ext=.$ext uri=$comicUri")
                    return@withLock null
                }
                val ok = reader.extractPageToFile(pageIndex, tmp)
                if (!ok || !tmp.isFile || tmp.length() == 0L) {
                    Log.e(TAG, "Extractor: fallo extrayendo pág=$pageIndex ext=.$ext (ok=$ok, bytes=${tmp.length()}) uri=$comicUri")
                    return@withLock null
                }
                if (!tmp.renameTo(target)) {
                    Log.e(TAG, "Extractor: no se pudo renombrar ${tmp.name} -> ${target.name} ext=.$ext")
                    return@withLock null
                }
                target
            } catch (e: Exception) {
                Log.e(TAG, "Extractor: excepción pág=$pageIndex ext=.$ext: ${e.javaClass.simpleName}: ${e.message}", e)
                if (e is kotlinx.coroutines.CancellationException) throw e
                null
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }
    }
}
