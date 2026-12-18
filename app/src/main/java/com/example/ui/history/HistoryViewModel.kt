package com.example.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.PrayerCompletionEntity
import com.example.data.local.UserPreferencesRepository
import com.example.data.repository.PrayerTrackerRepository
import com.example.domain.model.PrayerType
import com.example.domain.model.UserPreferences
import com.example.util.PrayerTimeUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.util.Calendar

data class DayBarUi(
    val dayOfMonth: Int,
    val dateIso: String,
    val prayedCount: Int,
    val jamaatCount: Int
)

data class PrayerMonthlyStatUi(
    val prayerType: PrayerType,
    val completedDays: Int,
    val totalDays: Int
)

data class HistoryUiState(
    val monthLabel: String = "",
    val currentStreakDays: Int = 0,
    val bestStreakDays: Int = 0,
    val consistencyPercent: Int = 0,
    val perfectDaysCount: Int = 0,
    val dailyBars: List<DayBarUi> = emptyList(),
    val selectedDay: DayBarUi? = null,
    val selectedDayDateFormatted: String = "",
    val monthlyBreakdown: List<PrayerMonthlyStatUi> = emptyList()
)

class HistoryViewModel(
    trackerRepository: PrayerTrackerRepository,
    preferencesRepository: UserPreferencesRepository
) : ViewModel() {

    private val currentCal = Calendar.getInstance(PrayerTimeUtils.activeTimeZone(true))
    private val selectedMonthFlow = MutableStateFlow(
        currentCal.get(Calendar.YEAR) to currentCal.get(Calendar.MONTH)
    )
    private val selectedDayOfMonthFlow = MutableStateFlow(currentCal.get(Calendar.DAY_OF_MONTH))

    val uiState: StateFlow<HistoryUiState> = combine(
        selectedMonthFlow,
        selectedDayOfMonthFlow,
        trackerRepository.observeAllCompletions(),
        preferencesRepository.preferencesFlow
    ) { (year, month), selectedDay, completions, prefs ->
        buildHistoryState(year, month, selectedDay, completions, prefs)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HistoryUiState()
    )

    fun previousMonth() {
        val (year, month) = selectedMonthFlow.value
        val newPair = if (month == 0) (year - 1) to 11 else year to (month - 1)
        selectedMonthFlow.value = newPair
        selectedDayOfMonthFlow.value = PrayerTimeUtils.daysInMonth(newPair.first, newPair.second)
    }

    fun nextMonth() {
        val (year, month) = selectedMonthFlow.value
        val newPair = if (month == 11) (year + 1) to 0 else year to (month + 1)
        selectedMonthFlow.value = newPair
        val maxDay = PrayerTimeUtils.daysInMonth(newPair.first, newPair.second)
        selectedDayOfMonthFlow.value = selectedDayOfMonthFlow.value.coerceAtMost(maxDay)
    }

    fun selectDay(dayOfMonth: Int) {
        selectedDayOfMonthFlow.value = dayOfMonth
    }

    private fun buildHistoryState(
        year: Int,
        monthZeroIndexed: Int,
        selectedDay: Int,
        completions: List<PrayerCompletionEntity>,
        prefs: UserPreferences
    ): HistoryUiState {
        val todayIso = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)
        val totalDaysInMonth = PrayerTimeUtils.daysInMonth(year, monthZeroIndexed)
        val groupedByDate = completions.groupBy { it.dateIso }

        val dailyBars = (1..totalDaysInMonth).map { day ->
            val iso = PrayerTimeUtils.dateIsoForDay(year, monthZeroIndexed, day)
            val rows = groupedByDate[iso].orEmpty()
            val prayed = PrayerType.entries.count { p -> rows.any { it.prayerName == p.name && it.isPrayed } }
            val jamaat = PrayerType.entries.count { p -> rows.any { it.prayerName == p.name && it.isJamaat } }
            DayBarUi(
                dayOfMonth = day,
                dateIso = iso,
                prayedCount = prayed,
                jamaatCount = jamaat
            )
        }

        val elapsedBars = dailyBars.filter { it.dateIso <= todayIso }
        val denominatorDays = elapsedBars.size.coerceAtLeast(1)

        val totalPrayedInMonth = elapsedBars.sumOf { it.prayedCount }
        val consistency = ((totalPrayedInMonth * 100.0) / (denominatorDays * 5.0)).toInt().coerceIn(0, 100)
        val perfectDays = dailyBars.count { it.prayedCount == 5 }

        val (currentStreak, bestStreak) = computeStreaks(groupedByDate, todayIso)

        val clampedDay = selectedDay.coerceIn(1, totalDaysInMonth)
        val selectedBar = dailyBars.getOrNull(clampedDay - 1)
        val selectedDateFormatted = selectedBar?.let { PrayerTimeUtils.formatShortDate(it.dateIso) }.orEmpty()

        val breakdown = PrayerType.entries.map { prayer ->
            val count = elapsedBars.count { bar ->
                groupedByDate[bar.dateIso].orEmpty().any { it.prayerName == prayer.name && it.isPrayed }
            }
            PrayerMonthlyStatUi(
                prayerType = prayer,
                completedDays = count,
                totalDays = denominatorDays
            )
        }

        return HistoryUiState(
            monthLabel = PrayerTimeUtils.formatMonthYear(year, monthZeroIndexed),
            currentStreakDays = currentStreak,
            bestStreakDays = bestStreak,
            consistencyPercent = consistency,
            perfectDaysCount = perfectDays,
            dailyBars = dailyBars,
            selectedDay = selectedBar,
            selectedDayDateFormatted = selectedDateFormatted,
            monthlyBreakdown = breakdown
        )
    }

    private fun computeStreaks(
        groupedByDate: Map<String, List<PrayerCompletionEntity>>,
        todayIso: String
    ): Pair<Int, Int> {
        val perfectDates = groupedByDate.entries
            .filter { (_, rows) ->
                PrayerType.entries.count { p -> rows.any { it.prayerName == p.name && it.isPrayed } } == 5
            }
            .map { it.key }
            .sorted()

        if (perfectDates.isEmpty()) return 0 to 0

        var best = 1
        var run = 1
        for (i in 1 until perfectDates.size) {
            if (PrayerTimeUtils.addDaysIso(perfectDates[i - 1], 1) == perfectDates[i]) {
                run++
                if (run > best) best = run
            } else {
                run = 1
            }
        }

        val perfectSet = perfectDates.toSet()
        var current = 0
        var cursor = if (perfectSet.contains(todayIso)) todayIso else PrayerTimeUtils.addDaysIso(todayIso, -1)
        while (perfectSet.contains(cursor)) {
            current++
            cursor = PrayerTimeUtils.addDaysIso(cursor, -1)
        }

        return current to best
    }
}
