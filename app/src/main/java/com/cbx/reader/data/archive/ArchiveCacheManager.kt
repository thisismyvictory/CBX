package com.cbx.reader.data.archive

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Caches remote/SAF comic archives into [Context.getCacheDir]/archive_cache so
 * ZipFile and junrar can perform fast O(1)/random-access reads without repeatedly
 * streaming over ContentResolver.
 */
object ArchiveCacheManager {
    private const val TAG = "CBX_READER"
    private const val CACHE_DIR_NAME = "archive_cache"
    private const val MAX_CACHE_BYTES = 400L * 1024L * 1024L // 400 MB LRU cap
    private const val MAX_PAGES_BYTES = 300L * 1024L * 1024L
    private const val MAX_THUMBNAILS_BYTES = 100L * 1024L * 1024L
    private const val MAX_TEMP_EXTRACTED_BYTES = 300L * 1024L * 1024L
    private val keyMutexes = ConcurrentHashMap<String, Mutex>()

    private fun mutexFor(key: String): Mutex =
        keyMutexes.getOrPut(key) { Mutex() }

    suspend fun getLocalArchiveFile(context: Context, uri: Uri, extensionHint: String): File? {
        if (uri.scheme == "file") {
            val path = uri.path
            if (path != null) {
                val localFile = File(path)
                if (localFile.exists() && localFile.isFile) {
                    return localFile
                }
            }
        }

        val key = sha256Short(uri.toString())
        val cacheDir = File(context.cacheDir, CACHE_DIR_NAME)
        val targetFile = File(cacheDir, "$key.$extensionHint")

        // Fast path: avoid locking and I/O overhead when archive is already cached
        if (targetFile.exists() && targetFile.length() > 0L) {
            return targetFile
        }

        return mutexFor(key).withLock {
            withContext(Dispatchers.IO) {
                cacheDir.mkdirs()

                if (targetFile.exists() && targetFile.length() > 0L) {
                    targetFile.setLastModified(System.currentTimeMillis())
                    return@withContext targetFile
                }

                val startMs = System.currentTimeMillis()
                val tempFile = File(cacheDir, "$key.$extensionHint.tmp")
                try {
                    val input = context.contentResolver.openInputStream(uri)
                    if (input == null) {
                        Log.e(TAG, "ContentResolver.openInputStream devolvió null para $uri")
                        return@withContext null
                    }
                    input.use { stream ->
                        FileOutputStream(tempFile).use { output ->
                            stream.copyTo(output, bufferSize = 64 * 1024)
                        }
                    }
                    if (!tempFile.exists() || tempFile.length() == 0L) {
                        tempFile.delete()
                        Log.e(TAG, "Archivo copiado vacío para $uri")
                        return@withContext null
                    }
                    if (targetFile.exists()) targetFile.delete()
                    tempFile.renameTo(targetFile)
                    val elapsed = System.currentTimeMillis() - startMs
                    Log.d(TAG, "Cache copy .$extensionHint (${targetFile.length() / 1024} KB) en ${elapsed}ms: $uri")
                    trimCacheIfNeeded(cacheDir, keepFile = targetFile)
                    targetFile
                } catch (e: Exception) {
                    tempFile.delete()
                    Log.e(TAG, "Error copiando archivo a caché local para $uri", e)
                    null
                }
            }
        }
    }

    suspend fun pruneComicPages(context: Context) = withContext(Dispatchers.IO) {
        try {
            trimDirectoryLru(File(context.cacheDir, "comic_pages"), MAX_PAGES_BYTES)
        } catch (e: Exception) {
            Log.w(TAG, "Error podando caché de páginas: ${e.message}")
        }
    }

    suspend fun pruneAppCaches(context: Context) = withContext(Dispatchers.IO) {
        try {
            File(context.cacheDir, "cbr_temp").takeIf { it.exists() }?.deleteRecursively()
            trimDirectoryLru(File(context.cacheDir, CACHE_DIR_NAME), MAX_CACHE_BYTES)
            trimDirectoryLru(File(context.cacheDir, "comic_pages"), MAX_PAGES_BYTES)
            trimDirectoryLru(File(context.cacheDir, "thumbnails"), MAX_THUMBNAILS_BYTES)
            trimTempExtractedLru(File(context.cacheDir, "temp_extracted"), MAX_TEMP_EXTRACTED_BYTES)
        } catch (e: Exception) {
            Log.w(TAG, "Error podando cachés de la app: ${e.message}")
        }
    }

    private fun trimDirectoryLru(dir: File, maxBytes: Long) {
        if (!dir.exists() || !dir.isDirectory) return
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        var totalSize = files.sumOf { it.length() }
        if (totalSize <= maxBytes) return

        for (file in files.sortedBy { it.lastModified() }) {
            if (totalSize <= maxBytes) break
            val len = file.length()
            if (file.delete()) {
                totalSize -= len
            }
        }
    }

    private fun trimTempExtractedLru(dir: File, maxBytes: Long) {
        if (!dir.exists() || !dir.isDirectory) return
        val entries = dir.listFiles()?.toList() ?: return
        fun sizeOf(file: File): Long = if (file.isFile) file.length() else {
            file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
        val sized = entries.map { it to sizeOf(it) }
        var totalSize = sized.sumOf { it.second }
        if (totalSize <= maxBytes) return

        for ((entry, size) in sized.sortedBy { it.first.lastModified() }) {
            if (totalSize <= maxBytes) break
            if (entry.deleteRecursively()) {
                totalSize -= size
            }
        }
    }

    private fun trimCacheIfNeeded(cacheDir: File, keepFile: File) {
        val files = cacheDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
        var totalSize = files.sumOf { it.length() }
        if (totalSize <= MAX_CACHE_BYTES) return

        val sortedOldest = files
            .filter { it.absolutePath != keepFile.absolutePath }
            .sortedBy { it.lastModified() }

        for (file in sortedOldest) {
            if (totalSize <= MAX_CACHE_BYTES) break
            val len = file.length()
            if (file.delete()) {
                totalSize -= len
            }
        }
    }

    fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}
