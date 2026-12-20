package com.cbx.reader.data.archive

import java.io.Closeable
import java.io.File

/**
 * Metadata for a single image page inside a comic archive.
 */
data class ComicPageInfo(
    val index: Int,
    val entryName: String
)

enum class ArchiveType {
    CBZ,
    CBR
}

class UnsupportedRar5Exception(
    message: String = "Este archivo usa formato RAR5, que aún no es compatible. Conviértelo a CBZ/ZIP o RAR4."
) : Exception(message)

class EncryptedArchiveException(
    message: String = "Este archivo está protegido con contraseña y no se puede abrir."
) : Exception(message)

class CorruptArchiveException(
    message: String = "El archivo está dañado o no es un archivo comprimido válido."
) : Exception(message)

/**
 * Abstraction for reading comic book archives (CBZ/CBR) from local storage or SAF URIs.
 */
interface ComicArchiveReader : Closeable {
    /**
     * Returns the naturally sorted list of image pages in the archive.
     */
    suspend fun getPages(): List<ComicPageInfo>

    /**
     * Returns the total number of valid image pages in the archive.
     */
    suspend fun getPageCount(): Int = getPages().size

    /**
     * Extracts the page at [pageIndex] into [destinationFile] and returns true on success.
     * Writing to a file allows Coil to decode and downsample directly from disk without
     * holding full compressed or uncompressed bitmaps in RAM.
     */
    suspend fun extractPageToFile(pageIndex: Int, destinationFile: File): Boolean
}
