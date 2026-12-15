package com.msy.sylph.core.database

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        BookEntity::class, ProgressEntity::class, HistoryEntity::class, ChapterProgressEntity::class,
        CategoryEntity::class, BookCategoryEntity::class, TimeSpentEntity::class, BookmarkEntity::class,
    ],
    version = 6,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2), // + chapter_progress
        AutoMigration(from = 2, to = 3), // + categories, custom covers, time spent
        AutoMigration(from = 3, to = 4), // + bookmarks
        AutoMigration(from = 4, to = 5), // + status and dates for the library's filters and sorting
        AutoMigration(from = 5, to = 6), // + kind: novels, comics, audiobooks, videos
    ],
)
abstract class SylphDatabase : RoomDatabase() {
    abstract fun books(): BookDao
    abstract fun progress(): ProgressDao
    abstract fun history(): HistoryDao
    abstract fun chapterProgress(): ChapterProgressDao
    abstract fun categories(): CategoryDao
    abstract fun timeSpent(): TimeSpentDao
    abstract fun bookmarks(): BookmarkDao

    companion object {
        fun create(context: Context): SylphDatabase =
            Room.databaseBuilder(context.applicationContext, SylphDatabase::class.java, "sylph.db").build()
    }
}
