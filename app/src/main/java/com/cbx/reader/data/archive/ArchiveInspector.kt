package com.cbx.reader.data.archive

import android.content.Context
import android.net.Uri
import com.github.junrar.Archive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipInputStream

sealed interface ArchiveInspectionResult {
    data class SingleComic(val pageCount: Int) : ArchiveInspectionResult
    data class MultiComicBundle(
        val nestedComics: List<String>,
        val chapterFolders: List<String>
    ) : ArchiveInspectionResult
    data object EmptyOrUnsupported : ArchiveInspectionResult
}

/**
 * Inspects .zip and .rar archives to determine whether they represent a single comic
 * (images directly inside) or a multi-comic bundle (nested .cbz/.cbr/.pdf files or
 * multiple chapter subfolders).
 */
class ArchiveInspector(
    private val context: Context,
    private val readerFactory: ComicArchiveReaderFactory
) {
    private val nestedArchiveExtensions = setOf("cbz", "cbr", "pdf", "zip", "rar")

    suspend fun inspect(uri: Uri, fileNameHint: String? = null): ArchiveInspectionResult =
        withContext(Dispatchers.IO) {
            val type = readerFactory.detectArchiveType(uri, fileNameHint)
                ?: return@withContext ArchiveInspectionResult.EmptyOrUnsupported

            val entryNames = when (type) {
                ArchiveType.CBZ -> listZipEntries(uri)
                ArchiveType.CBR -> listRarEntries(uri)
            }

            if (entryNames.isEmpty()) {
                return@withContext ArchiveInspectionResult.EmptyOrUnsupported
            }

            val imageEntries = mutableListOf<String>()
            val nestedComics = mutableListOf<String>()
            val imageParentFolders = mutableSetOf<String>()

            for (rawName in entryNames) {
                val normalized = rawName.replace('\\', '/')
                if (normalized.contains("__MACOSX/", ignoreCase = true)) continue
                val fileName = normalized.substringAfterLast('/')
                if (fileName.isBlank() || fileName.startsWith(".")) continue

                val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (ext in nestedArchiveExtensions) {
                    nestedComics.add(normalized)
                } else if (isValidComicImageEntry(normalized)) {
                    imageEntries.add(normalized)
                    val parent = normalized.substringBeforeLast('/', "")
                    if (parent.isNotEmpty()) {
                        imageParentFolders.add(parent)
                    }
                }
            }

            when {
                nestedComics.isNotEmpty() || imageParentFolders.size > 1 -> {
                    ArchiveInspectionResult.MultiComicBundle(
                        nestedComics = nestedComics.sortedWith(NaturalOrderComparator),
                        chapterFolders = imageParentFolders.sortedWith(NaturalOrderComparator)
                    )
                }
                imageEntries.isNotEmpty() -> {
                    ArchiveInspectionResult.SingleComic(pageCount = imageEntries.size)
                }
                else -> ArchiveInspectionResult.EmptyOrUnsupported
            }
        }

    private fun listZipEntries(uri: Uri): List<String> {
        val charsets = listOf(StandardCharsets.UTF_8, StandardCharsets.ISO_8859_1)
        for (charset in charsets) {
            try {
                return readZipEntryNames(uri, charset)
            } catch (_: IllegalArgumentException) {
                // Retry with ISO-8859-1 for legacy CP437/non-UTF8 zip headers
            } catch (_: Exception) {
                return emptyList()
            }
        }
        return emptyList()
    }

    private fun readZipEntryNames(uri: Uri, charset: Charset): List<String> {
        val names = mutableListOf<String>()
        context.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input.buffered(), charset).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        names.add(entry.name)
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }
        return names
    }

    private fun listRarEntries(uri: Uri): List<String> {
        val cacheDir = File(context.cacheDir, "cbr_temp").apply { mkdirs() }
        val tempFile = File(cacheDir, "${uri.toString().hashCode().toUInt()}.cbr")
        try {
            if (!tempFile.exists() || tempFile.length() == 0L) {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output, bufferSize = DEFAULT_BUFFER_SIZE)
                    }
                } ?: return emptyList()
            }
            return Archive(tempFile).use { archive ->
                archive.fileHeaders
                    .filter { !it.isDirectory }
                    .map { it.fileName }
            }
        } catch (_: Exception) {
            return emptyList()
        }
    }
}
