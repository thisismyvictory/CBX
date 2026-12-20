package com.cbx.reader.data.archive

import android.content.Context
import android.net.Uri
import android.util.Log
import com.github.junrar.Archive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipFile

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

    private suspend fun listZipEntries(uri: Uri): List<String> {
        val file = ArchiveCacheManager.getLocalArchiveFile(context, uri, "cbz") ?: return emptyList()
        val charsets = listOf(StandardCharsets.UTF_8, StandardCharsets.ISO_8859_1)
        for (charset in charsets) {
            try {
                return readZipEntryNames(file, charset)
            } catch (_: IllegalArgumentException) {
                // Retry with ISO-8859-1 for legacy CP437/non-UTF8 zip headers
            } catch (e: Exception) {
                Log.e("CBX_READER", "Error inspeccionando ZIP $uri", e)
                return emptyList()
            }
        }
        return emptyList()
    }

    private fun readZipEntryNames(file: File, charset: Charset): List<String> {
        val names = mutableListOf<String>()
        ZipFile(file, charset).use { zipFile ->
            val entries = zipFile.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!entry.isDirectory) {
                    names.add(entry.name)
                }
            }
        }
        return names
    }

    private suspend fun listRarEntries(uri: Uri): List<String> {
        val tempFile = ArchiveCacheManager.getLocalArchiveFile(context, uri, "cbr") ?: return emptyList()
        return try {
            Archive(tempFile).use { archive ->
                archive.fileHeaders
                    .filter { !it.isDirectory }
                    .map { it.fileName }
            }
        } catch (e: Exception) {
            Log.e("CBX_READER", "Error inspeccionando RAR $uri", e)
            emptyList()
        }
    }
}
