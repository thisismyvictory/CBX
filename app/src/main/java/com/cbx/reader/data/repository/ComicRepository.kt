package com.cbx.reader.data.repository

import android.content.Context
import android.net.Uri
import android.util.Log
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.Locale

data class DiscoveredFolder(
    val name: String,
    val parentRelativePath: String,
    val fullRelativePath: String,
    val uri: Uri
)

class ComicRepository(
    private val context: Context,
    private val comicDao: ComicDao,
    private val readingHistoryDao: ReadingHistoryDao,
    private val preferences: UserPreferencesRepository,
    private val readerFactory: ComicArchiveReaderFactory,
    private val archiveInspector: ArchiveInspector,
    private val archiveExtractor: ArchiveExtractor
) {
    private val _discoveredFolders = MutableStateFlow<List<DiscoveredFolder>>(emptyList())
    val discoveredFolders: StateFlow<List<DiscoveredFolder>> = _discoveredFolders.asStateFlow()

    val comics: Flow<List<Comic>> = comicDao.observeAll().map { list ->
        list.map { it.toDomain() }
    }

    val history: Flow<List<ReadingHistoryItem>> = readingHistoryDao.observeAll().map { list ->
        list.map { it.toDomain() }
    }

    val folderUri: Flow<String?> = preferences.folderUri
    val rootFolderName: Flow<String> = preferences.rootFolderName
    val readingMode: Flow<ReadingMode> = preferences.readingMode
    val themeMode: Flow<ThemeMode> = preferences.themeMode
    val readerBrightness: Flow<Float> = preferences.readerBrightness

    fun observeComic(uri: Uri): Flow<Comic?> =
        comicDao.observeByUri(uri.toString()).map { it?.toDomain() }

    suspend fun setReadingMode(mode: ReadingMode) {
        preferences.saveReadingMode(mode)
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        preferences.saveThemeMode(mode)
    }

    suspend fun setReaderBrightness(brightness: Float) {
        preferences.saveReaderBrightness(brightness)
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

    private data class DiscoveredComicFile(
        val uri: Uri,
        val name: String,
        val relativePath: String
    )

    companion object {
        private const val SCAN_TAG = "CBX_SCAN"
        private val SUPPORTED_EXTENSIONS = setOf("cbz", "cbr", "zip", "rar")
    }

    suspend fun getSavedFolderUriOnce(): String? = preferences.getFolderUriOnce()

    suspend fun getComicsCountOnce(): Int = withContext(Dispatchers.IO) {
        comicDao.getAllOnce().size
    }

    /**
     * Scans the SAF directory tree at [treeUri] recursively using [DocumentFile.fromTreeUri]
     * and [DocumentFile.listFiles], separating subfolders and CBZ/CBR/ZIP/RAR files,
     * emitting discovered folders and syncing Room.
     */
    suspend fun scanFolder(treeUri: Uri): Int = withContext(Dispatchers.IO) {
        try {
            val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
            if (rootDoc == null || !rootDoc.exists() || !rootDoc.isDirectory) {
                Log.e(SCAN_TAG, "Error escaneando: DocumentFile.fromTreeUri inválido para treeUri=$treeUri")
                throw IllegalStateException("No se pudo acceder a la carpeta seleccionada.")
            }

            val rootName = rootDoc.name?.takeIf { it.isNotBlank() } ?: "Comics"
            preferences.saveFolderUri(treeUri.toString(), rootName)

            val discoveredFoldersList = mutableListOf<DiscoveredFolder>()
            val discoveredFiles = mutableListOf<DiscoveredComicFile>()

            scanDocumentDirectoryRecursive(
                treeUri = treeUri,
                dirDoc = rootDoc,
                currentRelativePath = "",
                outFolders = discoveredFoldersList,
                outFiles = discoveredFiles
            )

            _discoveredFolders.value = discoveredFoldersList
            Log.d(
                SCAN_TAG,
                "Resumen escaneo: subcarpetas=${discoveredFoldersList.size}, cómics=${discoveredFiles.size}"
            )

            val existingByUri = comicDao.getAllOnce().associateBy { it.uri }

            // Fase 1: guardar y emitir inmediatamente para mostrar carpetas y cómics sin esperar inspección pesada
            val initialEntities = discoveredFiles.map { file ->
                val name = file.name
                val uriString = file.uri.toString()
                val existing = existingByUri[uriString]
                val totalPages = existing?.totalPages ?: 0
                val isBundle = existing?.isBundle ?: false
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
                    relativePath = file.relativePath,
                    totalPages = totalPages,
                    lastReadPage = clampedPage,
                    lastReadTimestamp = existing?.lastReadTimestamp ?: 0L,
                    isBundle = isBundle
                )
            }

            if (initialEntities.isEmpty()) {
                comicDao.deleteAll()
            } else {
                comicDao.upsertAll(initialEntities)
                val activeUris = initialEntities.mapTo(HashSet(initialEntities.size)) { it.uri }
                val staleUris = existingByUri.keys.filter { it !in activeUris }
                staleUris.chunked(500).forEach { chunk ->
                    comicDao.deleteByUris(chunk)
                }
            }

            // Fase 2: calcular páginas y detectar colecciones en archivos nuevos sin descartar ninguno si falla
            val updatedEntities = initialEntities.mapNotNull { entity ->
                val needsInspection = entity.totalPages <= 0 && !entity.isBundle
                if (!needsInspection) return@mapNotNull null

                val fileUri = Uri.parse(entity.uri)
                val ext = entity.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                val isGenericArchive = ext == "zip" || ext == "rar"

                try {
                    if (isGenericArchive) {
                        when (val result = archiveInspector.inspect(fileUri, entity.fileName)) {
                            is ArchiveInspectionResult.SingleComic -> {
                                entity.copy(totalPages = result.pageCount, isBundle = false)
                            }
                            is ArchiveInspectionResult.MultiComicBundle -> {
                                entity.copy(totalPages = 0, isBundle = true)
                            }
                            ArchiveInspectionResult.EmptyOrUnsupported -> null
                        }
                    } else {
                        val pages = readerFactory.create(fileUri, entity.fileName)?.use { reader ->
                            reader.getPageCount()
                        } ?: 0
                        if (pages > 0) entity.copy(totalPages = pages) else null
                    }
                } catch (e: Exception) {
                    Log.e(SCAN_TAG, "Error escaneando archivo ${entity.fileName}", e)
                    null
                }
            }

            if (updatedEntities.isNotEmpty()) {
                comicDao.upsertAll(updatedEntities)
            }

            initialEntities.size
        } catch (e: Exception) {
            Log.e(SCAN_TAG, "Error escaneando", e)
            throw e
        }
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

    private fun scanDocumentDirectoryRecursive(
        treeUri: Uri,
        dirDoc: DocumentFile,
        currentRelativePath: String,
        outFolders: MutableList<DiscoveredFolder>,
        outFiles: MutableList<DiscoveredComicFile>
    ) {
        val files = try {
            dirDoc.listFiles()
        } catch (e: Exception) {
            Log.e(SCAN_TAG, "Error escaneando", e)
            return
        }

        Log.d(SCAN_TAG, "treeUri=$treeUri | items=${files.size}")

        for (file in files) {
            val fileName = file.name
            val isDir = file.isDirectory
            Log.d(SCAN_TAG, "name=$fileName | isDirectory=$isDir | isFile=${file.isFile} | uri=${file.uri}")

            if (fileName.isNullOrBlank()) {
                continue
            }

            if (isDir) {
                if (fileName.startsWith(".")) {
                    Log.d(SCAN_TAG, "Carpeta oculta omitida: $fileName")
                    continue
                }
                val nextPath = if (currentRelativePath.isEmpty()) {
                    fileName
                } else {
                    "$currentRelativePath/$fileName"
                }
                outFolders.add(
                    DiscoveredFolder(
                        name = fileName,
                        parentRelativePath = currentRelativePath,
                        fullRelativePath = nextPath,
                        uri = file.uri
                    )
                )
                scanDocumentDirectoryRecursive(
                    treeUri = treeUri,
                    dirDoc = file,
                    currentRelativePath = nextPath,
                    outFolders = outFolders,
                    outFiles = outFiles
                )
            } else {
                val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (extension in SUPPORTED_EXTENSIONS) {
                    outFiles.add(
                        DiscoveredComicFile(
                            uri = file.uri,
                            name = fileName,
                            relativePath = currentRelativePath
                        )
                    )
                }
            }
        }
    }
}
