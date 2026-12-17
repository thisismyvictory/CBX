package com.cbx.reader.data.archive

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.util.Locale

/**
 * Creates the appropriate [ComicArchiveReader] for a given comic URI based on
 * file extension or magic header bytes.
 */
class ComicArchiveReaderFactory(
    private val context: Context
) {
    fun detectArchiveType(uri: Uri, fileNameHint: String? = null): ArchiveType? {
        val name = (fileNameHint ?: DocumentFile.fromSingleUri(context, uri)?.name)
            ?.lowercase(Locale.ROOT)
        if (name != null) {
            if (name.endsWith(".cbz") || name.endsWith(".zip")) return ArchiveType.CBZ
            if (name.endsWith(".cbr") || name.endsWith(".rar")) return ArchiveType.CBR
        }

        // Fallback to magic bytes inspection
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val header = ByteArray(4)
                val read = stream.read(header)
                if (read >= 2 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()) {
                    ArchiveType.CBZ
                } else if (
                    read >= 4 &&
                    header[0] == 0x52.toByte() &&
                    header[1] == 0x61.toByte() &&
                    header[2] == 0x72.toByte() &&
                    header[3] == 0x21.toByte()
                ) {
                    ArchiveType.CBR
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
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
            null -> null
        }
    }
}
