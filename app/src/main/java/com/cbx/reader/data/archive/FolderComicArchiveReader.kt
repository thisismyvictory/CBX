package com.cbx.reader.data.archive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Reads comic pages directly from an extracted local directory (e.g. a chapter folder
 * extracted into cacheDir from a multi-chapter ZIP/RAR archive).
 */
class FolderComicArchiveReader(
    private val directory: File
) : ComicArchiveReader {

    private var cachedPages: List<ComicPageInfo>? = null

    override suspend fun getPages(): List<ComicPageInfo> {
        cachedPages?.let { return it }
        return withContext(Dispatchers.IO) {
            val files = directory.listFiles()
                ?.filter { it.isFile && isValidComicImageEntry(it.name) }
                ?.map { it.name }
                ?.sortedWith(NaturalOrderComparator)
                .orEmpty()

            val pages = files.mapIndexed { index, name ->
                ComicPageInfo(index = index, entryName = name)
            }
            cachedPages = pages
            pages
        }
    }

    override suspend fun extractPageToFile(pageIndex: Int, destinationFile: File): Boolean {
        val pages = getPages()
        val entryName = pages.getOrNull(pageIndex)?.entryName ?: return false
        return withContext(Dispatchers.IO) {
            val source = File(directory, entryName)
            if (!source.exists() || !source.isFile) return@withContext false
            destinationFile.parentFile?.mkdirs()
            source.inputStream().use { input ->
                destinationFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = DEFAULT_BUFFER_SIZE)
                }
            }
            true
        }
    }

    override fun close() {
        cachedPages = null
    }
}
