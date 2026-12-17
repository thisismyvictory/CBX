package com.cbx.reader.ui.library

import com.cbx.reader.data.archive.ExtractedComicItem
import com.cbx.reader.domain.model.Comic

data class LibraryUiState(
    val comics: List<Comic> = emptyList(),
    val hasFolderSelected: Boolean = false,
    val isScanning: Boolean = false,
    val pendingBundleComic: Comic? = null,
    val isExtracting: Boolean = false,
    val extractionProgress: Float = 0f,
    val extractedTempComics: List<ExtractedComicItem>? = null,
    val errorMessage: String? = null
)
