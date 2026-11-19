package com.msy.sylph.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [BookEntity::class, ProgressEntity::class, HistoryEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class SylphDatabase : RoomDatabase() {
    abstract fun books(): BookDao
    abstract fun progress(): ProgressDao
    abstract fun history(): HistoryDao

    companion object {
        fun create(context: Context): SylphDatabase =
            Room.databaseBuilder(context.applicationContext, SylphDatabase::class.java, "sylph.db").build()
    }
}
