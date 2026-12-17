package com.cbx.reader.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ReadingHistoryDao {
    @Query("SELECT * FROM reading_history ORDER BY lastAccessedAt DESC")
    fun observeAll(): Flow<List<ReadingHistoryEntity>>

    @Upsert
    suspend fun upsert(entry: ReadingHistoryEntity)

    @Query("UPDATE reading_history SET lastReadPage = :page, lastAccessedAt = :timestamp WHERE uri = :uri")
    suspend fun updateProgress(uri: String, page: Int, timestamp: Long)

    @Query("DELETE FROM reading_history WHERE uri = :uri")
    suspend fun deleteByUri(uri: String)

    @Query("DELETE FROM reading_history")
    suspend fun clearAll()
}
