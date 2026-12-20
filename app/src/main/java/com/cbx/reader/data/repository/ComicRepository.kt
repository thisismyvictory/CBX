package com.cbx.reader.data.repository

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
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

class FolderAccessException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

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
     * Scans the SAF directory tree at [treeUri] recursively using [DocumentsContract],
     * separating subfolders and CBZ/CBR/ZIP/RAR files in 2 phases (fast list first,
     * metadata/page count in phase 2). Throws [FolderAccessException] if SAF permission
     * was revoked or the folder is inaccessible.
     */
    suspend fun scanFolder(treeUri: Uri): Int = withContext(Dispatchers.IO) {
        try {
            val rootDoc = try {
                DocumentFile.fromTreeUri(context, treeUri)
            } catch (e: SecurityException) {
                throw FolderAccessException("Se perdió el permiso de acceso a la carpeta seleccionada.", e)
            } catch (e: IllegalArgumentException) {
                throw FolderAccessException("La carpeta seleccionada ya no es válida.", e)
            }

            if (rootDoc == null || !rootDoc.exists() || !rootDoc.isDirectory) {
                Log.e(SCAN_TAG, "Carpeta inaccesible o eliminada para treeUri=$treeUri")
                throw FolderAccessException("No se pudo acceder a la carpeta seleccionada. Es posible que se haya revocado el permiso o movido la carpeta.")
            }

            val rootDocId = try {
                DocumentsContract.getTreeDocumentId(treeUri)
            } catch (e: IllegalArgumentException) {
                throw FolderAccessException("La URI de la carpeta ya no es válida.", e)
            }

            val rootName = rootDoc.name?.takeIf { it.isNotBlank() } ?: "Comics"
            preferences.saveFolderUri(treeUri.toString(), rootName)

            val discoveredFoldersList = mutableListOf<DiscoveredFolder>()
            val discoveredFiles = mutableListOf<DiscoveredComicFile>()
            val visitedDocIds = hashSetOf(rootDocId)

            scanTreeWithDocumentsContract(
                treeUri = treeUri,
                parentDocId = rootDocId,
                currentRelativePath = "",
                visitedDocIds = visitedDocIds,
                outFolders = discoveredFoldersList,
                outFiles = discoveredFiles,
                isRoot = true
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

    private fun scanTreeWithDocumentsContract(
        treeUri: Uri,
        parentDocId: String,
        currentRelativePath: String,
        visitedDocIds: MutableSet<String>,
        outFolders: MutableList<DiscoveredFolder>,
        outFiles: MutableList<DiscoveredComicFile>,
        isRoot: Boolean = false
    ) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )

        val cursor = try {
            context.contentResolver.query(childrenUri, projection, null, null, null)
        } catch (e: SecurityException) {
            throw FolderAccessException("Se perdió el permiso de acceso a la carpeta seleccionada.", e)
        } catch (e: IllegalArgumentException) {
            if (isRoot) {
                throw FolderAccessException("La carpeta seleccionada ya no es accesible.", e)
            }
            Log.w(SCAN_TAG, "Subcarpeta inaccesible ($currentRelativePath): ${e.message}")
            return
        } catch (e: Exception) {
            if (isRoot) {
                throw FolderAccessException("No se pudo leer la carpeta seleccionada.", e)
            }
            Log.e(SCAN_TAG, "Error consultando subcarpeta $currentRelativePath", e)
            return
        }

        if (cursor == null) {
            if (isRoot) {
                throw FolderAccessException("No se obtuvo respuesta al leer la carpeta seleccionada.")
            }
            return
        }

        cursor.use { c ->
            val idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            if (idCol < 0 || nameCol < 0 || mimeCol < 0) return

            while (c.moveToNext()) {
                val docId = c.getString(idCol) ?: continue
                val fileName = c.getString(nameCol) ?: continue
                val mimeType = c.getString(mimeCol) ?: ""

                if (fileName.isBlank()) continue

                if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (fileName.startsWith(".") || !visitedDocIds.add(docId)) {
                        continue
                    }
                    val nextPath = if (currentRelativePath.isEmpty()) {
                        fileName
                    } else {
                        "$currentRelativePath/$fileName"
                    }
                    val dirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    outFolders.add(
                        DiscoveredFolder(
                            name = fileName,
                            parentRelativePath = currentRelativePath,
                            fullRelativePath = nextPath,
                            uri = dirUri
                        )
                    )
                    scanTreeWithDocumentsContract(
                        treeUri = treeUri,
                        parentDocId = docId,
                        currentRelativePath = nextPath,
                        visitedDocIds = visitedDocIds,
                        outFolders = outFolders,
                        outFiles = outFiles,
                        isRoot = false
                    )
                } else {
                    val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    if (extension in SUPPORTED_EXTENSIONS) {
                        val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        outFiles.add(
                            DiscoveredComicFile(
                                uri = fileUri,
                                name = fileName,
                                relativePath = currentRelativePath
                            )
                        )
                    }
                }
            }
        }
    }
}
