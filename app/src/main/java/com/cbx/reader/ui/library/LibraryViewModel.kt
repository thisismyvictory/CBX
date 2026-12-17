package com.cbx.reader.ui.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.cbx.reader.data.archive.ArchiveInspectionResult
import com.cbx.reader.data.archive.ExtractedComicItem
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

    private val isScanning = MutableStateFlow(false)
    private val pendingBundleComic = MutableStateFlow<Comic?>(null)
    private val isExtracting = MutableStateFlow(false)
    private val extractionProgress = MutableStateFlow(0f)
    private val extractedTempComics = MutableStateFlow<List<ExtractedComicItem>?>(null)
    private val errorMessage = MutableStateFlow<String?>(null)

    private data class ExtractionState(
        val pendingBundle: Comic?,
        val extracting: Boolean,
        val progress: Float,
        val extractedItems: List<ExtractedComicItem>?
    )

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
        repository.folderUri,
        isScanning,
        extractionState,
        errorMessage
    ) { comics, folderUri, scanning, extraction, error ->
        LibraryUiState(
            comics = comics,
            hasFolderSelected = !folderUri.isNullOrBlank(),
            isScanning = scanning,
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
