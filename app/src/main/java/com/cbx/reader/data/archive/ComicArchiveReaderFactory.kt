package com.cbx.reader.data.archive

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileInputStream
import java.util.Locale

/**
 * Creates the appropriate [ComicArchiveReader] for a given comic URI by inspecting
 * magic header bytes first (PK -> ZIP/CBZ, Rar! -> RAR/CBR) and falling back to
 * file extension.
 */
class ComicArchiveReaderFactory(
    private val context: Context
) {
    companion object {
        private const val TAG = "CBX_READER"
        private const val MAX_CACHED_READERS = 2
    }

    private val readerPool = object : LinkedHashMap<String, ComicArchiveReader>(
        MAX_CACHED_READERS,
        0.75f,
        true
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ComicArchiveReader>): Boolean {
            val shouldRemove = size > MAX_CACHED_READERS
            if (shouldRemove) {
                eldest.value.close()
            }
            return shouldRemove
        }
    }

    /**
     * Returns a pooled [ComicArchiveReader] (LRU, max 2 active) so consecutive page
     * requests reuse the parsed page index instead of re-reading the archive header.
     * Callers MUST NOT close the returned reader directly.
     */
    fun getOrCreateCached(uri: Uri, fileNameHint: String? = null): ComicArchiveReader? {
        val key = uri.toString()
        synchronized(readerPool) {
            readerPool[key]?.let { return it }
        }
        val created = create(uri, fileNameHint) ?: return null
        synchronized(readerPool) {
            readerPool[key]?.let {
                created.close()
                return it
            }
            readerPool[key] = created
            return created
        }
    }

    fun clearPool() {
        synchronized(readerPool) {
            readerPool.values.forEach { it.close() }
            readerPool.clear()
        }
    }

    fun isRar5(uri: Uri): Boolean {
        val header = readMagicBytes(uri, 8) ?: return false
        return header.size >= 8 &&
            header[0] == 0x52.toByte() &&
            header[1] == 0x61.toByte() &&
            header[2] == 0x72.toByte() &&
            header[3] == 0x21.toByte() &&
            header[4] == 0x1A.toByte() &&
            header[5] == 0x07.toByte() &&
            header[6] == 0x01.toByte() &&
            header[7] == 0x00.toByte()
    }

    fun detectArchiveType(uri: Uri, fileNameHint: String? = null): ArchiveType? {
        // 1. Inspect magic bytes first (handles misnamed .cbr that are actually .zip and vice versa)
        val header = readMagicBytes(uri, 8)
        if (header != null) {
            if (header.size >= 2 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()) {
                return ArchiveType.CBZ
            }
            if (
                header.size >= 4 &&
                header[0] == 0x52.toByte() &&
                header[1] == 0x61.toByte() &&
                header[2] == 0x72.toByte() &&
                header[3] == 0x21.toByte()
            ) {
                return ArchiveType.CBR
            }
        }

        // 2. Fallback to file extension
        val name = (fileNameHint ?: DocumentFile.fromSingleUri(context, uri)?.name)
            ?.lowercase(Locale.ROOT)
        if (name != null) {
            if (name.endsWith(".cbz") || name.endsWith(".zip")) return ArchiveType.CBZ
            if (name.endsWith(".cbr") || name.endsWith(".rar")) return ArchiveType.CBR
        }

        return null
    }

    fun create(uri: Uri, fileNameHint: String? = null): ComicArchiveReader? {
        if (uri.scheme == "file") {
            val path = uri.path
            if (path != null) {
                val file = File(path)
                if (file.isDirectory) {
                    return FolderComicArchiveReader(file)
                }
            }
        }
        return when (detectArchiveType(uri, fileNameHint)) {
            ArchiveType.CBZ -> CbzArchiveReader(context, uri)
            ArchiveType.CBR -> CbrArchiveReader(context, uri)
            null -> {
                Log.e(TAG, "Formato no reconocido para $uri (hint=$fileNameHint)")
                null
            }
        }
    }

    private fun readMagicBytes(uri: Uri, count: Int): ByteArray? {
        return try {
            val stream = if (uri.scheme == "file" && uri.path != null) {
                val f = File(uri.path!!)
                if (f.isDirectory) return null
                FileInputStream(f)
            } else {
                context.contentResolver.openInputStream(uri)
            }
            stream?.use { input ->
                val buffer = ByteArray(count)
                val read = input.read(buffer)
                if (read > 0) buffer.copyOf(read) else null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error leyendo magic bytes de $uri", e)
            null
        }
    }
}
