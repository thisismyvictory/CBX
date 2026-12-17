package com.cbx.reader.ui.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.cbx.reader.data.archive.ArchiveInspectionResult
import com.cbx.reader.data.archive.ExtractedComicItem
import com.cbx.reader.data.archive.NaturalOrderComparator
import com.cbx.reader.data.repository.ComicRepository
import com.cbx.reader.domain.model.Comic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

class LibraryViewModel(
    private val repository: ComicRepository
) : ViewModel() {

    private val currentPath = MutableStateFlow("")
    private val isScanning = MutableStateFlow(false)
    private val pendingBundleComic = MutableStateFlow<Comic?>(null)
    private val isExtracting = MutableStateFlow(false)
    private val extractionProgress = MutableStateFlow(0f)
    private val extractedTempComics = MutableStateFlow<List<ExtractedComicItem>?>(null)
    private val errorMessage = MutableStateFlow<String?>(null)

    private data class NavigationState(
        val folderUri: String?,
        val rootName: String,
        val path: String,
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
        isScanning
    ) { folderUri, rootName, path, scanning ->
        NavigationState(folderUri, rootName, path, scanning)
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
        navigationState,
        extractionState,
        errorMessage
    ) { allComics, nav, extraction, error ->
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

        LibraryUiState(
            rootFolderName = nav.rootName,
            currentPath = path,
            subfolders = subfolders,
            comics = directComics,
            totalComicsCount = allComics.size,
            hasFolderSelected = !nav.folderUri.isNullOrBlank(),
            isScanning = nav.scanning,
            pendingBundleComic = extraction.pendingBundle,
            isExtracting = extraction.extracting,
            extractionProgress = extraction.progress,
            extractedTempComics = extraction.extractedItems,
            errorMessage = error
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = LibraryUiState()
    )

    fun openFolder(relativePath: String) {
        currentPath.value = relativePath
    }

    fun navigateUp() {
        val current = currentPath.value
        if (current.isEmpty()) return
        currentPath.value = current.substringBeforeLast('/', "")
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
            when (repository.inspectArchive(comic.uri, comic.fileName)) {
                is ArchiveInspectionResult.SingleComic -> onOpenReader(comic.uri)
                is ArchiveInspectionResult.MultiComicBundle -> pendingBundleComic.value = comic
                ArchiveInspectionResult.EmptyOrUnsupported -> {
                    errorMessage.value = "El archivo no contiene imágenes ni cómics válidos."
                }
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
        currentPath.value = ""
        viewModelScope.launch {
            isScanning.value = true
            errorMessage.value = null
            try {
                repository.scanFolder(treeUri)
            } catch (e: Exception) {
                errorMessage.value = e.localizedMessage ?: "Error al escanear la carpeta"
            } finally {
                isScanning.value = false
            }
        }
    }

    fun rescanFolder() {
        viewModelScope.launch {
            isScanning.value = true
            errorMessage.value = null
            try {
                repository.rescanCurrentFolder()
            } catch (e: Exception) {
                errorMessage.value = e.localizedMessage ?: "Error al reescanear la carpeta"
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
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return LibraryViewModel(repository) as T
        }
    }
}
