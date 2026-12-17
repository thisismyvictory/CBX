package com.cbx.reader.domain.model

import android.net.Uri

data class ReadingHistoryItem(
    val uri: Uri,
    val title: String,
    val fileName: String,
    val displayLocation: String,
    val lastReadPage: Int,
    val totalPages: Int,
    val lastAccessedAt: Long
) {
    val progress: Float
        get() = if (totalPages > 0) {
            ((lastReadPage + 1).coerceAtMost(totalPages)).toFloat() / totalPages.toFloat()
        } else {
            0f
        }
}
