package com.cbx.reader.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ComicDao {
    @Query("SELECT * FROM comics ORDER BY title COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<ComicEntity>>

    @Query("SELECT * FROM comics WHERE uri = :uri LIMIT 1")
    fun observeByUri(uri: String): Flow<ComicEntity?>

    @Query("SELECT * FROM comics WHERE uri = :uri LIMIT 1")
    suspend fun getByUri(uri: String): ComicEntity?

    @Query("SELECT * FROM comics")
    suspend fun getAllOnce(): List<ComicEntity>

    @Upsert
    suspend fun upsertAll(comics: List<ComicEntity>)

    @Query("UPDATE comics SET lastReadPage = :page, lastReadTimestamp = :timestamp WHERE uri = :uri")
    suspend fun updateProgress(uri: String, page: Int, timestamp: Long)

    @Query("UPDATE comics SET totalPages = :totalPages WHERE uri = :uri")
    suspend fun updateTotalPages(uri: String, totalPages: Int)

    @Query("DELETE FROM comics WHERE uri NOT IN (:activeUris)")
    suspend fun deleteNotIn(activeUris: List<String>)

    @Query("DELETE FROM comics WHERE uri IN (:uris)")
    suspend fun deleteByUris(uris: List<String>)

    @Query("DELETE FROM comics")
    suspend fun deleteAll()
}
