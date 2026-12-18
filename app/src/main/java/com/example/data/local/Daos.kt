package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TimetableDao {
    @Query("SELECT * FROM daily_timetables WHERE dateIso = :dateIso LIMIT 1")
    fun observeByDate(dateIso: String): Flow<DailyTimetableEntity?>

    @Query("SELECT * FROM daily_timetables WHERE dateIso = :dateIso LIMIT 1")
    suspend fun getByDate(dateIso: String): DailyTimetableEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DailyTimetableEntity)

    @Query("DELETE FROM daily_timetables")
    suspend fun clearAll()
}

@Dao
interface PrayerCompletionDao {
    @Query("SELECT * FROM prayer_completions WHERE dateIso = :dateIso")
    fun observeByDate(dateIso: String): Flow<List<PrayerCompletionEntity>>

    @Query("SELECT * FROM prayer_completions WHERE dateIso BETWEEN :startIso AND :endIso")
    fun observeRange(startIso: String, endIso: String): Flow<List<PrayerCompletionEntity>>

    @Query("SELECT * FROM prayer_completions")
    fun observeAll(): Flow<List<PrayerCompletionEntity>>

    @Query("SELECT * FROM prayer_completions ORDER BY dateIso DESC, prayerName ASC")
    suspend fun getAllSnapshot(): List<PrayerCompletionEntity>

    @Query("SELECT * FROM prayer_completions WHERE dateIso = :dateIso AND prayerName = :prayerName LIMIT 1")
    suspend fun getOne(dateIso: String, prayerName: String): PrayerCompletionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PrayerCompletionEntity)
}

@Dao
interface QadaDao {
    @Query("SELECT * FROM qada_entries WHERE isCompleted = 0 ORDER BY missedDateIso DESC, createdAtMillis DESC")
    fun observePending(): Flow<List<QadaEntryEntity>>

    @Query("SELECT * FROM qada_entries ORDER BY missedDateIso DESC, createdAtMillis DESC")
    suspend fun getAllEntriesSnapshot(): List<QadaEntryEntity>

    @Query("SELECT * FROM qada_activity_logs ORDER BY actionAtMillis DESC")
    fun observeLogs(): Flow<List<QadaActivityLogEntity>>

    @Query("SELECT * FROM qada_activity_logs ORDER BY actionAtMillis DESC")
    suspend fun getAllLogsSnapshot(): List<QadaActivityLogEntity>

    @Query("SELECT * FROM qada_entries WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): QadaEntryEntity?

    @Query("SELECT * FROM qada_entries WHERE isCompleted = 0 AND prayerName = :prayerName ORDER BY createdAtMillis DESC LIMIT 1")
    suspend fun getLatestPendingForPrayer(prayerName: String): QadaEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntry(entry: QadaEntryEntity): Long

    @Update
    suspend fun updateEntry(entry: QadaEntryEntity)

    @Query("DELETE FROM qada_entries WHERE id = :id")
    suspend fun deleteEntryById(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: QadaActivityLogEntity)

    @Query("UPDATE qada_activity_logs SET prayerName = :prayerName, missedDateIso = :missedDateIso, reason = :reason WHERE qadaEntryId = :qadaEntryId AND action = 'ADDED'")
    suspend fun updateAddedLogForEntry(
        qadaEntryId: Long,
        prayerName: String,
        missedDateIso: String,
        reason: String?
    )

    @Query("DELETE FROM qada_activity_logs WHERE qadaEntryId = :qadaEntryId AND action = 'ADDED'")
    suspend fun deleteAddedLogForEntry(qadaEntryId: Long)
}
