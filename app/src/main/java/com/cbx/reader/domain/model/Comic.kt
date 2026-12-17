package com.cbx.reader.domain.model

import android.net.Uri

data class Comic(
    val uri: Uri,
    val title: String,
    val fileName: String,
    val folderUri: String,
    val relativePath: String = "",
    val totalPages: Int,
    val lastReadPage: Int,
    val lastReadTimestamp: Long,
    val isBundle: Boolean = false
) {
    val progress: Float
        get() = if (totalPages > 0) {
            ((lastReadPage + 1).coerceAtMost(totalPages)).toFloat() / totalPages.toFloat()
        } else {
            0f
        }
}
