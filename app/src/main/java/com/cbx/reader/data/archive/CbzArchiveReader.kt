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
 * Reads CBZ (ZIP) comic archives using [ZipFile] over a locally cached file
 * for fast O(1) random-access page extraction.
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
    private var cachedPages: List<ComicPageInfo>? = null
    private var workingCharset: Charset = StandardCharsets.UTF_8

    override suspend fun getPages(): List<ComicPageInfo> = mutex.withLock {
        cachedPages?.let { return it }
        return withContext(Dispatchers.IO) {
            val localFile = ArchiveCacheManager.getLocalArchiveFile(context, uri, "cbz")
            if (localFile == null) {
                Log.e(TAG, "No se pudo obtener archivo local para CBZ: $uri")
                return@withContext emptyList()
            }

            val charsets = listOf(StandardCharsets.UTF_8, StandardCharsets.ISO_8859_1)
            var names: List<String>? = null

            for (charset in charsets) {
                try {
                    names = readPageNames(localFile, charset)
                    workingCharset = charset
                    break
                } catch (e: IllegalArgumentException) {
                    Log.w(TAG, "Charset ${charset.name()} falló en ZipFile $uri: ${e.message}")
                } catch (e: ZipException) {
                    Log.e(TAG, "Archivo CBZ/ZIP corrupto o inválido $uri", e)
                    throw CorruptArchiveException("El archivo CBZ/ZIP está dañado o no es válido.")
                } catch (e: Exception) {
                    Log.e(TAG, "Error abriendo CBZ con ZipFile $uri", e)
                    return@withContext emptyList()
                }
            }

            val sorted = (names ?: emptyList())
                .sortedWith(NaturalOrderComparator)
                .mapIndexed { index, name -> ComicPageInfo(index = index, entryName = name) }
            cachedPages = sorted
            sorted
        }
    }

    private fun readPageNames(file: File, charset: Charset): List<String> {
        val names = mutableListOf<String>()
        ZipFile(file, charset).use { zipFile ->
            val entries = zipFile.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!entry.isDirectory && isValidComicImageEntry(entry.name)) {
                    names.add(entry.name)
                }
            }
        }
        return names
    }

    override suspend fun extractPageToFile(pageIndex: Int, destinationFile: File): Boolean {
        val pages = getPages()
        val targetEntry = pages.getOrNull(pageIndex)?.entryName ?: return false

        return withContext(Dispatchers.IO) {
            val localFile = ArchiveCacheManager.getLocalArchiveFile(context, uri, "cbz")
                ?: return@withContext false

            try {
                ZipFile(localFile, workingCharset).use { zipFile ->
                    val entry = zipFile.getEntry(targetEntry)
                    if (entry == null) {
                        Log.e(TAG, "Entrada no encontrada en ZipFile ($targetEntry) para $uri")
                        return@withContext false
                    }
                    destinationFile.parentFile?.mkdirs()
                    zipFile.getInputStream(entry).use { input ->
                        FileOutputStream(destinationFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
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
                    true
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error extrayendo página $pageIndex ($targetEntry) de $uri", e)
                false
            }
        }
    }

    override fun close() {
        cachedPages = null
    }
}
