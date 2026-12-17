package com.cbx.reader.data.local

import android.net.Uri
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.cbx.reader.domain.model.Comic

@Entity(tableName = "comics")
data class ComicEntity(
    @PrimaryKey
    val uri: String,
    val title: String,
    val fileName: String,
    val folderUri: String,
    val relativePath: String = "",
    val totalPages: Int,
    val lastReadPage: Int = 0,
    val lastReadTimestamp: Long = 0L,
    val isBundle: Boolean = false
) {
    fun toDomain(): Comic = Comic(
        uri = Uri.parse(uri),
        title = title,
        fileName = fileName,
        folderUri = folderUri,
        relativePath = relativePath,
        totalPages = totalPages,
        lastReadPage = lastReadPage,
        lastReadTimestamp = lastReadTimestamp,
        isBundle = isBundle
    )
}
