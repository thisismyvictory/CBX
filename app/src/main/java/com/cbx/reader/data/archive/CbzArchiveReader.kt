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
import java.util.zip.ZipInputStream

/**
 * Reads CBZ (ZIP) comic archives using native Android/Java [ZipInputStream]
 * over Storage Access Framework URIs.
 */
class CbzArchiveReader(
    private val context: Context,
    private val uri: Uri
) : ComicArchiveReader {

    private val mutex = Mutex()
    private var cachedPages: List<ComicPageInfo>? = null
    private var workingCharset: Charset = StandardCharsets.UTF_8

    override suspend fun getPages(): List<ComicPageInfo> = mutex.withLock {
        cachedPages?.let { return it }
        return withContext(Dispatchers.IO) {
            val charsets = listOf(StandardCharsets.UTF_8, StandardCharsets.ISO_8859_1)
            var names: List<String> = emptyList()

            for (charset in charsets) {
                try {
                    names = readPageNames(charset)
                    workingCharset = charset
                    break
                } catch (e: IllegalArgumentException) {
                    Log.w("CBX_SCAN", "Charset ${charset.name()} falló al leer ZIP $uri: ${e.message}")
                } catch (e: Exception) {
                    Log.w("CBX_SCAN", "Error leyendo páginas CBZ $uri: ${e.message}")
                    return@withContext emptyList()
                }
            }

            val sorted = names
                .sortedWith(NaturalOrderComparator)
                .mapIndexed { index, name -> ComicPageInfo(index = index, entryName = name) }
            cachedPages = sorted
            sorted
        }
    }

    private fun readPageNames(charset: Charset): List<String> {
        val names = mutableListOf<String>()
        context.contentResolver.openInputStream(uri)?.use { inputStream ->
            ZipInputStream(inputStream.buffered(), charset).use { zipStream ->
                var entry = zipStream.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && isValidComicImageEntry(entry.name)) {
                        names.add(entry.name)
                    }
                    zipStream.closeEntry()
                    entry = zipStream.nextEntry
                }
            }
        }
        return names
    }

    override suspend fun extractPageToFile(pageIndex: Int, destinationFile: File): Boolean {
        val pages = getPages()
        val targetEntry = pages.getOrNull(pageIndex)?.entryName ?: return false

        return withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openInputStream(uri)?.use { inputStream ->
                    ZipInputStream(inputStream.buffered(), workingCharset).use { zipStream ->
                        var entry = zipStream.nextEntry
                        while (entry != null) {
                            if (!entry.isDirectory && entry.name == targetEntry) {
                                destinationFile.parentFile?.mkdirs()
                                FileOutputStream(destinationFile).use { output ->
                                    zipStream.copyTo(output, bufferSize = DEFAULT_BUFFER_SIZE)
                                }
                                return@withContext true
                            }
                            zipStream.closeEntry()
                            entry = zipStream.nextEntry
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w("CBX_SCAN", "Error extrayendo página $pageIndex de $uri: ${e.message}")
            }
            false
        }
    }

    override fun close() {
        cachedPages = null
    }
}
