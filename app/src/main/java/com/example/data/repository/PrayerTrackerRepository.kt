package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.local.PrayerCompletionDao
import com.example.data.local.PrayerCompletionEntity
import com.example.data.local.QadaActivityLogEntity
import com.example.data.local.QadaDao
import com.example.data.local.QadaEntryEntity
import com.example.data.local.SalahDatabase
import com.example.domain.model.PrayerType
import kotlinx.coroutines.flow.Flow

class PrayerTrackerRepository(
    private val database: SalahDatabase,
    private val completionDao: PrayerCompletionDao,
    private val qadaDao: QadaDao
) {

    fun observeCompletionsForDate(dateIso: String): Flow<List<PrayerCompletionEntity>> =
        completionDao.observeByDate(dateIso)

    fun observeCompletionsRange(startIso: String, endIso: String): Flow<List<PrayerCompletionEntity>> =
        completionDao.observeRange(startIso, endIso)

    fun observeAllCompletions(): Flow<List<PrayerCompletionEntity>> =
        completionDao.observeAll()

    fun observePendingQada(): Flow<List<QadaEntryEntity>> =
        qadaDao.observePending()

    fun observeQadaLogs(): Flow<List<QadaActivityLogEntity>> =
        qadaDao.observeLogs()

    suspend fun isPrayerCompleted(dateIso: String, prayerName: String): Boolean =
        completionDao.getOne(dateIso, prayerName)?.isPrayed == true

    suspend fun getExportSnapshot(): ExportSnapshot = ExportSnapshot(
        completions = completionDao.getAllSnapshot(),
        qadaEntries = qadaDao.getAllEntriesSnapshot(),
        qadaLogs = qadaDao.getAllLogsSnapshot()
    )

    data class ExportSnapshot(
        val completions: List<PrayerCompletionEntity>,
        val qadaEntries: List<QadaEntryEntity>,
        val qadaLogs: List<QadaActivityLogEntity>
    )

    data class RestoreSummary(
        val completionsRestored: Int,
        val qadaEntriesRestored: Int,
        val qadaLogsRestored: Int
    )

    suspend fun restoreBackup(backup: com.example.data.export.DataExporter.ParsedJsonBackup): RestoreSummary {
        var completionsCount = 0
        var entriesCount = 0
        var logsCount = 0

        database.withTransaction {
            backup.completions.forEach { incoming ->
                val existing = completionDao.getOne(incoming.dateIso, incoming.prayerName)
                if (existing == null || incoming.updatedAtMillis >= existing.updatedAtMillis) {
                    completionDao.upsert(incoming)
                    completionsCount += 1
                }
            }

            val existingEntries = qadaDao.getAllEntriesSnapshot()
            val entryKeyToLocalId = existingEntries.associate {
                Triple(it.prayerName, it.missedDateIso, it.createdAtMillis) to it.id
            }.toMutableMap()
            val oldIdToNewId = mutableMapOf<Long, Long>()

            backup.qadaEntries.forEach { incoming ->
                val key = Triple(incoming.prayerName, incoming.missedDateIso, incoming.createdAtMillis)
                val existingId = entryKeyToLocalId[key]
                if (existingId != null) {
                    if (incoming.id > 0L) oldIdToNewId[incoming.id] = existingId
                } else {
                    val insertedId = qadaDao.insertEntry(incoming.copy(id = 0L))
                    entryKeyToLocalId[key] = insertedId
                    if (incoming.id > 0L) oldIdToNewId[incoming.id] = insertedId
                    entriesCount += 1
                }
            }

            val existingLogs = qadaDao.getAllLogsSnapshot().map { log ->
                "${log.prayerName}|${log.missedDateIso}|${log.action}|${log.actionAtMillis}"
            }.toMutableSet()

            backup.qadaLogs.forEach { incoming ->
                val logKey = "${incoming.prayerName}|${incoming.missedDateIso}|${incoming.action}|${incoming.actionAtMillis}"
                if (existingLogs.add(logKey)) {
                    val mappedEntryId = incoming.qadaEntryId?.let { oldIdToNewId[it] ?: it }
                    qadaDao.insertLog(incoming.copy(id = 0L, qadaEntryId = mappedEntryId))
                    logsCount += 1
                }
            }
        }

        return RestoreSummary(
            completionsRestored = completionsCount,
            qadaEntriesRestored = entriesCount,
            qadaLogsRestored = logsCount
        )
    }

    suspend fun togglePrayed(dateIso: String, prayer: PrayerType) {
        val existing = completionDao.getOne(dateIso, prayer.name)
        val newPrayed = !(existing?.isPrayed ?: false)
        val newJamaat = if (newPrayed) (existing?.isJamaat ?: false) else false
        completionDao.upsert(
            PrayerCompletionEntity(
                dateIso = dateIso,
                prayerName = prayer.name,
                isPrayed = newPrayed,
                isJamaat = newJamaat,
                updatedAtMillis = System.currentTimeMillis()
            )
        )
    }

    suspend fun toggleJamaat(dateIso: String, prayer: PrayerType) {
        val existing = completionDao.getOne(dateIso, prayer.name)
        val currentlyJamaat = existing?.isJamaat ?: false
        val newJamaat = !currentlyJamaat
        // Marking Jama'at automatically marks the prayer as Prayed; toggling Jama'at off retains Prayed
        val newPrayed = if (newJamaat) true else (existing?.isPrayed ?: true)
        completionDao.upsert(
            PrayerCompletionEntity(
                dateIso = dateIso,
                prayerName = prayer.name,
                isPrayed = newPrayed,
                isJamaat = newJamaat,
                updatedAtMillis = System.currentTimeMillis()
            )
        )
    }

    suspend fun recordMissedQada(prayer: PrayerType, missedDateIso: String, reason: String?) {
        val cleanReason = reason?.trim()?.takeIf { it.isNotEmpty() }
        val now = System.currentTimeMillis()
        database.withTransaction {
            val entryId = qadaDao.insertEntry(
                QadaEntryEntity(
                    prayerName = prayer.name,
                    missedDateIso = missedDateIso,
                    reason = cleanReason,
                    isCompleted = false,
                    createdAtMillis = now
                )
            )
            qadaDao.insertLog(
                QadaActivityLogEntity(
                    qadaEntryId = entryId,
                    prayerName = prayer.name,
                    missedDateIso = missedDateIso,
                    reason = cleanReason,
                    action = "ADDED",
                    actionAtMillis = now
                )
            )
        }
    }

    suspend fun editMissedQada(
        entryId: Long,
        prayer: PrayerType,
        missedDateIso: String,
        reason: String?
    ) {
        val cleanReason = reason?.trim()?.takeIf { it.isNotEmpty() }
        database.withTransaction {
            val existing = qadaDao.getById(entryId) ?: return@withTransaction
            qadaDao.updateEntry(
                existing.copy(
                    prayerName = prayer.name,
                    missedDateIso = missedDateIso,
                    reason = cleanReason
                )
            )
            qadaDao.updateAddedLogForEntry(
                qadaEntryId = entryId,
                prayerName = prayer.name,
                missedDateIso = missedDateIso,
                reason = cleanReason
            )
        }
    }

    suspend fun deleteMissedQada(entryId: Long) {
        database.withTransaction {
            qadaDao.deleteAddedLogForEntry(entryId)
            qadaDao.deleteEntryById(entryId)
        }
    }

    suspend fun completeQadaEntry(entryId: Long) {
        val now = System.currentTimeMillis()
        database.withTransaction {
            val existing = qadaDao.getById(entryId) ?: return@withTransaction
            if (existing.isCompleted) return@withTransaction
            qadaDao.updateEntry(
                existing.copy(
                    isCompleted = true,
                    completedAtMillis = now
                )
            )
            qadaDao.insertLog(
                QadaActivityLogEntity(
                    qadaEntryId = existing.id,
                    prayerName = existing.prayerName,
                    missedDateIso = existing.missedDateIso,
                    reason = existing.reason,
                    action = "PRAYED",
                    actionAtMillis = now
                )
            )
        }
    }

    suspend fun incrementQuickTally(prayer: PrayerType, todayIso: String) {
        recordMissedQada(prayer = prayer, missedDateIso = todayIso, reason = null)
    }

    suspend fun decrementQuickTally(prayer: PrayerType) {
        val pending = qadaDao.getLatestPendingForPrayer(prayer.name) ?: return
        completeQadaEntry(pending.id)
    }
}
