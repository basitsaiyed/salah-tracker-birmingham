package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "daily_timetables")
data class DailyTimetableEntity(
    @PrimaryKey val dateIso: String,
    val fajrStart: String,
    val fajrJamaat: String,
    val sunrise: String,
    val dhuhrStart: String,
    val dhuhrJamaat: String,
    val asrStart: String,
    val asrJamaat: String,
    val maghribStart: String,
    val maghribJamaat: String,
    val ishaStart: String,
    val ishaJamaat: String,
    val hijriDate: String,
    val sourceLabel: String,
    val fetchedAtMillis: Long
)

@Entity(
    tableName = "prayer_completions",
    primaryKeys = ["dateIso", "prayerName"]
)
data class PrayerCompletionEntity(
    val dateIso: String,
    val prayerName: String,
    val isPrayed: Boolean,
    val isJamaat: Boolean,
    val updatedAtMillis: Long
)

@Entity(tableName = "qada_entries")
data class QadaEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val prayerName: String,
    val missedDateIso: String,
    val reason: String?,
    val isCompleted: Boolean = false,
    val createdAtMillis: Long,
    val completedAtMillis: Long? = null
)

@Entity(tableName = "qada_activity_logs")
data class QadaActivityLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val qadaEntryId: Long?,
    val prayerName: String,
    val missedDateIso: String,
    val reason: String?,
    val action: String, // "ADDED" or "PRAYED"
    val actionAtMillis: Long
)
