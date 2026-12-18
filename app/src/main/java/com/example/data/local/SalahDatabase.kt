package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        DailyTimetableEntity::class,
        PrayerCompletionEntity::class,
        QadaEntryEntity::class,
        QadaActivityLogEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class SalahDatabase : RoomDatabase() {
    abstract fun timetableDao(): TimetableDao
    abstract fun prayerCompletionDao(): PrayerCompletionDao
    abstract fun qadaDao(): QadaDao

    companion object {
        @Volatile
        private var INSTANCE: SalahDatabase? = null

        fun getInstance(context: Context): SalahDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SalahDatabase::class.java,
                    "salah_tracker.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
