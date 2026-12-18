package com.example.ui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.DailyTimetableEntity
import com.example.data.local.PrayerCompletionEntity
import com.example.data.local.UserPreferencesRepository
import com.example.data.repository.PrayerTrackerRepository
import com.example.data.repository.TimetableRepository
import com.example.domain.model.PrayerType
import com.example.domain.model.PrayerWindowUi
import com.example.domain.model.UserPreferences
import com.example.domain.model.WeekDaySummaryUi
import com.example.notifications.PrayerNotificationScheduler
import com.example.util.PrayerTimeUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class TodayUiState(
    val selectedDateIso: String = "",
    val headerDateLabel: String = "",
    val hijriDateLabel: String = "",
    val clockLabel: String = "",
    val clockRegionTag: String = "UK",
    val sourceLabel: String = "Birmingham Central Mosque",
    val sunriseDisplay: String = "--:--",
    val prayedCount: Int = 0,
    val jamaatCount: Int = 0,
    val weekDays: List<WeekDaySummaryUi> = emptyList(),
    val prayerWindows: List<PrayerWindowUi> = emptyList(),
    val notificationsEnabled: Boolean = true,
    val isRefreshing: Boolean = false,
    val offlineError: String? = null
)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TodayViewModel(
    private val timetableRepository: TimetableRepository,
    private val trackerRepository: PrayerTrackerRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val notificationScheduler: PrayerNotificationScheduler
) : ViewModel() {

    private val initialToday = PrayerTimeUtils.todayIso(useBirminghamClock = true)
    private var lastKnownTodayIso = initialToday
    private val selectedDateIsoFlow = MutableStateFlow(initialToday)
    private val isRefreshingFlow = MutableStateFlow(false)
    private val errorFlow = MutableStateFlow<String?>(null)
    private var loadJob: Job? = null
    private var prefetchJob: Job? = null

    private val tickerFlow = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(10_000L)
        }
    }

    private val timetableFlow = selectedDateIsoFlow.flatMapLatest { date ->
        timetableRepository.observeTimetable(date)
    }

    private val allCompletionsFlow = trackerRepository.observeAllCompletions()

    val uiState: StateFlow<TodayUiState> = combine(
        selectedDateIsoFlow,
        preferencesRepository.preferencesFlow,
        timetableFlow,
        allCompletionsFlow,
        tickerFlow,
        isRefreshingFlow,
        errorFlow
    ) { values ->
        val selectedDate = values[0] as String
        val prefs = values[1] as UserPreferences
        val timetable = values[2] as DailyTimetableEntity?
        @Suppress("UNCHECKED_CAST")
        val allCompletions = values[3] as List<PrayerCompletionEntity>
        val isRefreshing = values[5] as Boolean
        val errorMsg = values[6] as String?

        buildUiState(selectedDate, prefs, timetable, allCompletions, isRefreshing, errorMsg)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TodayUiState(isRefreshing = true)
    )

    init {
        viewModelScope.launch {
            preferencesRepository.preferencesFlow
                .map { it.useBirminghamClock to it.timetableSourceMode }
                .distinctUntilChanged()
                .collect { (useBirminghamClock, _) ->
                    val today = PrayerTimeUtils.todayIso(useBirminghamClock)
                    if (selectedDateIsoFlow.value.isBlank() || selectedDateIsoFlow.value == lastKnownTodayIso) {
                        selectedDateIsoFlow.value = today
                    }
                    lastKnownTodayIso = today
                    triggerLoadTimetable(selectedDateIsoFlow.value, forceRefresh = false)
                }
        }
        viewModelScope.launch {
            tickerFlow.collect {
                val prefs = preferencesRepository.preferencesFlow.first()
                val todayIso = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)
                if (todayIso != lastKnownTodayIso) {
                    val wasOnToday = selectedDateIsoFlow.value == lastKnownTodayIso
                    lastKnownTodayIso = todayIso
                    if (wasOnToday) {
                        selectedDateIsoFlow.value = todayIso
                        triggerLoadTimetable(todayIso, forceRefresh = false)
                    }
                }
                val todayTt = timetableRepository.getCachedTimetable(todayIso)
                val tomorrowTt = timetableRepository.getCachedTimetable(PrayerTimeUtils.addDaysIso(todayIso, 1))
                notificationScheduler.checkAndFireDueAlertsInForeground(
                    todayTimetable = todayTt,
                    tomorrowTimetable = tomorrowTt,
                    prefs = prefs,
                    isPrayerAlreadyPrayed = { date, prayerName ->
                        trackerRepository.isPrayerCompleted(date, prayerName)
                    }
                )
            }
        }
    }

    fun selectDate(dateIso: String) {
        selectedDateIsoFlow.value = dateIso
        triggerLoadTimetable(dateIso, forceRefresh = false)
    }

    fun refreshTimetable() {
        triggerLoadTimetable(selectedDateIsoFlow.value, forceRefresh = true)
    }

    fun togglePrayed(prayer: PrayerType) {
        viewModelScope.launch {
            trackerRepository.togglePrayed(selectedDateIsoFlow.value, prayer)
        }
    }

    fun toggleJamaat(prayer: PrayerType) {
        viewModelScope.launch {
            trackerRepository.toggleJamaat(selectedDateIsoFlow.value, prayer)
        }
    }

    fun rescheduleNotifications() {
        viewModelScope.launch {
            val prefs = preferencesRepository.preferencesFlow.first()
            val todayIso = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)
            val upcoming = (0..2).mapNotNull { offset ->
                timetableRepository.getCachedTimetable(PrayerTimeUtils.addDaysIso(todayIso, offset))
            }
            if (upcoming.isNotEmpty()) {
                notificationScheduler.rescheduleForTimetables(upcoming, prefs)
            }
        }
    }

    private fun triggerLoadTimetable(dateIso: String, forceRefresh: Boolean) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            loadTimetableForDate(dateIso, forceRefresh)
        }
    }

    private suspend fun loadTimetableForDate(dateIso: String, forceRefresh: Boolean) {
        isRefreshingFlow.value = true
        errorFlow.value = null
        var resolvedTodayIso: String? = null
        var resolvedSourceMode: com.example.domain.model.TimetableSourceMode? = null
        try {
            val prefs = preferencesRepository.preferencesFlow.first()
            val todayIso = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)
            resolvedTodayIso = todayIso
            resolvedSourceMode = prefs.timetableSourceMode

            val result = timetableRepository.ensureTimetable(
                dateIso = dateIso,
                todayIso = todayIso,
                sourceMode = prefs.timetableSourceMode,
                forceRefresh = forceRefresh
            )
            if (result == null && timetableRepository.getCachedTimetable(dateIso) == null) {
                errorFlow.value = "Unable to load live prayer times. Check internet connection and tap refresh."
            }

            val upcomingNow = (0..2).mapNotNull { offset ->
                timetableRepository.getCachedTimetable(PrayerTimeUtils.addDaysIso(todayIso, offset))
            }
            if (upcomingNow.isNotEmpty()) {
                notificationScheduler.rescheduleForTimetables(upcomingNow, prefs)
            }
        } finally {
            isRefreshingFlow.value = false
        }

        val todayForPrefetch = resolvedTodayIso
        val modeForPrefetch = resolvedSourceMode
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch {
            runCatching {
                timetableRepository.prefetchSurroundingDays(todayForPrefetch, modeForPrefetch)
                val latestPrefs = preferencesRepository.preferencesFlow.first()
                val upcomingAfter = (0..2).mapNotNull { offset ->
                    timetableRepository.getCachedTimetable(PrayerTimeUtils.addDaysIso(todayForPrefetch, offset))
                }
                if (upcomingAfter.isNotEmpty()) {
                    notificationScheduler.rescheduleForTimetables(upcomingAfter, latestPrefs)
                }
            }
        }
    }

    private fun buildUiState(
        selectedDate: String,
        prefs: UserPreferences,
        timetable: DailyTimetableEntity?,
        allCompletions: List<PrayerCompletionEntity>,
        isRefreshing: Boolean,
        errorMsg: String?
    ): TodayUiState {
        val todayIso = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)
        val completionMap = allCompletions
            .filter { it.dateIso == selectedDate }
            .associateBy { it.prayerName }

        val prayedCount = PrayerType.entries.count { completionMap[it.name]?.isPrayed == true }
        val jamaatCount = PrayerType.entries.count { completionMap[it.name]?.isJamaat == true }

        val weekDays = (-2..3).map { offset ->
            val dIso = PrayerTimeUtils.addDaysIso(todayIso, offset)
            val dayCompletions = allCompletions.filter { it.dateIso == dIso }
            WeekDaySummaryUi(
                dateIso = dIso,
                dayLetter = PrayerTimeUtils.weekDayLetter(dIso),
                dayNumber = PrayerTimeUtils.dayOfMonthNumber(dIso),
                prayedCount = PrayerType.entries.count { p -> dayCompletions.any { it.prayerName == p.name && it.isPrayed } },
                jamaatCount = PrayerType.entries.count { p -> dayCompletions.any { it.prayerName == p.name && it.isJamaat } },
                isSelected = dIso == selectedDate,
                isToday = dIso == todayIso
            )
        }

        val nowMinutes = PrayerTimeUtils.currentMinutesOfDay(prefs.useBirminghamClock)
        val isViewingToday = selectedDate == todayIso

        val windows = if (timetable != null) {
            val rawSpecs = listOf(
                Triple(PrayerType.FAJR, timetable.fajrStart to timetable.fajrJamaat, timetable.sunrise),
                Triple(PrayerType.DHUHR, timetable.dhuhrStart to timetable.dhuhrJamaat, timetable.asrStart),
                Triple(PrayerType.ASR, timetable.asrStart to timetable.asrJamaat, timetable.maghribStart),
                Triple(PrayerType.MAGHRIB, timetable.maghribStart to timetable.maghribJamaat, timetable.ishaStart),
                Triple(PrayerType.ISHA, timetable.ishaStart to timetable.ishaJamaat, timetable.fajrStart)
            )

            val activePrayer: PrayerType? = if (isViewingToday) {
                findCurrentPrayer(rawSpecs, nowMinutes)
            } else null

            val nextPrayerInfo: Pair<PrayerType, Int>? = if (isViewingToday) {
                findNextPrayer(rawSpecs, nowMinutes)
            } else null

            rawSpecs.map { (prayer, startAndJamaat, end24) ->
                val (start24, jamaat24) = startAndJamaat
                val comp = completionMap[prayer.name]
                val isNext = nextPrayerInfo?.first == prayer
                PrayerWindowUi(
                    prayerType = prayer,
                    startTime24 = start24,
                    jamaatTime24 = jamaat24,
                    endTime24 = end24,
                    displayStartTime = PrayerTimeUtils.formatTimeDisplay(start24, prefs.use24HourFormat),
                    displayJamaatTime = PrayerTimeUtils.formatTimeDisplay(jamaat24, prefs.use24HourFormat),
                    isNow = activePrayer == prayer,
                    isNext = isNext,
                    countdownLabel = if (isNext && nextPrayerInfo != null) {
                        PrayerTimeUtils.formatCountdown(nextPrayerInfo.second)
                    } else null,
                    isPrayed = comp?.isPrayed == true,
                    isJamaat = comp?.isJamaat == true
                )
            }
        } else {
            emptyList()
        }

        val hijri = timetable?.hijriDate?.takeIf { it.isNotBlank() }
            ?: PrayerTimeUtils.computeLocalHijriDate(selectedDate)

        return TodayUiState(
            selectedDateIso = selectedDate,
            headerDateLabel = PrayerTimeUtils.formatHeaderDate(selectedDate, todayIso),
            hijriDateLabel = hijri,
            clockLabel = PrayerTimeUtils.formatClockNow(prefs.use24HourFormat, prefs.useBirminghamClock),
            clockRegionTag = if (prefs.useBirminghamClock) "UK" else "Local",
            sourceLabel = timetable?.sourceLabel ?: "Birmingham Central Mosque",
            sunriseDisplay = timetable?.let { PrayerTimeUtils.formatTimeDisplay(it.sunrise, prefs.use24HourFormat) } ?: "--:--",
            prayedCount = prayedCount,
            jamaatCount = jamaatCount,
            weekDays = weekDays,
            prayerWindows = windows,
            notificationsEnabled = prefs.notifyPrayerStart || prefs.notifyEndingSoon,
            isRefreshing = isRefreshing,
            offlineError = errorMsg
        )
    }

    private fun findCurrentPrayer(
        specs: List<Triple<PrayerType, Pair<String, String>, String>>,
        nowMinutes: Int
    ): PrayerType? {
        val fajrStart = PrayerTimeUtils.parseMinutesOfDay(specs[0].second.first) ?: return null
        val sunrise = PrayerTimeUtils.parseMinutesOfDay(specs[0].third) ?: return null
        val dhuhrStart = PrayerTimeUtils.parseMinutesOfDay(specs[1].second.first) ?: return null
        val asrStart = PrayerTimeUtils.parseMinutesOfDay(specs[2].second.first) ?: return null
        val maghribStart = PrayerTimeUtils.parseMinutesOfDay(specs[3].second.first) ?: return null
        val ishaStart = PrayerTimeUtils.parseMinutesOfDay(specs[4].second.first) ?: return null

        return when {
            nowMinutes in fajrStart until sunrise -> PrayerType.FAJR
            nowMinutes in dhuhrStart until asrStart -> PrayerType.DHUHR
            nowMinutes in asrStart until maghribStart -> PrayerType.ASR
            nowMinutes in maghribStart until ishaStart -> PrayerType.MAGHRIB
            nowMinutes >= ishaStart || nowMinutes < fajrStart -> PrayerType.ISHA
            else -> null
        }
    }

    private fun findNextPrayer(
        specs: List<Triple<PrayerType, Pair<String, String>, String>>,
        nowMinutes: Int
    ): Pair<PrayerType, Int>? {
        for ((prayer, startAndJamaat, _) in specs) {
            val startMin = PrayerTimeUtils.parseMinutesOfDay(startAndJamaat.first) ?: continue
            if (startMin > nowMinutes) {
                return prayer to (startMin - nowMinutes)
            }
        }
        val fajrTomorrow = PrayerTimeUtils.parseMinutesOfDay(specs[0].second.first) ?: return null
        return PrayerType.FAJR to (1440 - nowMinutes + fajrTomorrow)
    }
}
