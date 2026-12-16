package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class RoomConverters {
    @TypeConverter
    fun fromChangeType(value: ChangeType): String = value.name

    @TypeConverter
    fun toChangeType(value: String): ChangeType =
        runCatching { ChangeType.valueOf(value) }.getOrDefault(ChangeType.MODIFIED_FLAG)
}

@Database(
    entities = [LessonSnapshotEntity::class, ScheduleChangeEntity::class],
    version = 1,
    exportSchema = false
)
@TypeConverters(RoomConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun timetableDao(): TimetableDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "edalerte_database"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
