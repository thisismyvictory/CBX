package com.cbx.reader.data.archive

import android.content.Context
import android.net.Uri
import android.util.Log
import com.github.junrar.Archive
import com.github.junrar.exception.RarException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Reads CBR (RAR4 and earlier) comic archives using junrar over a locally cached file.
 * Explicitly detects RAR5 headers and throws [UnsupportedRar5Exception].
 */
class CbrArchiveReader(
    private val context: Context,
    private val uri: Uri
) : ComicArchiveReader {

    companion object {
        private const val TAG = "CBX_READER"
    }

    private val mutex = Mutex()
    private var cachedPages: List<ComicPageInfo>? = null

    private fun checkNotRar5(file: File) {
        val header = ByteArray(8)
        val read = FileInputStream(file).use { it.read(header) }
        val isRar5 = read >= 8 &&
            header[0] == 0x52.toByte() &&
            header[1] == 0x61.toByte() &&
            header[2] == 0x72.toByte() &&
            header[3] == 0x21.toByte() &&
            header[4] == 0x1A.toByte() &&
            header[5] == 0x07.toByte() &&
            header[6] == 0x01.toByte() &&
            header[7] == 0x00.toByte()
        if (isRar5) {
            Log.e(TAG, "Archivo RAR5 no soportado por junrar: $uri")
            throw UnsupportedRar5Exception()
        }
    }

    override suspend fun getPages(): List<ComicPageInfo> = mutex.withLock {
        cachedPages?.let { return it }
        return withContext(Dispatchers.IO) {
            val file = ArchiveCacheManager.getLocalArchiveFile(context, uri, "cbr")
            if (file == null) {
                Log.e(TAG, "No se pudo obtener archivo local para CBR: $uri")
                return@withContext emptyList()
            }

            checkNotRar5(file)

            val names = mutableListOf<String>()
            try {
                Archive(file).use { archive ->
                    archive.fileHeaders
                        .filter { !it.isDirectory && isValidComicImageEntry(it.fileName) }
                        .forEach { header ->
                            names.add(header.fileName)
                        }
                }
            } catch (e: UnsupportedRar5Exception) {
                throw e
            } catch (e: RarException) {
                Log.e(TAG, "Error RarException abriendo CBR $uri", e)
                return@withContext emptyList()
            } catch (e: Exception) {
                Log.e(TAG, "Error abriendo CBR $uri", e)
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
                val file = ArchiveCacheManager.getLocalArchiveFile(context, uri, "cbr")
                    ?: return@withContext false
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
                } catch (e: Exception) {
                    Log.e(TAG, "Error extrayendo página $pageIndex ($targetEntry) de CBR $uri", e)
                    false
                }
            }
        }
    }

    override fun close() {
        cachedPages = null
    }
}
