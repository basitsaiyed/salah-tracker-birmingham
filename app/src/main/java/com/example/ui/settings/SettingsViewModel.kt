package com.example.ui.settings

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.export.DataExporter
import com.example.data.image.ImageParseOutcome
import com.example.data.image.TimetableImageParser
import com.example.data.local.DailyTimetableEntity
import com.example.data.local.MonthlyImageStatus
import com.example.data.local.MonthlyImageTimetableStore
import com.example.data.local.UserPreferencesRepository
import com.example.data.repository.PrayerTrackerRepository
import com.example.data.repository.TimetableRepository
import com.example.domain.model.PrayerType
import com.example.domain.model.TimetableSourceMode
import com.example.domain.model.UserPreferences
import com.example.notifications.FcmPushManager
import com.example.notifications.FcmPushStatus
import com.example.notifications.PrayerNotificationScheduler
import com.example.notifications.ScheduledPrayerAlert
import com.example.util.PrayerTimeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

data class MonthChoiceOption(
    val monthKey: String,
    val label: String
)

data class SettingsUiState(
    val preferences: UserPreferences = UserPreferences(),
    val qadaBreakdown: Map<PrayerType, Int> = emptyMap(),
    val totalQada: Int = 0,
    val monthlyImageStatus: MonthlyImageStatus = MonthlyImageStatus.None,
    val monthOptions: List<MonthChoiceOption> = emptyList(),
    val selectedUploadMonthKey: String = "",
    val isParsingImage: Boolean = false,
    val imageUploadMessage: String? = null,
    val isExporting: Boolean = false,
    val exportStatusMessage: String? = null,
    val upcomingAlertsPreview: List<ScheduledPrayerAlert> = emptyList(),
    val fcmStatus: FcmPushStatus = FcmPushStatus()
)

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModel(
    private val preferencesRepository: UserPreferencesRepository,
    private val trackerRepository: PrayerTrackerRepository,
    private val timetableRepository: TimetableRepository,
    private val monthlyImageStore: MonthlyImageTimetableStore,
    private val notificationScheduler: PrayerNotificationScheduler,
    private val fcmPushManager: FcmPushManager? = null
) : ViewModel() {

    private val isExportingFlow = MutableStateFlow(false)
    private val exportStatusFlow = MutableStateFlow<String?>(null)
    private val isParsingImageFlow = MutableStateFlow(false)
    private val imageMessageFlow = MutableStateFlow<String?>(null)
    private val selectedUploadMonthKeyFlow = MutableStateFlow(
        PrayerTimeUtils.todayIso(useBirminghamClock = true).take(7)
    )

    private val imageStatusFlow = preferencesRepository.preferencesFlow.flatMapLatest { prefs ->
        val today = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)
        monthlyImageStore.observeStatus(today)
    }

    private val upcomingTimetablesFlow = preferencesRepository.preferencesFlow.flatMapLatest { prefs ->
        val today = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)
        val tomorrow = PrayerTimeUtils.addDaysIso(today, 1)
        combine(
            timetableRepository.observeTimetable(today),
            timetableRepository.observeTimetable(tomorrow)
        ) { t0, t1 -> listOfNotNull(t0, t1) }
    }

    private val fcmStatusFlow = fcmPushManager?.statusFlow ?: MutableStateFlow(FcmPushStatus())

    val uiState: StateFlow<SettingsUiState> = combine(
        preferencesRepository.preferencesFlow,
        trackerRepository.observePendingQada(),
        imageStatusFlow,
        selectedUploadMonthKeyFlow,
        isParsingImageFlow,
        imageMessageFlow,
        isExportingFlow,
        exportStatusFlow,
        upcomingTimetablesFlow,
        fcmStatusFlow
    ) { values ->
        val prefs = values[0] as UserPreferences
        @Suppress("UNCHECKED_CAST")
        val pending = values[1] as List<com.example.data.local.QadaEntryEntity>
        val imageStatus = values[2] as MonthlyImageStatus
        val selectedMonthKey = values[3] as String
        val isParsing = values[4] as Boolean
        val imageMsg = values[5] as String?
        val isExporting = values[6] as Boolean
        val exportStatus = values[7] as String?
        @Suppress("UNCHECKED_CAST")
        val upcomingTimetables = values[8] as List<DailyTimetableEntity>
        val fcmStatus = values[9] as FcmPushStatus

        val breakdown = PrayerType.entries.associateWith { prayer ->
            pending.count { it.prayerName == prayer.name }
        }
        val monthOptions = buildMonthOptions(prefs.useBirminghamClock)
        val effectiveMonthKey = if (monthOptions.any { it.monthKey == selectedMonthKey }) {
            selectedMonthKey
        } else {
            monthOptions.firstOrNull()?.monthKey.orEmpty()
        }
        val alertsPreview = PrayerNotificationScheduler.computeUpcomingAlerts(
            timetables = upcomingTimetables,
            prefs = prefs,
            nowMillis = System.currentTimeMillis()
        ).take(4)

        SettingsUiState(
            preferences = prefs,
            qadaBreakdown = breakdown,
            totalQada = pending.size,
            monthlyImageStatus = imageStatus,
            monthOptions = monthOptions,
            selectedUploadMonthKey = effectiveMonthKey,
            isParsingImage = isParsing,
            imageUploadMessage = imageMsg,
            isExporting = isExporting,
            exportStatusMessage = exportStatus,
            upcomingAlertsPreview = alertsPreview,
            fcmStatus = fcmStatus
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState()
    )

    fun setDarkMode(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setDarkMode(enabled) }
    }

    fun set24HourFormat(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.set24HourFormat(enabled)
            rescheduleAlarms()
        }
    }

    fun setBirminghamClock(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setBirminghamClock(enabled)
            rescheduleAlarms()
        }
    }

    fun setTimetableSourceMode(mode: TimetableSourceMode) {
        viewModelScope.launch {
            preferencesRepository.setTimetableSourceMode(mode)
            val prefs = preferencesRepository.preferencesFlow.first()
            val today = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)
            timetableRepository.ensureTimetable(today, today, mode, forceRefresh = true)
            rescheduleAlarms()
        }
    }

    fun selectUploadMonthKey(monthKey: String) {
        selectedUploadMonthKeyFlow.value = monthKey
    }

    fun importTimetableImage(context: Context, uri: Uri) {
        viewModelScope.launch {
            isParsingImageFlow.value = true
            imageMessageFlow.value = null
            try {
                val prefs = preferencesRepository.preferencesFlow.first()
                val todayIso = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)
                val targetMonth = selectedUploadMonthKeyFlow.value.ifBlank { todayIso.take(7) }

                when (val outcome = TimetableImageParser.parseFromUri(context, uri, targetMonth, todayIso)) {
                    is ImageParseOutcome.Success -> {
                        monthlyImageStore.save(outcome.timetable)
                        val expiryLabel = MonthlyImageTimetableStore.formatMonthExpiryLabel(outcome.timetable.monthKey)
                        imageMessageFlow.value =
                            "Saved ${outcome.timetable.days.size} day(s) for ${outcome.timetable.monthDisplayName} (expires $expiryLabel)."

                        val tomorrow = PrayerTimeUtils.addDaysIso(todayIso, 1)
                        timetableRepository.ensureTimetable(todayIso, todayIso, prefs.timetableSourceMode, forceRefresh = true)
                        timetableRepository.ensureTimetable(tomorrow, todayIso, prefs.timetableSourceMode, forceRefresh = true)
                        rescheduleAlarms()
                    }
                    is ImageParseOutcome.Error -> {
                        imageMessageFlow.value = outcome.message
                    }
                }
            } finally {
                isParsingImageFlow.value = false
            }
        }
    }

    fun clearTimetableImage() {
        viewModelScope.launch {
            monthlyImageStore.clear()
            imageMessageFlow.value = "Monthly timetable image removed."
            val prefs = preferencesRepository.preferencesFlow.first()
            val todayIso = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)
            val tomorrow = PrayerTimeUtils.addDaysIso(todayIso, 1)
            timetableRepository.ensureTimetable(todayIso, todayIso, prefs.timetableSourceMode, forceRefresh = true)
            timetableRepository.ensureTimetable(tomorrow, todayIso, prefs.timetableSourceMode, forceRefresh = true)
            rescheduleAlarms()
        }
    }

    fun clearImageUploadMessage() {
        imageMessageFlow.value = null
    }

    fun setNotifyPrayerStart(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setNotifyPrayerStart(enabled)
            rescheduleAlarms()
            val prefs = preferencesRepository.preferencesFlow.first()
            fcmPushManager?.syncPreferencesAndToken(prefs)
        }
    }

    fun setNotifyEndingSoon(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setNotifyEndingSoon(enabled)
            rescheduleAlarms()
            val prefs = preferencesRepository.preferencesFlow.first()
            fcmPushManager?.syncPreferencesAndToken(prefs)
        }
    }

    fun refreshFcmSync() {
        viewModelScope.launch {
            val prefs = preferencesRepository.preferencesFlow.first()
            fcmPushManager?.syncPreferencesAndToken(prefs)
        }
    }

    fun setDailySyncMinutes(minutesOfDay: Int) {
        viewModelScope.launch {
            preferencesRepository.setDailySyncMinutes(minutesOfDay)
            rescheduleAlarms()
        }
    }

    fun exportJsonToUri(contentResolver: ContentResolver, uri: Uri) {
        viewModelScope.launch {
            isExportingFlow.value = true
            exportStatusFlow.value = null
            try {
                val prefs = preferencesRepository.preferencesFlow.first()
                val snapshot = trackerRepository.getExportSnapshot()
                val json = DataExporter.buildJsonBackup(
                    preferences = prefs,
                    completions = snapshot.completions,
                    qadaEntries = snapshot.qadaEntries,
                    qadaLogs = snapshot.qadaLogs
                )
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                        out.flush()
                    } ?: error("Could not open output stream")
                }
                exportStatusFlow.value =
                    "JSON backup saved (${snapshot.completions.size} daily records, ${snapshot.qadaEntries.size} Qada entries)."
            } catch (t: Throwable) {
                exportStatusFlow.value = "Export failed: ${t.message ?: "Unable to write file"}"
            } finally {
                isExportingFlow.value = false
            }
        }
    }

    fun exportCsvToUri(contentResolver: ContentResolver, uri: Uri) {
        viewModelScope.launch {
            isExportingFlow.value = true
            exportStatusFlow.value = null
            try {
                val snapshot = trackerRepository.getExportSnapshot()
                val csv = DataExporter.buildCsvReport(
                    completions = snapshot.completions,
                    qadaEntries = snapshot.qadaEntries,
                    qadaLogs = snapshot.qadaLogs
                )
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(csv.toByteArray(Charsets.UTF_8))
                        out.flush()
                    } ?: error("Could not open output stream")
                }
                exportStatusFlow.value =
                    "CSV report saved (${snapshot.completions.size} daily records, ${snapshot.qadaLogs.size} activity logs)."
            } catch (t: Throwable) {
                exportStatusFlow.value = "Export failed: ${t.message ?: "Unable to write file"}"
            } finally {
                isExportingFlow.value = false
            }
        }
    }

    fun importJsonFromUri(contentResolver: ContentResolver, uri: Uri) {
        viewModelScope.launch {
            isExportingFlow.value = true
            exportStatusFlow.value = null
            try {
                val rawJson = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: error("Could not read selected file")
                }
                val parsed = DataExporter.parseJsonBackup(rawJson)
                val summary = trackerRepository.restoreBackup(parsed)
                parsed.preferences?.let { restoredPrefs ->
                    preferencesRepository.applyBackupPreferences(restoredPrefs)
                    fcmPushManager?.syncPreferencesAndToken(restoredPrefs)
                }
                rescheduleAlarms()
                exportStatusFlow.value =
                    "Backup restored: ${summary.completionsRestored} daily prayers, ${summary.qadaEntriesRestored} Qada entries, ${summary.qadaLogsRestored} activity logs."
            } catch (t: Throwable) {
                exportStatusFlow.value = "Import failed: ${t.message ?: "Invalid backup file"}"
            } finally {
                isExportingFlow.value = false
            }
        }
    }

    fun prepareShareSummary(onReady: (String) -> Unit) {
        viewModelScope.launch {
            val snapshot = trackerRepository.getExportSnapshot()
            val summary = DataExporter.buildTextSummary(
                completions = snapshot.completions,
                qadaEntries = snapshot.qadaEntries
            )
            onReady(summary)
        }
    }

    fun clearExportStatus() {
        exportStatusFlow.value = null
    }

    private fun buildMonthOptions(useBirminghamClock: Boolean): List<MonthChoiceOption> {
        val cal = Calendar.getInstance(PrayerTimeUtils.activeTimeZone(useBirminghamClock)).apply {
            set(Calendar.DAY_OF_MONTH, 1)
        }
        val currentKey = PrayerTimeUtils.calendarToIso(cal).take(7)
        val currentLabel = MonthlyImageTimetableStore.formatMonthDisplay(currentKey)

        cal.add(Calendar.MONTH, 1)
        val nextKey = PrayerTimeUtils.calendarToIso(cal).take(7)
        val nextLabel = MonthlyImageTimetableStore.formatMonthDisplay(nextKey)

        return listOf(
            MonthChoiceOption(currentKey, currentLabel),
            MonthChoiceOption(nextKey, nextLabel)
        )
    }

    fun rescheduleNotifications() {
        viewModelScope.launch {
            rescheduleAlarms()
        }
    }

    private suspend fun rescheduleAlarms() {
        val prefs = preferencesRepository.preferencesFlow.first()
        val today = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)
        val upcoming = (0..2).mapNotNull { offset ->
            timetableRepository.getCachedTimetable(PrayerTimeUtils.addDaysIso(today, offset))
        }
        notificationScheduler.rescheduleForTimetables(upcoming, prefs)
    }
}
