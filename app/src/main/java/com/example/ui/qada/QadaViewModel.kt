package com.example.ui.qada

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.QadaActivityLogEntity
import com.example.data.local.QadaEntryEntity
import com.example.data.local.UserPreferencesRepository
import com.example.data.repository.PrayerTrackerRepository
import com.example.domain.model.PrayerType
import com.example.domain.model.QadaLogFilter
import com.example.util.PrayerTimeUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class QadaSheetState(
    val isOpen: Boolean = false,
    val editingEntryId: Long? = null,
    val prayer: PrayerType = PrayerType.FAJR,
    val missedDateIso: String = "",
    val reason: String = ""
)

data class QadaAndLogsUiState(
    val totalPending: Int = 0,
    val tallyByPrayer: Map<PrayerType, Int> = emptyMap(),
    val pendingEntries: List<QadaEntryEntity> = emptyList(),
    val allLogs: List<QadaActivityLogEntity> = emptyList(),
    val filteredLogs: List<QadaActivityLogEntity> = emptyList(),
    val logFilter: QadaLogFilter = QadaLogFilter.ALL,
    val prayedLogCount: Int = 0,
    val addedLogCount: Int = 0,
    val use24HourFormat: Boolean = false,
    val useBirminghamClock: Boolean = true,
    val sheetState: QadaSheetState = QadaSheetState()
)

class QadaViewModel(
    private val trackerRepository: PrayerTrackerRepository,
    private val preferencesRepository: UserPreferencesRepository
) : ViewModel() {

    private val logFilterFlow = MutableStateFlow(QadaLogFilter.ALL)
    private val sheetStateFlow = MutableStateFlow(QadaSheetState())

    val uiState: StateFlow<QadaAndLogsUiState> = combine(
        trackerRepository.observePendingQada(),
        trackerRepository.observeQadaLogs(),
        logFilterFlow,
        sheetStateFlow,
        preferencesRepository.preferencesFlow
    ) { pending, logs, filter, sheet, prefs ->
        val tally = PrayerType.entries.associateWith { prayer ->
            pending.count { it.prayerName == prayer.name }
        }
        val filtered = when (filter) {
            QadaLogFilter.ALL -> logs
            QadaLogFilter.PRAYED -> logs.filter { it.action == "PRAYED" }
            QadaLogFilter.ADDED -> logs.filter { it.action == "ADDED" }
        }
        QadaAndLogsUiState(
            totalPending = pending.size,
            tallyByPrayer = tally,
            pendingEntries = pending,
            allLogs = logs,
            filteredLogs = filtered,
            logFilter = filter,
            prayedLogCount = logs.count { it.action == "PRAYED" },
            addedLogCount = logs.count { it.action == "ADDED" },
            use24HourFormat = prefs.use24HourFormat,
            useBirminghamClock = prefs.useBirminghamClock,
            sheetState = sheet
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = QadaAndLogsUiState()
    )

    fun openRecordSheet() {
        viewModelScope.launch {
            val prefs = preferencesRepository.preferencesFlow.first()
            val today = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)
            sheetStateFlow.value = QadaSheetState(
                isOpen = true,
                editingEntryId = null,
                prayer = PrayerType.MAGHRIB,
                missedDateIso = today,
                reason = ""
            )
        }
    }

    fun openEditSheet(entry: QadaEntryEntity) {
        sheetStateFlow.value = QadaSheetState(
            isOpen = true,
            editingEntryId = entry.id,
            prayer = PrayerType.fromName(entry.prayerName) ?: PrayerType.FAJR,
            missedDateIso = entry.missedDateIso,
            reason = entry.reason.orEmpty()
        )
    }

    fun dismissSheet() {
        sheetStateFlow.value = sheetStateFlow.value.copy(isOpen = false)
    }

    fun updateSheetPrayer(prayer: PrayerType) {
        sheetStateFlow.value = sheetStateFlow.value.copy(prayer = prayer)
    }

    fun updateSheetDate(dateIso: String) {
        sheetStateFlow.value = sheetStateFlow.value.copy(missedDateIso = dateIso)
    }

    fun updateSheetReason(reason: String) {
        sheetStateFlow.value = sheetStateFlow.value.copy(reason = reason)
    }

    fun saveSheet() {
        val state = sheetStateFlow.value
        if (state.missedDateIso.isBlank()) return
        viewModelScope.launch {
            if (state.editingEntryId == null) {
                trackerRepository.recordMissedQada(
                    prayer = state.prayer,
                    missedDateIso = state.missedDateIso,
                    reason = state.reason
                )
            } else {
                trackerRepository.editMissedQada(
                    entryId = state.editingEntryId,
                    prayer = state.prayer,
                    missedDateIso = state.missedDateIso,
                    reason = state.reason
                )
            }
            sheetStateFlow.value = state.copy(isOpen = false)
        }
    }

    fun deleteEditingEntry() {
        val id = sheetStateFlow.value.editingEntryId ?: return
        viewModelScope.launch {
            trackerRepository.deleteMissedQada(id)
            sheetStateFlow.value = sheetStateFlow.value.copy(isOpen = false)
        }
    }

    fun completeQada(entryId: Long) {
        viewModelScope.launch {
            trackerRepository.completeQadaEntry(entryId)
        }
    }

    fun incrementTally(prayer: PrayerType) {
        viewModelScope.launch {
            val prefs = preferencesRepository.preferencesFlow.first()
            val today = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)
            trackerRepository.incrementQuickTally(prayer, today)
        }
    }

    fun decrementTally(prayer: PrayerType) {
        viewModelScope.launch {
            trackerRepository.decrementQuickTally(prayer)
        }
    }

    fun setLogFilter(filter: QadaLogFilter) {
        logFilterFlow.value = filter
    }
}
