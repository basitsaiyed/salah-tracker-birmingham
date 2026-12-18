package com.example.domain.model

enum class PrayerType(val displayName: String, val order: Int) {
    FAJR("Fajr", 0),
    DHUHR("Dhuhr", 1),
    ASR("Asr", 2),
    MAGHRIB("Maghrib", 3),
    ISHA("Isha", 4);

    companion object {
        fun fromName(name: String): PrayerType? =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) || it.displayName.equals(name, ignoreCase = true) }
    }
}

enum class TimetableSourceMode {
    MOSQUE_WITH_FALLBACK,
    ALADHAN_ONLY
}

enum class QadaLogFilter {
    ALL,
    PRAYED,
    ADDED
}

data class UserPreferences(
    val isDarkMode: Boolean = false,
    val use24HourFormat: Boolean = false,
    val useBirminghamClock: Boolean = true,
    val timetableSourceMode: TimetableSourceMode = TimetableSourceMode.MOSQUE_WITH_FALLBACK,
    val notifyPrayerStart: Boolean = true,
    val notifyEndingSoon: Boolean = true,
    val dailySyncMinutes: Int = 5 * 60
)

data class PrayerWindowUi(
    val prayerType: PrayerType,
    val startTime24: String,
    val jamaatTime24: String,
    val endTime24: String,
    val displayStartTime: String,
    val displayJamaatTime: String,
    val isNow: Boolean,
    val isNext: Boolean,
    val countdownLabel: String?,
    val isPrayed: Boolean,
    val isJamaat: Boolean
)

data class WeekDaySummaryUi(
    val dateIso: String,
    val dayLetter: String,
    val dayNumber: String,
    val prayedCount: Int,
    val jamaatCount: Int,
    val isSelected: Boolean,
    val isToday: Boolean
)
