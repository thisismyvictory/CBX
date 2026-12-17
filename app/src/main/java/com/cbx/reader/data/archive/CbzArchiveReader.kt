package com.cbx.reader.data.archive

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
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

    override suspend fun getPages(): List<ComicPageInfo> = mutex.withLock {
        cachedPages?.let { return it }
        return withContext(Dispatchers.IO) {
            val names = mutableListOf<String>()
            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                ZipInputStream(inputStream.buffered()).use { zipStream ->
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
            val sorted = names
                .sortedWith(NaturalOrderComparator)
                .mapIndexed { index, name -> ComicPageInfo(index = index, entryName = name) }
            cachedPages = sorted
            sorted
        }
    }

    override suspend fun extractPageToFile(pageIndex: Int, destinationFile: File): Boolean {
        val pages = getPages()
        val targetEntry = pages.getOrNull(pageIndex)?.entryName ?: return false

        return withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                ZipInputStream(inputStream.buffered()).use { zipStream ->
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
            false
        }
    }

    override fun close() {
        cachedPages = null
    }
}
