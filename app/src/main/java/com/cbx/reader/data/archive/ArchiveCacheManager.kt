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

/**
 * Caches remote/SAF comic archives into [Context.getCacheDir]/archive_cache so
 * ZipFile and junrar can perform fast O(1)/random-access reads without repeatedly
 * streaming over ContentResolver.
 */
object ArchiveCacheManager {
    private const val TAG = "CBX_READER"
    private const val CACHE_DIR_NAME = "archive_cache"
    private const val MAX_CACHE_BYTES = 400L * 1024L * 1024L // 400 MB LRU cap
    private val copyMutex = Mutex()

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

        return copyMutex.withLock {
            withContext(Dispatchers.IO) {
                val cacheDir = File(context.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
                val key = sha256Short(uri.toString())
                val targetFile = File(cacheDir, "$key.$extensionHint")

                if (targetFile.exists() && targetFile.length() > 0L) {
                    targetFile.setLastModified(System.currentTimeMillis())
                    return@withContext targetFile
                }

                val tempFile = File(cacheDir, "$key.$extensionHint.tmp")
                try {
                    val input = context.contentResolver.openInputStream(uri)
                    if (input == null) {
                        Log.e(TAG, "ContentResolver.openInputStream devolvió null para $uri")
                        return@withContext null
                    }
                    input.use { stream ->
                        FileOutputStream(tempFile).use { output ->
                            stream.copyTo(output, bufferSize = 32 * 1024)
                        }
                    }
                    if (!tempFile.exists() || tempFile.length() == 0L) {
                        tempFile.delete()
                        Log.e(TAG, "Archivo copiado vacío para $uri")
                        return@withContext null
                    }
                    if (targetFile.exists()) targetFile.delete()
                    tempFile.renameTo(targetFile)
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
