package com.cbx.reader.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ComicEntity::class, ReadingHistoryEntity::class],
    version = 3,
    exportSchema = false
)
abstract class CbxDatabase : RoomDatabase() {
    abstract fun comicDao(): ComicDao
    abstract fun readingHistoryDao(): ReadingHistoryDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE comics ADD COLUMN isBundle INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS reading_history (
                        uri TEXT NOT NULL PRIMARY KEY,
                        title TEXT NOT NULL,
                        fileName TEXT NOT NULL,
                        displayLocation TEXT NOT NULL,
                        lastReadPage INTEGER NOT NULL,
                        totalPages INTEGER NOT NULL,
                        lastAccessedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE comics ADD COLUMN relativePath TEXT NOT NULL DEFAULT ''")
            }
        }

        fun create(context: Context): CbxDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                CbxDatabase::class.java,
                "cbx_database"
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()
    }
}
