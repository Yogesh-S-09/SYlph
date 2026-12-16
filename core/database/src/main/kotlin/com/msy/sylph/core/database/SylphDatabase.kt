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
        UpdateEntity::class,
    ],
    version = 8,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2), // + chapter_progress
        AutoMigration(from = 2, to = 3), // + categories, custom covers, time spent
        AutoMigration(from = 3, to = 4), // + bookmarks
        AutoMigration(from = 4, to = 5), // + status and dates for the library's filters and sorting
        AutoMigration(from = 5, to = 6), // + kind: novels, comics, audiobooks, videos
        AutoMigration(from = 6, to = 7), // + updates: chapters found by checks for new chapters
        AutoMigration(from = 7, to = 8), // + books.inLibrary: series read without adding them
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
    abstract fun updates(): UpdateDao

    companion object {
        /** A library's database: `sylph.db` (novels), `sylph-comics.db` or `sylph-anime.db`. */
        fun create(context: Context, name: String = "sylph.db"): SylphDatabase =
            Room.databaseBuilder(context.applicationContext, SylphDatabase::class.java, name).build()
    }
}
