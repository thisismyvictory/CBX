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
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.zip.ZipException
import java.util.zip.ZipFile

/**
 * Reads CBZ (ZIP) comic archives by keeping a cached [ZipFile] open over a locally
 * cached archive file for fast O(1) random-access page extraction.
 */
class CbzArchiveReader(
    private val context: Context,
    private val uri: Uri
) : ComicArchiveReader {

    companion object {
        private const val TAG = "CBX_READER"
        private const val MAX_PAGE_BYTES = 50L * 1024L * 1024L // 50 MB per page
    }

    private val mutex = Mutex()
    @Volatile private var closeRequested = false
    private var cachedPages: List<ComicPageInfo>? = null
    private var cachedLocalFile: File? = null
    private var openZipFile: ZipFile? = null
    private var workingCharset: Charset = StandardCharsets.UTF_8

    private suspend fun ensureLocalFile(): File? {
        cachedLocalFile?.takeIf { it.exists() && it.length() > 0L }?.let { return it }
        val file = ArchiveCacheManager.getLocalArchiveFile(context, uri, "cbz")
        cachedLocalFile = file
        return file
    }

    private fun ensureOpenZipFile(localFile: File, charset: Charset): ZipFile {
        openZipFile?.let { return it }
        val zip = ZipFile(localFile, charset)
        openZipFile = zip
        return zip
    }

    override suspend fun getPages(): List<ComicPageInfo> = mutex.withLock {
        cachedPages?.let { return it }
        return withContext(Dispatchers.IO) {
            val startMs = System.currentTimeMillis()
            val localFile = ensureLocalFile()
            if (localFile == null) {
                Log.e(TAG, "No se pudo obtener archivo local para CBZ: $uri")
                return@withContext emptyList()
            }

            val charsets = listOf(StandardCharsets.UTF_8, StandardCharsets.ISO_8859_1)
            var names: List<String>? = null

            for (charset in charsets) {
                try {
                    val zip = ensureOpenZipFile(localFile, charset)
                    val entryNames = mutableListOf<String>()
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (!entry.isDirectory && isValidComicImageEntry(entry.name)) {
                            entryNames.add(entry.name)
                        }
                    }
                    names = entryNames
                    workingCharset = charset
                    break
                } catch (e: IllegalArgumentException) {
                    closeZipQuietly()
                    Log.w(TAG, "Charset ${charset.name()} falló en ZipFile $uri: ${e.message}")
                } catch (e: ZipException) {
                    closeZipQuietly()
                    Log.e(TAG, "Archivo CBZ/ZIP corrupto o inválido $uri", e)
                    throw CorruptArchiveException("El archivo CBZ/ZIP está dañado o no es válido.")
                } catch (e: Exception) {
                    closeZipQuietly()
                    Log.e(TAG, "Error abriendo CBZ con ZipFile $uri", e)
                    return@withContext emptyList()
                }
            }

            val sorted = (names ?: emptyList())
                .sortedWith(NaturalOrderComparator)
                .mapIndexed { index, name -> ComicPageInfo(index = index, entryName = name) }
            cachedPages = sorted
            val elapsed = System.currentTimeMillis() - startMs
            Log.d(
                TAG,
                "open+list .cbz (${localFile.length() / 1024} KB, ${sorted.size} págs.) en ${elapsed}ms"
            )
            sorted
        }
    }

    override suspend fun extractPageToFile(pageIndex: Int, destinationFile: File): Boolean {
        val pages = getPages()
        val targetEntry = pages.getOrNull(pageIndex)?.entryName ?: return false

        return mutex.withLock {
            try {
                withContext(Dispatchers.IO) {
                val startMs = System.currentTimeMillis()
                val localFile = ensureLocalFile() ?: return@withContext false

                try {
                    val zipFile = ensureOpenZipFile(localFile, workingCharset)
                    val entry = zipFile.getEntry(targetEntry)
                    if (entry == null) {
                        Log.e(TAG, "Entrada no encontrada en ZipFile ($targetEntry) para $uri")
                        return@withContext false
                    }
                    destinationFile.parentFile?.mkdirs()
                    zipFile.getInputStream(entry).use { input ->
                        FileOutputStream(destinationFile).use { output ->
                            val buffer = ByteArray(32 * 1024)
                            var copied = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                copied += read
                                if (copied > MAX_PAGE_BYTES) {
                                    throw IllegalStateException("La página excede el límite máximo permitido (50 MB).")
                                }
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                    val elapsed = System.currentTimeMillis() - startMs
                    Log.d(
                        TAG,
                        "extract .cbz pág=$pageIndex (${destinationFile.length() / 1024} KB) en ${elapsed}ms"
                    )
                    true
                } catch (e: Exception) {
                    closeZipQuietly()
                    Log.e(TAG, "Extractor .cbz error pág=$pageIndex ($targetEntry): ${e.javaClass.simpleName}: ${e.message} uri=$uri", e)
                    false
                }
                }
            } finally {
                if (closeRequested) {
                    closeZipQuietly()
                    cachedPages = null
                    cachedLocalFile = null
                    closeRequested = false
                }
            }
        }
    }

    private fun closeZipQuietly() {
        try {
            openZipFile?.close()
        } catch (_: Exception) {
        }
        openZipFile = null
    }

    /**
     * Called by the reader pool on LRU eviction. If an extraction is in flight we must NOT
     * close the underlying archive under it (that caused "zip file closed"/IOException
     * mid-read); defer the close to the end of the current locked operation instead.
     */
    override fun close() {
        if (mutex.tryLock()) {
            try {
                closeZipQuietly()
                cachedPages = null
                cachedLocalFile = null
            } finally {
                mutex.unlock()
            }
        } else {
            Log.d(TAG, "close() diferido: extracción en curso para $uri")
            closeRequested = true
        }
    }
}
