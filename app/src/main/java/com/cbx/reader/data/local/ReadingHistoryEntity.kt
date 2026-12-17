package com.cbx.reader.data.local

import android.net.Uri
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.cbx.reader.domain.model.ReadingHistoryItem

@Entity(tableName = "reading_history")
data class ReadingHistoryEntity(
    @PrimaryKey
    val uri: String,
    val title: String,
    val fileName: String,
    val displayLocation: String,
    val lastReadPage: Int,
    val totalPages: Int,
    val lastAccessedAt: Long
) {
    fun toDomain(): ReadingHistoryItem = ReadingHistoryItem(
        uri = Uri.parse(uri),
        title = title,
        fileName = fileName,
        displayLocation = displayLocation,
        lastReadPage = lastReadPage,
        totalPages = totalPages,
        lastAccessedAt = lastAccessedAt
    )
}
