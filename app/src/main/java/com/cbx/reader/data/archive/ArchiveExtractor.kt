package com.cbx.reader.data.archive

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import com.github.junrar.Archive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipInputStream

data class ExtractedComicItem(
    val uri: Uri,
    val title: String,
    val fileName: String
)

/**
 * Extracts multi-comic ZIP/RAR bundles either into app cacheDir for immediate temporary
 * reading or into a subfolder of the user's SAF comics directory.
 */
class ArchiveExtractor(
    private val context: Context,
    private val readerFactory: ComicArchiveReaderFactory
) {
    private val comicArchiveExtensions = setOf("cbz", "cbr", "zip", "rar")

    suspend fun extractToTempAndList(
        archiveUri: Uri,
        archiveFileName: String,
        onProgress: (Float) -> Unit
    ): List<ExtractedComicItem> = withContext(Dispatchers.IO) {
        val type = readerFactory.detectArchiveType(archiveUri, archiveFileName)
            ?: return@withContext emptyList()

        val rootDir = File(
            context.cacheDir,
            "temp_extracted/${archiveUri.toString().hashCode().toUInt()}"
        )
        if (rootDir.exists()) {
            rootDir.deleteRecursively()
        }
        rootDir.mkdirs()

        when (type) {
            ArchiveType.CBZ -> extractZipToLocalDir(archiveUri, rootDir, onProgress)
            ArchiveType.CBR -> extractRarToLocalDir(archiveUri, rootDir, onProgress)
        }

        val items = mutableListOf<ExtractedComicItem>()
        collectExtractedComics(rootDir, items)
        items.sortedWith { a, b -> NaturalOrderComparator.compare(a.title, b.title) }
    }

    suspend fun extractToCurrentFolder(
        archiveUri: Uri,
        archiveFileName: String,
        targetTreeUri: Uri,
        onProgress: (Float) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        val type = readerFactory.detectArchiveType(archiveUri, archiveFileName)
            ?: return@withContext 0

        val parentDoc = DocumentFile.fromTreeUri(context, targetTreeUri)
            ?: return@withContext 0

        val folderName = archiveFileName.substringBeforeLast('.').ifBlank { "Extraido" }
        val targetDir = parentDoc.findFile(folderName)?.takeIf { it.isDirectory }
            ?: parentDoc.createDirectory(folderName)
            ?: return@withContext 0

        when (type) {
            ArchiveType.CBZ -> extractZipToDocumentDir(archiveUri, targetDir, onProgress)
            ArchiveType.CBR -> extractRarToDocumentDir(archiveUri, targetDir, onProgress)
        }
    }

    private fun extractZipToLocalDir(
        uri: Uri,
        destDir: File,
        onProgress: (Float) -> Unit
    ) {
        val totalEntries = countZipEntries(uri).coerceAtLeast(1)
        var processed = 0
        val canonicalDest = destDir.canonicalPath

        context.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input.buffered()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val cleanName = entry.name.replace('\\', '/')
                    if (!entry.isDirectory && !shouldIgnoreEntry(cleanName)) {
                        val outFile = File(destDir, cleanName)
                        if (outFile.canonicalPath.startsWith(canonicalDest)) {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { output ->
                                zip.copyTo(output, bufferSize = DEFAULT_BUFFER_SIZE)
                            }
                        }
                    }
                    processed++
                    onProgress((processed.toFloat() / totalEntries.toFloat()).coerceIn(0f, 1f))
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }
    }

    private fun extractRarToLocalDir(
        uri: Uri,
        destDir: File,
        onProgress: (Float) -> Unit
    ) {
        val rarFile = ensureTempRar(uri) ?: return
        val canonicalDest = destDir.canonicalPath

        Archive(rarFile).use { archive ->
            val headers = archive.fileHeaders.filter {
                !it.isDirectory && !shouldIgnoreEntry(it.fileName.replace('\\', '/'))
            }
            val total = headers.size.coerceAtLeast(1)
            headers.forEachIndexed { index, header ->
                val cleanName = header.fileName.replace('\\', '/')
                val outFile = File(destDir, cleanName)
                if (outFile.canonicalPath.startsWith(canonicalDest)) {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { output ->
                        archive.extractFile(header, output)
                    }
                }
                onProgress(((index + 1).toFloat() / total.toFloat()).coerceIn(0f, 1f))
            }
        }
    }

    private fun extractZipToDocumentDir(
        uri: Uri,
        rootDoc: DocumentFile,
        onProgress: (Float) -> Unit
    ): Int {
        val totalEntries = countZipEntries(uri).coerceAtLeast(1)
        var processed = 0
        var extractedCount = 0

        context.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input.buffered()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val cleanName = entry.name.replace('\\', '/').trimStart('/')
                    if (!entry.isDirectory && !shouldIgnoreEntry(cleanName)) {
                        val docFile = createNestedDocumentFile(rootDoc, cleanName)
                        if (docFile != null) {
                            context.contentResolver.openOutputStream(docFile.uri)?.use { output ->
                                zip.copyTo(output, bufferSize = DEFAULT_BUFFER_SIZE)
                            }
                            extractedCount++
                        }
                    }
                    processed++
                    onProgress((processed.toFloat() / totalEntries.toFloat()).coerceIn(0f, 1f))
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }
        return extractedCount
    }

    private fun extractRarToDocumentDir(
        uri: Uri,
        rootDoc: DocumentFile,
        onProgress: (Float) -> Unit
    ): Int {
        val rarFile = ensureTempRar(uri) ?: return 0
        var extractedCount = 0

        Archive(rarFile).use { archive ->
            val headers = archive.fileHeaders.filter {
                !it.isDirectory && !shouldIgnoreEntry(it.fileName.replace('\\', '/'))
            }
            val total = headers.size.coerceAtLeast(1)
            headers.forEachIndexed { index, header ->
                val cleanName = header.fileName.replace('\\', '/').trimStart('/')
                val docFile = createNestedDocumentFile(rootDoc, cleanName)
                if (docFile != null) {
                    context.contentResolver.openOutputStream(docFile.uri)?.use { output ->
                        archive.extractFile(header, output)
                    }
                    extractedCount++
                }
                onProgress(((index + 1).toFloat() / total.toFloat()).coerceIn(0f, 1f))
            }
        }
        return extractedCount
    }

    private fun createNestedDocumentFile(rootDoc: DocumentFile, relativePath: String): DocumentFile? {
        val parts = relativePath.split('/').filter { it.isNotBlank() && it != "." && it != ".." }
        if (parts.isEmpty()) return null

        var currentDir = rootDoc
        for (i in 0 until parts.lastIndex) {
            val dirName = parts[i]
            val existing = currentDir.findFile(dirName)
            currentDir = if (existing != null && existing.isDirectory) {
                existing
            } else {
                currentDir.createDirectory(dirName) ?: return null
            }
        }

        val fileName = parts.last()
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"

        currentDir.findFile(fileName)?.delete()
        return currentDir.createFile(mime, fileName)
    }

    private fun collectExtractedComics(dir: File, out: MutableList<ExtractedComicItem>) {
        val children = dir.listFiles() ?: return
        val hasDirectImages = children.any { it.isFile && isValidComicImageEntry(it.name) }
        if (hasDirectImages) {
            out.add(
                ExtractedComicItem(
                    uri = Uri.fromFile(dir),
                    title = dir.name,
                    fileName = dir.name
                )
            )
        }

        for (child in children) {
            if (child.isDirectory && !child.name.startsWith(".")) {
                collectExtractedComics(child, out)
            } else if (child.isFile) {
                val ext = child.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (ext in comicArchiveExtensions) {
                    out.add(
                        ExtractedComicItem(
                            uri = Uri.fromFile(child),
                            title = child.name.substringBeforeLast('.').ifBlank { child.name },
                            fileName = child.name
                        )
                    )
                }
            }
        }
    }

    private fun countZipEntries(uri: Uri): Int {
        var count = 0
        context.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input.buffered()).use { zip ->
                while (zip.nextEntry != null) {
                    count++
                    zip.closeEntry()
                }
            }
        }
        return count
    }

    private fun ensureTempRar(uri: Uri): File? {
        val cacheDir = File(context.cacheDir, "cbr_temp").apply { mkdirs() }
        val tempFile = File(cacheDir, "${uri.toString().hashCode().toUInt()}.cbr")
        if (!tempFile.exists() || tempFile.length() == 0L) {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output, bufferSize = DEFAULT_BUFFER_SIZE)
                }
            } ?: return null
        }
        return tempFile
    }

    private fun shouldIgnoreEntry(normalizedPath: String): Boolean {
        if (normalizedPath.contains("__MACOSX/", ignoreCase = true)) return true
        val fileName = normalizedPath.substringAfterLast('/')
        return fileName.isBlank() || fileName.startsWith(".")
    }
}
