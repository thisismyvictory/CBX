package com.cbx.reader.ui.reader

import android.net.Uri
import com.cbx.reader.domain.model.ReadingMode

data class ReaderUiState(
    val comicUri: Uri? = null,
    val title: String = "",
    val fileName: String = "",
    val totalPages: Int = 0,
    val currentPage: Int = 0,
    val readingMode: ReadingMode = ReadingMode.HORIZONTAL,
    val isHudVisible: Boolean = false,
    val isLoading: Boolean = true,
    val errorMessage: String? = null
)
