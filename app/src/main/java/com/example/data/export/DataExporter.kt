package com.example.data.export

import com.example.data.local.PrayerCompletionEntity
import com.example.data.local.QadaActivityLogEntity
import com.example.data.local.QadaEntryEntity
import com.example.domain.model.PrayerType
import com.example.domain.model.TimetableSourceMode
import com.example.domain.model.UserPreferences
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@JsonClass(generateAdapter = true)
data class JsonBackupRootDto(
    val app: String? = null,
    val schemaVersion: Int? = null,
    val exportedAtUtc: String? = null,
    val preferences: JsonBackupPrefsDto? = null,
    val prayerCompletions: List<JsonBackupCompletionDto>? = null,
    val qadaEntries: List<JsonBackupQadaEntryDto>? = null,
    val qadaActivityLogs: List<JsonBackupQadaLogDto>? = null
)

@JsonClass(generateAdapter = true)
data class JsonBackupPrefsDto(
    val isDarkMode: Boolean = false,
    val use24HourFormat: Boolean = false,
    val useBirminghamClock: Boolean = true,
    val timetableSourceMode: String = TimetableSourceMode.MOSQUE_WITH_FALLBACK.name,
    val notifyPrayerStart: Boolean = true,
    val notifyEndingSoon: Boolean = true,
    val dailySyncMinutes: Int = 5 * 60
)

@JsonClass(generateAdapter = true)
data class JsonBackupCompletionDto(
    val dateIso: String = "",
    val prayerName: String = "",
    val isPrayed: Boolean = false,
    val isJamaat: Boolean = false,
    val updatedAtMillis: Long = 0L
)

@JsonClass(generateAdapter = true)
data class JsonBackupQadaEntryDto(
    val id: Long = 0L,
    val prayerName: String = "",
    val missedDateIso: String = "",
    val reason: String? = null,
    val isCompleted: Boolean = false,
    val createdAtMillis: Long = 0L,
    val completedAtMillis: Long? = null
)

@JsonClass(generateAdapter = true)
data class JsonBackupQadaLogDto(
    val id: Long = 0L,
    val qadaEntryId: Long? = null,
    val prayerName: String = "",
    val missedDateIso: String = "",
    val reason: String? = null,
    val action: String = "",
    val actionAtMillis: Long = 0L
)

object DataExporter {

    private val moshi: Moshi by lazy {
        Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
    }

    private val backupAdapter by lazy {
        moshi.adapter(JsonBackupRootDto::class.java).serializeNulls().indent("  ")
    }

    fun buildJsonBackup(
        preferences: UserPreferences,
        completions: List<PrayerCompletionEntity>,
        qadaEntries: List<QadaEntryEntity>,
        qadaLogs: List<QadaActivityLogEntity>,
        exportedAtMillis: Long = System.currentTimeMillis()
    ): String {
        val dto = JsonBackupRootDto(
            app = "Salah Tracker",
            schemaVersion = 1,
            exportedAtUtc = formatIsoUtc(exportedAtMillis),
            preferences = JsonBackupPrefsDto(
                isDarkMode = preferences.isDarkMode,
                use24HourFormat = preferences.use24HourFormat,
                useBirminghamClock = preferences.useBirminghamClock,
                timetableSourceMode = preferences.timetableSourceMode.name,
                notifyPrayerStart = preferences.notifyPrayerStart,
                notifyEndingSoon = preferences.notifyEndingSoon,
                dailySyncMinutes = preferences.dailySyncMinutes
            ),
            prayerCompletions = completions.map { item ->
                JsonBackupCompletionDto(
                    dateIso = item.dateIso,
                    prayerName = item.prayerName,
                    isPrayed = item.isPrayed,
                    isJamaat = item.isJamaat,
                    updatedAtMillis = item.updatedAtMillis
                )
            },
            qadaEntries = qadaEntries.map { entry ->
                JsonBackupQadaEntryDto(
                    id = entry.id,
                    prayerName = entry.prayerName,
                    missedDateIso = entry.missedDateIso,
                    reason = entry.reason,
                    isCompleted = entry.isCompleted,
                    createdAtMillis = entry.createdAtMillis,
                    completedAtMillis = entry.completedAtMillis
                )
            },
            qadaActivityLogs = qadaLogs.map { log ->
                JsonBackupQadaLogDto(
                    id = log.id,
                    qadaEntryId = log.qadaEntryId,
                    prayerName = log.prayerName,
                    missedDateIso = log.missedDateIso,
                    reason = log.reason,
                    action = log.action,
                    actionAtMillis = log.actionAtMillis
                )
            }
        )
        return backupAdapter.toJson(dto)
    }

    data class ParsedJsonBackup(
        val preferences: UserPreferences?,
        val completions: List<PrayerCompletionEntity>,
        val qadaEntries: List<QadaEntryEntity>,
        val qadaLogs: List<QadaActivityLogEntity>
    )

