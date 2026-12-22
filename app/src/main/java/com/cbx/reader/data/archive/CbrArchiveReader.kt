package com.cbx.reader.data.archive

import android.content.Context
import android.net.Uri
import android.util.Log
import com.github.junrar.Archive
import com.github.junrar.exception.RarException
import com.github.junrar.rarfile.FileHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Reads CBR (RAR4 and earlier) comic archives using a reused junrar [Archive] and
 * cached [FileHeader] map over a locally cached file.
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
    @Volatile private var closeRequested = false
    private var cachedPages: List<ComicPageInfo>? = null
    private var cachedLocalFile: File? = null
    private var openArchive: Archive? = null
    private var headerByName: Map<String, FileHeader> = emptyMap()

    private suspend fun ensureLocalFile(): File? {
        cachedLocalFile?.takeIf { it.exists() && it.length() > 0L }?.let { return it }
        val file = ArchiveCacheManager.getLocalArchiveFile(context, uri, "cbr")
        cachedLocalFile = file
        return file
    }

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

    private fun ensureOpenArchive(file: File): Archive {
        openArchive?.let { return it }
        val archive = Archive(file)
        val map = HashMap<String, FileHeader>()
        archive.fileHeaders
            .filter { !it.isDirectory }
            .forEach { header ->
                map[header.fileName] = header
            }
        openArchive = archive
        headerByName = map
        return archive
    }

    override suspend fun getPages(): List<ComicPageInfo> = mutex.withLock {
        cachedPages?.let { return it }
        return withContext(Dispatchers.IO) {
            val startMs = System.currentTimeMillis()
            val file = ensureLocalFile()
            if (file == null) {
                Log.e(TAG, "No se pudo obtener archivo local para CBR: $uri")
                return@withContext emptyList()
            }

            checkNotRar5(file)

            val names = mutableListOf<String>()
            try {
                val archive = ensureOpenArchive(file)
                val headers = archive.fileHeaders
                if (headers.isNotEmpty() && headers.all { it.isDirectory || it.isEncrypted }) {
                    if (headers.any { it.isEncrypted }) {
                        Log.e(TAG, "Archivo CBR encriptado: $uri")
                        throw EncryptedArchiveException()
                    }
                }
                headers
                    .filter { !it.isDirectory && isValidComicImageEntry(it.fileName) }
                    .forEach { header ->
                        names.add(header.fileName)
                    }
            } catch (e: UnsupportedRar5Exception) {
                closeArchiveQuietly()
                throw e
            } catch (e: EncryptedArchiveException) {
                closeArchiveQuietly()
                throw e
            } catch (e: RarException) {
                closeArchiveQuietly()
                Log.e(TAG, "Error RarException (${e.javaClass.simpleName}) abriendo CBR $uri", e)
                val info = "${e.javaClass.simpleName} ${e.message.orEmpty()}".lowercase()
                if (info.contains("encrypt") || info.contains("password")) {
                    throw EncryptedArchiveException()
                }
                throw CorruptArchiveException("El archivo CBR/RAR está dañado o no es compatible.")
            } catch (e: Exception) {
                closeArchiveQuietly()
                Log.e(TAG, "Error abriendo CBR $uri", e)
                return@withContext emptyList()
            }

            val sorted = names
                .sortedWith(NaturalOrderComparator)
                .mapIndexed { index, name -> ComicPageInfo(index = index, entryName = name) }
            cachedPages = sorted
            val elapsed = System.currentTimeMillis() - startMs
            Log.d(
                TAG,
                "open+list .cbr (${file.length() / 1024} KB, ${sorted.size} págs.) en ${elapsed}ms"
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
                val file = ensureLocalFile() ?: return@withContext false
                try {
                    val archive = ensureOpenArchive(file)
                    val header = headerByName[targetEntry] ?: return@withContext false

                    destinationFile.parentFile?.mkdirs()
                    FileOutputStream(destinationFile).use { output ->
                        archive.extractFile(header, output)
                    }
                    val elapsed = System.currentTimeMillis() - startMs
                    Log.d(
                        TAG,
                        "extract .cbr pág=$pageIndex (${destinationFile.length() / 1024} KB) en ${elapsed}ms"
                    )
                    true
                } catch (e: Exception) {
                    closeArchiveQuietly()
                    Log.e(TAG, "Extractor .cbr error pág=$pageIndex ($targetEntry): ${e.javaClass.simpleName}: ${e.message} uri=$uri", e)
                    false
                }
                }
            } finally {
                if (closeRequested) {
                    closeArchiveQuietly()
                    cachedPages = null
                    cachedLocalFile = null
                    closeRequested = false
                }
            }
        }
    }

    private fun closeArchiveQuietly() {
        try {
            openArchive?.close()
        } catch (_: Exception) {
        }
        openArchive = null
        headerByName = emptyMap()
    }

    /**
     * Called by the reader pool on LRU eviction. If an extraction is in flight we must NOT
     * close the underlying archive under it (that caused "zip file closed"/IOException
     * mid-read); defer the close to the end of the current locked operation instead.
     */
    override fun close() {
        if (mutex.tryLock()) {
            try {
                closeArchiveQuietly()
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
