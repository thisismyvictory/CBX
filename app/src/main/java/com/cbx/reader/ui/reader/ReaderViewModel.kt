package com.cbx.reader.ui.reader

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.cbx.reader.data.archive.ComicArchiveReaderFactory
import com.cbx.reader.data.archive.CorruptArchiveException
import com.cbx.reader.data.archive.EncryptedArchiveException
import com.cbx.reader.data.archive.UnsupportedRar5Exception
import com.cbx.reader.data.repository.ComicRepository
import com.cbx.reader.domain.model.ReadingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ReaderViewModel(
    private val comicUri: Uri,
    private val repository: ComicRepository,
    private val readerFactory: ComicArchiveReaderFactory,
    private val onReaderClosed: () -> Unit = {},
    private val onPrefetchPages: (Uri, String, List<Int>, ReadingMode) -> Unit = { _, _, _, _ -> }
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        ReaderUiState(comicUri = comicUri)
    )
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()
    private var prefetchJob: Job? = null

    init {
        loadComic()
        observeReadingMode()
        observeReaderBrightness()
    }

    private fun observeReadingMode() {
        viewModelScope.launch {
            repository.readingMode.collect { mode ->
                _uiState.update { it.copy(readingMode = mode) }
            }
        }
    }

    private fun observeReaderBrightness() {
        viewModelScope.launch {
            repository.readerBrightness.collect { brightness ->
                _uiState.update { it.copy(readerBrightness = brightness) }
            }
        }
    }

    private fun loadComic() {
        viewModelScope.launch {
            val openStartMs = System.currentTimeMillis()
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val savedComic = repository.observeComic(comicUri).firstOrNull()
                val historyItem = if (savedComic == null) {
                    repository.history.firstOrNull()?.firstOrNull { it.uri == comicUri }
                } else {
                    null
                }
                val rawName = savedComic?.fileName
                    ?: historyItem?.fileName
                    ?: comicUri.lastPathSegment
                    ?: "Cómic"
                val title = savedComic?.title
                    ?: historyItem?.title
                    ?: rawName.substringBeforeLast('.').ifBlank { rawName }
                val fileName = savedComic?.fileName ?: historyItem?.fileName ?: rawName

                var totalPages = savedComic?.totalPages ?: historyItem?.totalPages ?: 0
                if (totalPages <= 0) {
                    totalPages = withContext(Dispatchers.IO) {
                        readerFactory.getOrCreateCached(comicUri, fileName.ifBlank { null })?.getPageCount() ?: 0
                    }
                    if (totalPages > 0) {
                        repository.updateTotalPages(comicUri, totalPages)
                    }
                }

                if (totalPages <= 0) {
                    Log.e("CBX_READER", "No se pudieron leer páginas (totalPages=$totalPages) para $comicUri (fileName=$fileName)")
                    _uiState.update {
                        it.copy(
                            title = title,
                            fileName = fileName,
                            isLoading = false,
                            errorMessage = "No se pudieron leer las páginas de este archivo."
                        )
                    }
                    return@launch
                }

                val savedPage = savedComic?.lastReadPage ?: historyItem?.lastReadPage ?: 0
                val initialPage = savedPage.coerceIn(0, totalPages - 1)
                repository.recordHistoryAccess(
                    uri = comicUri,
                    title = title,
                    fileName = fileName,
                    lastReadPage = initialPage,
                    totalPages = totalPages
                )
                _uiState.update {
                    it.copy(
                        title = title,
                        fileName = fileName,
                        totalPages = totalPages,
                        currentPage = initialPage,
                        isLoading = false
                    )
                }
                Log.d(
                    "CBX_READER",
                    "Comic abierto ($fileName, $totalPages págs., inicio=$initialPage) en ${System.currentTimeMillis() - openStartMs}ms"
                )
                schedulePrefetch(initialPage)
            } catch (e: UnsupportedRar5Exception) {
                Log.e("CBX_READER", "Error abriendo $comicUri (RAR5 no soportado)", e)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Formato RAR5 no compatible."
                    )
                }
            } catch (e: EncryptedArchiveException) {
                Log.e("CBX_READER", "Error abriendo $comicUri (archivo encriptado)", e)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "El archivo está protegido con contraseña."
                    )
                }
            } catch (e: CorruptArchiveException) {
                Log.e("CBX_READER", "Error abriendo $comicUri (archivo dañado)", e)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "El archivo está dañado o no es válido."
                    )
                }
            } catch (e: Exception) {
                Log.e("CBX_READER", "Error abriendo $comicUri", e)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.localizedMessage ?: "Error al abrir el cómic"
                    )
                }
            }
        }
    }

    fun retry() {
        loadComic()
    }

    fun onPageChanged(page: Int) {
        val total = _uiState.value.totalPages
        if (total <= 0) return
        val clamped = page.coerceIn(0, total - 1)
        if (_uiState.value.currentPage == clamped) return

        _uiState.update { it.copy(currentPage = clamped) }
        schedulePrefetch(clamped)
        viewModelScope.launch {
            repository.updateReadingProgress(comicUri, clamped)
        }
    }

    private fun schedulePrefetch(currentPage: Int) {
        val state = _uiState.value
        val total = state.totalPages
        if (total <= 1) return

        val targets = listOf(currentPage + 1, currentPage + 2, currentPage - 1)
            .filter { it in 0 until total }
            .distinct()
        if (targets.isEmpty()) return

        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch(Dispatchers.IO) {
            onPrefetchPages(comicUri, state.fileName, targets, state.readingMode)
        }
    }

    fun toggleHud() {
        _uiState.update {
            val nextVisible = !it.isHudVisible
            it.copy(
                isHudVisible = nextVisible,
                isBrightnessPanelVisible = if (nextVisible) it.isBrightnessPanelVisible else false
            )
        }
    }

    fun toggleReadingMode() {
        val next = when (_uiState.value.readingMode) {
            ReadingMode.HORIZONTAL -> ReadingMode.WEBTOON
            ReadingMode.WEBTOON -> ReadingMode.HORIZONTAL
        }
        viewModelScope.launch {
            repository.setReadingMode(next)
        }
    }

    /** Toggles only between locked portrait and locked landscape (no auto-rotation). */
    fun toggleOrientation() {
        _uiState.update { state ->
            val next = when (state.orientationMode) {
                ReaderOrientationMode.PORTRAIT -> ReaderOrientationMode.LANDSCAPE
                ReaderOrientationMode.LANDSCAPE -> ReaderOrientationMode.PORTRAIT
            }
            state.copy(orientationMode = next)
        }
    }

    fun toggleBrightnessPanel() {
        _uiState.update { state ->
            state.copy(isBrightnessPanelVisible = !state.isBrightnessPanelVisible)
        }
    }

    fun dismissBrightnessPanel() {
        _uiState.update { it.copy(isBrightnessPanelVisible = false) }
    }

    fun previewReaderBrightness(brightness: Float) {
        val sanitized = if (brightness < 0f) -1f else brightness.coerceIn(0.05f, 1.0f)
        _uiState.update { it.copy(readerBrightness = sanitized) }
    }

    fun setReaderBrightness(brightness: Float) {
        val sanitized = if (brightness < 0f) -1f else brightness.coerceIn(0.05f, 1.0f)
        _uiState.update { it.copy(readerBrightness = sanitized) }
        viewModelScope.launch {
            repository.setReaderBrightness(sanitized)
        }
    }

    override fun onCleared() {
        prefetchJob?.cancel()
        super.onCleared()
        onReaderClosed()
    }

    class Factory(
        private val comicUri: Uri,
        private val repository: ComicRepository,
        private val readerFactory: ComicArchiveReaderFactory,
        private val onReaderClosed: () -> Unit = {},
        private val onPrefetchPages: (Uri, String, List<Int>, ReadingMode) -> Unit = { _, _, _, _ -> }
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ReaderViewModel(
                comicUri = comicUri,
                repository = repository,
                readerFactory = readerFactory,
                onReaderClosed = onReaderClosed,
                onPrefetchPages = onPrefetchPages
            ) as T
        }
    }
}
