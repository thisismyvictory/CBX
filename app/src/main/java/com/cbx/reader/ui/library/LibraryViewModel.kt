package com.cbx.reader.ui.library

import android.net.Uri
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.cbx.reader.data.archive.ArchiveInspectionResult
import com.cbx.reader.data.archive.CorruptArchiveException
import com.cbx.reader.data.archive.EncryptedArchiveException
import com.cbx.reader.data.archive.ExtractedComicItem
import com.cbx.reader.data.archive.NaturalOrderComparator
import com.cbx.reader.data.archive.UnsupportedRar5Exception
import com.cbx.reader.data.repository.ComicRepository
import com.cbx.reader.data.repository.FolderAccessException
import com.cbx.reader.domain.model.Comic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

class LibraryViewModel(
    private val repository: ComicRepository,
    private val savedStateHandle: SavedStateHandle
) : ViewModel() {

    private companion object {
        const val KEY_CURRENT_PATH = "library_current_path"
        const val KEY_SELECTED_TAB = "library_selected_tab"
    }

    private val currentPath: StateFlow<String> =
        savedStateHandle.getStateFlow(KEY_CURRENT_PATH, "")
    private val selectedTabRaw: StateFlow<String> =
        savedStateHandle.getStateFlow(KEY_SELECTED_TAB, LibraryTab.LIBRARY.name)
    private val isScanning = MutableStateFlow(false)
    private val pendingBundleComic = MutableStateFlow<Comic?>(null)
    private val isExtracting = MutableStateFlow(false)
    private val extractionProgress = MutableStateFlow(0f)
    private val extractedTempComics = MutableStateFlow<List<ExtractedComicItem>?>(null)
    private val folderAccessError = MutableStateFlow<String?>(null)
    private val errorMessage = MutableStateFlow<String?>(null)

    private data class ErrorState(
        val folderAccessError: String?,
        val message: String?
    )

    private val combinedErrors = combine(
        folderAccessError,
        errorMessage
    ) { accessError, message ->
        ErrorState(accessError, message)
    }

    private data class NavigationState(
        val folderUri: String?,
        val rootName: String,
        val path: String,
        val selectedTab: LibraryTab,
        val scanning: Boolean
    )

    private data class ExtractionState(
        val pendingBundle: Comic?,
        val extracting: Boolean,
        val progress: Float,
        val extractedItems: List<ExtractedComicItem>?
    )

    private val navigationState = combine(
        repository.folderUri,
        repository.rootFolderName,
        currentPath,
        selectedTabRaw,
        isScanning
    ) { folderUri, rootName, path, tabRaw, scanning ->
        val tab = LibraryTab.entries.firstOrNull { it.name == tabRaw } ?: LibraryTab.LIBRARY
        NavigationState(folderUri, rootName, path, tab, scanning)
    }

    private val extractionState = combine(
        pendingBundleComic,
        isExtracting,
        extractionProgress,
        extractedTempComics
    ) { pending, extracting, progress, items ->
        ExtractionState(pending, extracting, progress, items)
    }

    val uiState: StateFlow<LibraryUiState> = combine(
        repository.comics,
        repository.discoveredFolders,
        navigationState,
        extractionState,
        combinedErrors
    ) { allComics, discoveredFolders, nav, extraction, errors ->
        val path = nav.path
        val prefix = if (path.isEmpty()) "" else "$path/"

        val directComics = allComics
            .filter { it.relativePath == path }
            .sortedWith { a, b -> NaturalOrderComparator.compare(a.title, b.title) }

        val folderCounts = linkedMapOf<String, Int>()
        for (comic in allComics) {
            if (comic.relativePath.length > prefix.length && comic.relativePath.startsWith(prefix)) {
                val remainder = comic.relativePath.removePrefix(prefix)
                val childName = remainder.substringBefore('/')
                if (childName.isNotEmpty()) {
                    folderCounts[childName] = (folderCounts[childName] ?: 0) + 1
                }
            }
        }

        // Asegura que todas las subcarpetas detectadas (incluso vacías o sin cómics directos) aparezcan
        for (folder in discoveredFolders) {
            if (folder.parentRelativePath == path && folder.name !in folderCounts) {
                folderCounts[folder.name] = 0
            }
        }

        val subfolders = folderCounts.entries
            .map { (name, count) ->
                val fullPath = if (path.isEmpty()) name else "$path/$name"
                LibraryFolder(
                    name = name,
                    fullRelativePath = fullPath,
                    comicCount = count
                )
            }
            .sortedWith { a, b -> NaturalOrderComparator.compare(a.name, b.name) }

        val allFolderPaths = linkedSetOf<String>()
        for (folder in discoveredFolders) {
            allFolderPaths.add(folder.fullRelativePath)
        }
        for (comic in allComics) {
            if (comic.relativePath.isNotEmpty()) {
                val parts = comic.relativePath.split('/')
                for (i in parts.indices) {
                    allFolderPaths.add(parts.take(i + 1).joinToString("/"))
                }
            }
        }

        val allDirectories = buildList {
            if (!nav.folderUri.isNullOrBlank()) {
                add(
                    LibraryFolder(
                        name = nav.rootName,
                        fullRelativePath = "",
                        comicCount = allComics.size
                    )
                )
            }
            allFolderPaths
                .sortedWith(NaturalOrderComparator)
                .forEach { folderPath ->
                    val folderPrefix = "$folderPath/"
                    val count = allComics.count {
                        it.relativePath == folderPath || it.relativePath.startsWith(folderPrefix)
                    }
                    add(
                        LibraryFolder(
                            name = folderPath.substringAfterLast('/'),
                            fullRelativePath = folderPath,
                            comicCount = count
                        )
                    )
                }
        }

        Log.d(
            "CBX_SCAN",
            "Emitiendo LibraryUiState: path='$path', tab=${nav.selectedTab}, totalComics=${allComics.size}, directComics=${directComics.size}, subfolders=${subfolders.size}, allDirs=${allDirectories.size}, isScanning=${nav.scanning}"
        )

        LibraryUiState(
            rootFolderName = nav.rootName,
            currentPath = path,
            selectedTab = nav.selectedTab,
            subfolders = subfolders,
            allDirectories = allDirectories,
            comics = directComics,
            hasFolderSelected = !nav.folderUri.isNullOrBlank(),
            isScanning = nav.scanning,
            pendingBundleComic = extraction.pendingBundle,
            isExtracting = extraction.extracting,
            extractionProgress = extraction.progress,
            extractedTempComics = extraction.extractedItems,
            folderAccessError = errors.folderAccessError,
            errorMessage = errors.message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = LibraryUiState()
    )

    init {
        viewModelScope.launch {
            val savedUri = repository.getSavedFolderUriOnce()
            if (!savedUri.isNullOrBlank()) {
                Log.d("CBX_SCAN", "Carpeta guardada detectada ($savedUri); sincronizando subcarpetas y cómics")
                rescanFolder()
            }
        }
    }

    fun selectTab(tab: LibraryTab) {
        savedStateHandle[KEY_SELECTED_TAB] = tab.name
    }

    fun openFolder(relativePath: String) {
        savedStateHandle[KEY_CURRENT_PATH] = relativePath
        savedStateHandle[KEY_SELECTED_TAB] = LibraryTab.LIBRARY.name
    }

    fun navigateUp() {
        val current = currentPath.value
        if (current.isEmpty()) return
        savedStateHandle[KEY_CURRENT_PATH] = current.substringBeforeLast('/', "")
    }

    fun onComicClicked(comic: Comic, onOpenReader: (Uri) -> Unit) {
        val lower = comic.fileName.lowercase(Locale.ROOT)
        val needsInspection = comic.isBundle || lower.endsWith(".zip") || lower.endsWith(".rar")
        if (!needsInspection) {
            onOpenReader(comic.uri)
            return
        }

        if (comic.isBundle) {
            pendingBundleComic.value = comic
            return
        }

        viewModelScope.launch {
            isScanning.value = true
            errorMessage.value = null
            try {
                when (repository.inspectArchive(comic.uri, comic.fileName)) {
                    is ArchiveInspectionResult.SingleComic -> onOpenReader(comic.uri)
                    is ArchiveInspectionResult.MultiComicBundle -> pendingBundleComic.value = comic
                    ArchiveInspectionResult.EmptyOrUnsupported -> {
                        errorMessage.value = "El archivo no contiene imágenes ni cómics válidos."
                    }
                }
            } catch (e: UnsupportedRar5Exception) {
                errorMessage.value = e.message ?: "Formato RAR5 no compatible."
            } catch (e: EncryptedArchiveException) {
                errorMessage.value = e.message ?: "El archivo está protegido con contraseña."
            } catch (e: CorruptArchiveException) {
                errorMessage.value = e.message ?: "El archivo está dañado."
            } catch (e: Exception) {
                Log.e("CBX_READER", "Error inspeccionando ${comic.fileName}", e)
                errorMessage.value = e.localizedMessage ?: "No se pudo inspeccionar el archivo."
            } finally {
                isScanning.value = false
            }
        }
    }

    fun dismissBundleDialog() {
        pendingBundleComic.value = null
    }

    fun dismissExtractedList() {
        extractedTempComics.value = null
    }

    fun extractBundleToTemp() {
        val bundle = pendingBundleComic.value ?: return
        pendingBundleComic.value = null
        viewModelScope.launch {
            isExtracting.value = true
            extractionProgress.value = 0f
            try {
                val items = repository.extractToTempAndList(
                    uri = bundle.uri,
                    fileName = bundle.fileName,
                    onProgress = { progress -> extractionProgress.value = progress }
                )
                if (items.isEmpty()) {
                    errorMessage.value = "No se encontraron cómics dentro del archivo."
                } else {
                    extractedTempComics.value = items
                }
            } catch (e: Exception) {
                errorMessage.value = e.localizedMessage ?: "Error al descomprimir el archivo"
            } finally {
                isExtracting.value = false
            }
        }
    }

    fun extractBundleToCurrentFolder() {
        val bundle = pendingBundleComic.value ?: return
        pendingBundleComic.value = null
        viewModelScope.launch {
            isExtracting.value = true
            extractionProgress.value = 0f
            try {
                val count = repository.extractToCurrentFolderAndRescan(
                    uri = bundle.uri,
                    fileName = bundle.fileName,
                    onProgress = { progress -> extractionProgress.value = progress }
                )
                if (count == 0) {
                    errorMessage.value = "No se pudieron extraer archivos en la carpeta actual."
                }
            } catch (e: Exception) {
                errorMessage.value = e.localizedMessage ?: "Error al extraer en la carpeta actual"
            } finally {
                isExtracting.value = false
            }
        }
    }

    fun onFolderSelected(treeUri: Uri) {
        savedStateHandle[KEY_CURRENT_PATH] = ""
        savedStateHandle[KEY_SELECTED_TAB] = LibraryTab.LIBRARY.name
        runFolderScan("onFolderSelected($treeUri)") {
            repository.scanFolder(treeUri)
        }
    }

    fun rescanFolder() {
        runFolderScan("rescanFolder") {
            repository.rescanCurrentFolder()
        }
    }

    private fun runFolderScan(
        actionLabel: String,
        scanBlock: suspend () -> Int
    ) {
        viewModelScope.launch {
            isScanning.value = true
            folderAccessError.value = null
            errorMessage.value = null
            try {
                val count = scanBlock()
                Log.d("CBX_SCAN", "$actionLabel completado: $count cómics procesados")
            } catch (e: FolderAccessException) {
                Log.e("CBX_SCAN", "Permiso SAF revocado o carpeta inaccesible en $actionLabel", e)
                folderAccessError.value = e.message ?: "Se perdió el permiso de acceso a la carpeta."
            } catch (e: Exception) {
                Log.e("CBX_SCAN", "Error en $actionLabel", e)
                errorMessage.value = e.localizedMessage ?: "Error al escanear la carpeta"
            } finally {
                isScanning.value = false
            }
        }
    }

    fun clearError() {
        errorMessage.value = null
    }

    class Factory(
        private val repository: ComicRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            return LibraryViewModel(
                repository = repository,
                savedStateHandle = extras.createSavedStateHandle()
            ) as T
        }
    }
}
