package com.cbx.reader.data.archive

import android.content.Context
import android.net.Uri
import com.github.junrar.Archive
import com.github.junrar.exception.RarException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Reads CBR (RAR) comic archives using junrar.
 * Copies the SAF stream to a managed temporary file when needed so junrar can seek
 * efficiently across entries without loading the archive into memory.
 */
class CbrArchiveReader(
    private val context: Context,
    private val uri: Uri
) : ComicArchiveReader {

    private val mutex = Mutex()
    private var cachedPages: List<ComicPageInfo>? = null
    private var tempArchiveFile: File? = null

    private suspend fun ensureTempArchiveFile(): File? = withContext(Dispatchers.IO) {
        tempArchiveFile?.takeIf { it.exists() && it.length() > 0L }?.let { return@withContext it }

        val cacheDir = File(context.cacheDir, "cbr_temp").apply { mkdirs() }
        val fileName = "${uri.toString().hashCode().toUInt()}.cbr"
        val target = File(cacheDir, fileName)

        if (!target.exists() || target.length() == 0L) {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output ->
                    input.copyTo(output, bufferSize = DEFAULT_BUFFER_SIZE)
                }
            } ?: return@withContext null
        }

        tempArchiveFile = target
        target
    }

    override suspend fun getPages(): List<ComicPageInfo> = mutex.withLock {
        cachedPages?.let { return it }
        return withContext(Dispatchers.IO) {
            val file = ensureTempArchiveFile() ?: return@withContext emptyList()
            val names = mutableListOf<String>()
            try {
                Archive(file).use { archive ->
                    archive.fileHeaders
                        .filter { !it.isDirectory && isValidComicImageEntry(it.fileName) }
                        .forEach { header ->
                            names.add(header.fileName)
                        }
                }
            } catch (_: RarException) {
                // Unsupported RAR variant (e.g. RAR5 or encrypted archive)
                return@withContext emptyList()
            } catch (_: Exception) {
                return@withContext emptyList()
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

        return mutex.withLock {
            withContext(Dispatchers.IO) {
                val file = ensureTempArchiveFile() ?: return@withContext false
                try {
                    Archive(file).use { archive ->
                        val header = archive.fileHeaders.firstOrNull {
                            !it.isDirectory && it.fileName == targetEntry
                        } ?: return@withContext false

                        destinationFile.parentFile?.mkdirs()
                        FileOutputStream(destinationFile).use { output ->
                            archive.extractFile(header, output)
                        }
                        true
                    }
                } catch (_: Exception) {
                    false
                }
            }
        }
    }

    override fun close() {
        cachedPages = null
        tempArchiveFile = null
    }
}
