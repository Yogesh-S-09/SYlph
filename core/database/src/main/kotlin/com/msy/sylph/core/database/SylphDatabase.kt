package com.msy.sylph.core.database

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [BookEntity::class, ProgressEntity::class, HistoryEntity::class, ChapterProgressEntity::class],
    version = 2,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2)], // + chapter_progress
)
abstract class SylphDatabase : RoomDatabase() {
    abstract fun books(): BookDao
    abstract fun progress(): ProgressDao
    abstract fun history(): HistoryDao
    abstract fun chapterProgress(): ChapterProgressDao

    companion object {
        fun create(context: Context): SylphDatabase =
            Room.databaseBuilder(context.applicationContext, SylphDatabase::class.java, "sylph.db").build()
    }
}
