package com.cbx.reader.ui.reader

import android.net.Uri
import com.cbx.reader.domain.model.ReadingMode

enum class ReaderOrientationMode {
    AUTO,
    PORTRAIT,
    LANDSCAPE
}

data class ReaderUiState(
    val comicUri: Uri? = null,
    val title: String = "",
    val fileName: String = "",
    val totalPages: Int = 0,
    val currentPage: Int = 0,
    val readingMode: ReadingMode = ReadingMode.HORIZONTAL,
    val orientationMode: ReaderOrientationMode = ReaderOrientationMode.AUTO,
    val readerBrightness: Float = -1f,
    val isBrightnessPanelVisible: Boolean = false,
    val isHudVisible: Boolean = false,
    val isLoading: Boolean = true,
    val errorMessage: String? = null
)
