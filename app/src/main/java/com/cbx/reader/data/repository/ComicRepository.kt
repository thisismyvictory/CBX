package com.cbx.reader.data.repository

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.cbx.reader.data.archive.ArchiveExtractor
import com.cbx.reader.data.archive.ArchiveInspectionResult
import com.cbx.reader.data.archive.ArchiveInspector
import com.cbx.reader.data.archive.ComicArchiveReaderFactory
import com.cbx.reader.data.archive.ExtractedComicItem
import com.cbx.reader.data.local.ComicDao
import com.cbx.reader.data.local.ComicEntity
import com.cbx.reader.data.local.ReadingHistoryDao
import com.cbx.reader.data.local.ReadingHistoryEntity
import com.cbx.reader.data.local.UserPreferencesRepository
import com.cbx.reader.domain.model.Comic
import com.cbx.reader.domain.model.ReadingHistoryItem
import com.cbx.reader.domain.model.ReadingMode
import com.cbx.reader.domain.model.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.Locale

class ComicRepository(
    private val context: Context,
    private val comicDao: ComicDao,
    private val readingHistoryDao: ReadingHistoryDao,
    private val preferences: UserPreferencesRepository,
    private val readerFactory: ComicArchiveReaderFactory,
    private val archiveInspector: ArchiveInspector,
    private val archiveExtractor: ArchiveExtractor
) {
    val comics: Flow<List<Comic>> = comicDao.observeAll().map { list ->
        list.map { it.toDomain() }
    }

    val history: Flow<List<ReadingHistoryItem>> = readingHistoryDao.observeAll().map { list ->
        list.map { it.toDomain() }
    }

    val folderUri: Flow<String?> = preferences.folderUri
    val readingMode: Flow<ReadingMode> = preferences.readingMode
    val themeMode: Flow<ThemeMode> = preferences.themeMode

    fun observeComic(uri: Uri): Flow<Comic?> =
        comicDao.observeByUri(uri.toString()).map { it?.toDomain() }

    suspend fun setReadingMode(mode: ReadingMode) {
        preferences.saveReadingMode(mode)
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        preferences.saveThemeMode(mode)
    }

    suspend fun updateReadingProgress(uri: Uri, page: Int) {
        val now = System.currentTimeMillis()
        val clamped = page.coerceAtLeast(0)
        comicDao.updateProgress(
            uri = uri.toString(),
            page = clamped,
            timestamp = now
        )
        readingHistoryDao.updateProgress(
            uri = uri.toString(),
            page = clamped,
            timestamp = now
        )
    }

    suspend fun recordHistoryAccess(
        uri: Uri,
        title: String,
        fileName: String,
        lastReadPage: Int,
        totalPages: Int
    ) {
        readingHistoryDao.upsert(
            ReadingHistoryEntity(
                uri = uri.toString(),
                title = title,
                fileName = fileName,
                displayLocation = formatDisplayLocation(uri),
                lastReadPage = lastReadPage.coerceAtLeast(0),
                totalPages = totalPages.coerceAtLeast(1),
                lastAccessedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun removeHistoryItem(uri: Uri) {
        readingHistoryDao.deleteByUri(uri.toString())
    }

    suspend fun clearHistory() {
        readingHistoryDao.clearAll()
    }

    suspend fun updateTotalPages(uri: Uri, totalPages: Int) {
        if (totalPages > 0) {
            comicDao.updateTotalPages(uri.toString(), totalPages)
        }
    }

    suspend fun inspectArchive(uri: Uri, fileNameHint: String? = null): ArchiveInspectionResult =
        archiveInspector.inspect(uri, fileNameHint)

    suspend fun extractToTempAndList(
        uri: Uri,
        fileName: String,
        onProgress: (Float) -> Unit
    ): List<ExtractedComicItem> = archiveExtractor.extractToTempAndList(uri, fileName, onProgress)

    suspend fun extractToCurrentFolderAndRescan(
        uri: Uri,
        fileName: String,
        onProgress: (Float) -> Unit
    ): Int {
        val currentFolder = preferences.getFolderUriOnce() ?: return 0
        val treeUri = Uri.parse(currentFolder)
        val extracted = archiveExtractor.extractToCurrentFolder(uri, fileName, treeUri, onProgress)
        if (extracted > 0) {
            scanFolder(treeUri)
        }
        return extracted
    }

    /**
     * Scans the SAF directory tree at [treeUri], extracts page counts for newly discovered
     * CBZ/CBR/ZIP/RAR archives, preserves existing reading progress, and syncs Room.
     */
    suspend fun scanFolder(treeUri: Uri): Int = withContext(Dispatchers.IO) {
        preferences.saveFolderUri(treeUri.toString())

        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext 0
        val existingByUri = comicDao.getAllOnce().associateBy { it.uri }

        val discoveredFiles = mutableListOf<DocumentFile>()
        collectComicFiles(root, discoveredFiles)

        val entities = discoveredFiles.mapNotNull { file ->
            val name = file.name ?: return@mapNotNull null
            val uriString = file.uri.toString()
            val existing = existingByUri[uriString]
            val lowerName = name.lowercase(Locale.ROOT)
            val isGenericArchive = lowerName.endsWith(".zip") || lowerName.endsWith(".rar")

            var totalPages = existing?.totalPages ?: 0
            var isBundle = existing?.isBundle ?: false

            if (existing == null || (totalPages <= 0 && !isBundle)) {
                if (isGenericArchive) {
                    when (val result = archiveInspector.inspect(file.uri, name)) {
                        is ArchiveInspectionResult.SingleComic -> {
                            totalPages = result.pageCount
                            isBundle = false
                        }
                        is ArchiveInspectionResult.MultiComicBundle -> {
                            totalPages = 0
                            isBundle = true
                        }
                        ArchiveInspectionResult.EmptyOrUnsupported -> return@mapNotNull null
                    }
                } else {
                    totalPages = readerFactory.create(file.uri, name)?.use { reader ->
                        reader.getPageCount()
                    } ?: 0
                    if (totalPages <= 0) return@mapNotNull null
                }
            }

            val title = name.substringBeforeLast('.').ifBlank { name }
            val clampedPage = if (totalPages > 0) {
                existing?.lastReadPage?.coerceIn(0, totalPages - 1) ?: 0
            } else {
                0
            }

            ComicEntity(
                uri = uriString,
                title = title,
                fileName = name,
                folderUri = treeUri.toString(),
                totalPages = totalPages,
                lastReadPage = clampedPage,
                lastReadTimestamp = existing?.lastReadTimestamp ?: 0L,
                isBundle = isBundle
            )
        }

        if (entities.isEmpty()) {
            comicDao.deleteAll()
        } else {
            comicDao.upsertAll(entities)
            comicDao.deleteNotIn(entities.map { it.uri })
        }

        entities.size
    }

    suspend fun rescanCurrentFolder(): Int {
        val currentUri = preferences.getFolderUriOnce() ?: return 0
        return scanFolder(Uri.parse(currentUri))
    }

    private fun formatDisplayLocation(uri: Uri): String {
        if (uri.scheme == "file") {
            return "Temporal / Extraído"
        }
        val segment = uri.lastPathSegment ?: return "Almacenamiento local"
        val relativePath = segment.substringAfter(':', segment).replace('\\', '/')
        val parentDir = relativePath.substringBeforeLast('/', "")
        return if (parentDir.isBlank()) "/" else "$parentDir/"
    }

    private fun collectComicFiles(dir: DocumentFile, out: MutableList<DocumentFile>) {
        val children = dir.listFiles()
        for (child in children) {
            if (child.isDirectory) {
                val dirName = child.name ?: ""
                if (!dirName.startsWith(".")) {
                    collectComicFiles(child, out)
                }
            } else if (child.isFile) {
                val name = child.name?.lowercase(Locale.ROOT) ?: continue
                if (name.endsWith(".cbz") || name.endsWith(".cbr") ||
                    name.endsWith(".zip") || name.endsWith(".rar")
                ) {
                    out.add(child)
                }
            }
        }
    }
}
