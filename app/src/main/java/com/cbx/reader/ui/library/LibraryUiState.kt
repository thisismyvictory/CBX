package com.cbx.reader.ui.library

import com.cbx.reader.data.archive.ExtractedComicItem
import com.cbx.reader.domain.model.Comic

enum class LibraryTab {
    LIBRARY,
    DIRECTORIES
}

data class LibraryFolder(
    val name: String,
    val fullRelativePath: String,
    val comicCount: Int
)

data class LibraryUiState(
    val rootFolderName: String = "Biblioteca",
    val currentPath: String = "",
    val selectedTab: LibraryTab = LibraryTab.LIBRARY,
    val subfolders: List<LibraryFolder> = emptyList(),
    val allDirectories: List<LibraryFolder> = emptyList(),
    val comics: List<Comic> = emptyList(),
    val totalComicsCount: Int = 0,
    val hasFolderSelected: Boolean = false,
    val isScanning: Boolean = false,
    val pendingBundleComic: Comic? = null,
    val isExtracting: Boolean = false,
    val extractionProgress: Float = 0f,
    val extractedTempComics: List<ExtractedComicItem>? = null,
    val folderAccessError: String? = null,
    val errorMessage: String? = null
)