    fun parseJsonBackup(rawJson: String): ParsedJsonBackup {
        val root = backupAdapter.fromJson(rawJson.trimStart('\uFEFF').trim())
            ?: throw IllegalArgumentException("This file is not a valid Salah Tracker JSON backup.")

        val hasRecognizedKeys = root.prayerCompletions != null ||
            root.qadaEntries != null ||
            root.qadaActivityLogs != null ||
            root.preferences != null
        require(hasRecognizedKeys) { "This file is not a valid Salah Tracker JSON backup." }

        val preferences = root.preferences?.let { p ->
            val mode = when (p.timetableSourceMode) {
                TimetableSourceMode.ALADHAN_ONLY.name -> TimetableSourceMode.ALADHAN_ONLY
                else -> TimetableSourceMode.MOSQUE_WITH_FALLBACK
            }
            UserPreferences(
                isDarkMode = p.isDarkMode,
                use24HourFormat = p.use24HourFormat,
                useBirminghamClock = p.useBirminghamClock,
                timetableSourceMode = mode,
                notifyPrayerStart = p.notifyPrayerStart,
                notifyEndingSoon = p.notifyEndingSoon,
                dailySyncMinutes = p.dailySyncMinutes.coerceIn(0, 1439)
            )
        }

        val now = System.currentTimeMillis()
        val completions = root.prayerCompletions.orEmpty().mapNotNull { item ->
            val dateIso = item.dateIso.trim()
            val prayerName = item.prayerName.trim().uppercase(Locale.US)
            if (dateIso.isBlank() || PrayerType.fromName(prayerName) == null) return@mapNotNull null
            PrayerCompletionEntity(
                dateIso = dateIso,
                prayerName = prayerName,
                isPrayed = item.isPrayed,
                isJamaat = item.isJamaat,
                updatedAtMillis = if (item.updatedAtMillis > 0L) item.updatedAtMillis else now
            )
        }

        val qadaEntries = root.qadaEntries.orEmpty().mapNotNull { item ->
            val prayerName = item.prayerName.trim().uppercase(Locale.US)
            val missedDateIso = item.missedDateIso.trim()
            if (missedDateIso.isBlank() || PrayerType.fromName(prayerName) == null) return@mapNotNull null
            QadaEntryEntity(
                id = item.id,
                prayerName = prayerName,
                missedDateIso = missedDateIso,
                reason = item.reason?.takeIf { it.isNotBlank() },
                isCompleted = item.isCompleted,
                createdAtMillis = if (item.createdAtMillis > 0L) item.createdAtMillis else now,
                completedAtMillis = item.completedAtMillis
            )
        }

        val qadaLogs = root.qadaActivityLogs.orEmpty().mapNotNull { item ->
            val prayerName = item.prayerName.trim().uppercase(Locale.US)
            val missedDateIso = item.missedDateIso.trim()
            val action = item.action.trim().uppercase(Locale.US)
            if (missedDateIso.isBlank() || PrayerType.fromName(prayerName) == null || action.isBlank()) {
                return@mapNotNull null
            }
            QadaActivityLogEntity(
                id = item.id,
                qadaEntryId = item.qadaEntryId,
                prayerName = prayerName,
                missedDateIso = missedDateIso,
                reason = item.reason?.takeIf { it.isNotBlank() },
                action = action,
                actionAtMillis = if (item.actionAtMillis > 0L) item.actionAtMillis else now
            )
        }

        return ParsedJsonBackup(
            preferences = preferences,
            completions = completions,
            qadaEntries = qadaEntries,
            qadaLogs = qadaLogs
        )
    }

    fun buildCsvReport(
        completions: List<PrayerCompletionEntity>,
        qadaEntries: List<QadaEntryEntity>,
        qadaLogs: List<QadaActivityLogEntity>
    ): String {
        val sb = StringBuilder()
        sb.appendLine("Section,Date,Prayer,StatusOrAction,InJamaat,Reason,TimestampUtc")

        completions.forEach { item ->
            val status = when {
                item.isJamaat -> "Prayed (Jama'at)"
                item.isPrayed -> "Prayed"
                else -> "Not Prayed"
            }
            sb.appendLine(
                listOf(
                    "Daily Salah",
                    item.dateIso,
                    item.prayerName,
                    status,
                    if (item.isJamaat) "Yes" else "No",
                    "",
                    formatIsoUtc(item.updatedAtMillis)
                ).joinToString(",") { escapeCsv(it) }
            )
        }

        qadaEntries.forEach { entry ->
            sb.appendLine(
                listOf(
                    "Qada Ledger",
                    entry.missedDateIso,
                    entry.prayerName,
                    if (entry.isCompleted) "Completed" else "Pending",
                    "",
                    entry.reason.orEmpty(),
                    formatIsoUtc(entry.completedAtMillis ?: entry.createdAtMillis)
                ).joinToString(",") { escapeCsv(it) }
            )
        }

        qadaLogs.forEach { log ->
            sb.appendLine(
                listOf(
                    "Qada Activity Log",
                    log.missedDateIso,
                    log.prayerName,
                    log.action,
                    "",
                    log.reason.orEmpty(),
                    formatIsoUtc(log.actionAtMillis)
                ).joinToString(",") { escapeCsv(it) }
            )
        }

        return sb.toString()
    }

    fun buildTextSummary(
        completions: List<PrayerCompletionEntity>,
        qadaEntries: List<QadaEntryEntity>
    ): String {
        val prayedTotal = completions.count { it.isPrayed }
        val jamaatTotal = completions.count { it.isJamaat }
        val pendingQada = qadaEntries.filter { !it.isCompleted }
        val completedQada = qadaEntries.count { it.isCompleted }

        val breakdownLines = PrayerType.entries.joinToString("\n") { prayer ->
            val count = pendingQada.count { it.prayerName == prayer.name }
            "• ${prayer.displayName}: $count pending"
        }

        return buildString {
            appendLine("Salah Tracker — Personal Summary")
            appendLine("Daily Prayers Logged: $prayedTotal ($jamaatTotal in Jama'at)")
            appendLine("Qada Completed: $completedQada")
            appendLine("Qada Remaining: ${pendingQada.size}")
            append(breakdownLines)
        }
    }

    internal fun escapeCsv(value: String): String {
        val needsQuotes = value.contains(',') || value.contains('"') || value.contains('\n') || value.contains('\r')
        return if (needsQuotes) {
            "\"${value.replace("\"", "\"\"")}\""
        } else {
            value
        }
    }

    private fun formatIsoUtc(millis: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(millis))
    }
}
