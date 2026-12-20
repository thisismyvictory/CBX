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
import java.io.InputStream
import java.io.OutputStream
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
    companion object {
        private const val MAX_ENTRY_BYTES = 50L * 1024L * 1024L // 50 MB per entry
        private const val MAX_BUNDLE_BYTES = 1536L * 1024L * 1024L // 1.5 GB per bundle
    }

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
        var totalExtractedBytes = 0L
        val canonicalDestDir = destDir.canonicalFile
        val canonicalDestPrefix = canonicalDestDir.path + File.separator

        context.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input.buffered()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val cleanName = entry.name.replace('\\', '/')
                    if (!entry.isDirectory && !shouldIgnoreEntry(cleanName)) {
                        val outFile = File(canonicalDestDir, cleanName).canonicalFile
                        if (outFile.path.startsWith(canonicalDestPrefix)) {
                            outFile.parentFile?.mkdirs()
                            val remainingBundle = (MAX_BUNDLE_BYTES - totalExtractedBytes).coerceAtLeast(0L)
                            val entryLimit = minOf(MAX_ENTRY_BYTES, remainingBundle)
                            FileOutputStream(outFile).use { output ->
                                totalExtractedBytes += copyBounded(zip, output, entryLimit)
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

    private suspend fun extractRarToLocalDir(
        uri: Uri,
        destDir: File,
        onProgress: (Float) -> Unit
    ) {
        if (readerFactory.isRar5(uri)) {
            throw UnsupportedRar5Exception()
        }
        val rarFile = ArchiveCacheManager.getLocalArchiveFile(context, uri, "cbr") ?: return
        val canonicalDestDir = destDir.canonicalFile
        val canonicalDestPrefix = canonicalDestDir.path + File.separator
        var totalExtractedBytes = 0L

        Archive(rarFile).use { archive ->
            val headers = archive.fileHeaders.filter {
                !it.isDirectory && !shouldIgnoreEntry(it.fileName.replace('\\', '/'))
            }
            val total = headers.size.coerceAtLeast(1)
            headers.forEachIndexed { index, header ->
                val cleanName = header.fileName.replace('\\', '/')
                val outFile = File(canonicalDestDir, cleanName).canonicalFile
                if (outFile.path.startsWith(canonicalDestPrefix)) {
                    val declaredSize = header.fullUnpackSize
                    if (declaredSize > MAX_ENTRY_BYTES || totalExtractedBytes + declaredSize > MAX_BUNDLE_BYTES) {
                        throw IllegalStateException("Archivo excede el límite máximo de descompresión permitido.")
                    }
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { output ->
                        archive.extractFile(header, output)
                    }
                    totalExtractedBytes += outFile.length()
                    if (totalExtractedBytes > MAX_BUNDLE_BYTES) {
                        throw IllegalStateException("El bundle excede el límite máximo de descompresión permitido.")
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
        val dirCache = mutableMapOf<String, DocumentFile>()

        context.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input.buffered()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val cleanName = entry.name.replace('\\', '/').trimStart('/')
                    if (!entry.isDirectory && !shouldIgnoreEntry(cleanName)) {
                        val docFile = createNestedDocumentFile(rootDoc, cleanName, dirCache)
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

    private suspend fun extractRarToDocumentDir(
        uri: Uri,
        rootDoc: DocumentFile,
        onProgress: (Float) -> Unit
    ): Int {
        if (readerFactory.isRar5(uri)) {
            throw UnsupportedRar5Exception()
        }
        val rarFile = ArchiveCacheManager.getLocalArchiveFile(context, uri, "cbr") ?: return 0
        var extractedCount = 0
        val dirCache = mutableMapOf<String, DocumentFile>()

        Archive(rarFile).use { archive ->
            val headers = archive.fileHeaders.filter {
                !it.isDirectory && !shouldIgnoreEntry(it.fileName.replace('\\', '/'))
            }
            val total = headers.size.coerceAtLeast(1)
            headers.forEachIndexed { index, header ->
                val cleanName = header.fileName.replace('\\', '/').trimStart('/')
                val docFile = createNestedDocumentFile(rootDoc, cleanName, dirCache)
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

    private fun createNestedDocumentFile(
        rootDoc: DocumentFile,
        relativePath: String,
        dirCache: MutableMap<String, DocumentFile>
    ): DocumentFile? {
        val parts = relativePath.split('/').filter { it.isNotBlank() && it != "." && it != ".." }
        if (parts.isEmpty()) return null

        var currentDir = rootDoc
        val keyBuilder = StringBuilder()
        for (i in 0 until parts.lastIndex) {
            val dirName = parts[i]
            if (keyBuilder.isNotEmpty()) keyBuilder.append('/')
            keyBuilder.append(dirName)
            val cacheKey = keyBuilder.toString()

            currentDir = dirCache[cacheKey] ?: run {
                val existing = currentDir.findFile(dirName)
                val resolved = if (existing != null && existing.isDirectory) {
                    existing
                } else {
                    currentDir.createDirectory(dirName) ?: return null
                }
                dirCache[cacheKey] = resolved
                resolved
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

    private fun copyBounded(input: InputStream, output: OutputStream, maxBytes: Long): Long {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var copied = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            copied += read
            if (copied > maxBytes) {
                throw IllegalStateException("Archivo excede el límite máximo de descompresión permitido.")
            }
            output.write(buffer, 0, read)
        }
        return copied
    }

    private fun shouldIgnoreEntry(normalizedPath: String): Boolean {
        if (normalizedPath.contains("__MACOSX/", ignoreCase = true)) return true
        val fileName = normalizedPath.substringAfterLast('/')
        return fileName.isBlank() || fileName.startsWith(".")
    }
}
