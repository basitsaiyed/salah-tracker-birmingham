package com.example.util

import android.icu.util.IslamicCalendar
import android.icu.util.ULocale
import com.example.domain.model.PrayerType
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object PrayerTimeUtils {

    private val UK_TIMEZONE: TimeZone = TimeZone.getTimeZone("Europe/London")

    fun activeTimeZone(useBirminghamClock: Boolean): TimeZone =
        if (useBirminghamClock) UK_TIMEZONE else TimeZone.getDefault()

    fun todayIso(useBirminghamClock: Boolean): String {
        val cal = Calendar.getInstance(activeTimeZone(useBirminghamClock))
        return calendarToIso(cal)
    }

    fun yesterdayIso(useBirminghamClock: Boolean): String {
        val cal = Calendar.getInstance(activeTimeZone(useBirminghamClock))
        cal.add(Calendar.DAY_OF_MONTH, -1)
        return calendarToIso(cal)
    }

    fun calendarToIso(cal: Calendar): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        fmt.timeZone = cal.timeZone
        return fmt.format(cal.time)
    }

    fun isoToCalendar(dateIso: String, timeZone: TimeZone = UK_TIMEZONE): Calendar {
        val cal = Calendar.getInstance(timeZone)
        val parts = dateIso.split("-")
        if (parts.size == 3) {
            val year = parts[0].toIntOrNull() ?: cal.get(Calendar.YEAR)
            val month = (parts[1].toIntOrNull() ?: 1) - 1
            val day = parts[2].toIntOrNull() ?: 1
            cal.set(year, month, day, 0, 0, 0)
            cal.set(Calendar.MILLISECOND, 0)
        }
        return cal
    }

    fun addDaysIso(dateIso: String, deltaDays: Int): String {
        val cal = isoToCalendar(dateIso)
        cal.add(Calendar.DAY_OF_MONTH, deltaDays)
        return calendarToIso(cal)
    }

    fun isoToDdMmYyyy(dateIso: String): String {
        val parts = dateIso.split("-")
        return if (parts.size == 3) "${parts[2]}-${parts[1]}-${parts[0]}" else dateIso
    }

    fun formatHeaderDate(dateIso: String, todayIso: String): String {
        val cal = isoToCalendar(dateIso)
        val fmt = SimpleDateFormat("d MMM yyyy", Locale.UK)
        fmt.timeZone = cal.timeZone
        val datePart = fmt.format(cal.time)
        return when (dateIso) {
            todayIso -> "Today, $datePart"
            addDaysIso(todayIso, -1) -> "Yesterday, $datePart"
            addDaysIso(todayIso, 1) -> "Tomorrow, $datePart"
            else -> {
                val dayFmt = SimpleDateFormat("EEE, d MMM yyyy", Locale.UK)
                dayFmt.timeZone = cal.timeZone
                dayFmt.format(cal.time)
            }
        }
    }

    fun formatShortDate(dateIso: String): String {
        val cal = isoToCalendar(dateIso)
        val fmt = SimpleDateFormat("d MMM yyyy", Locale.UK)
        fmt.timeZone = cal.timeZone
        return fmt.format(cal.time)
    }

    fun formatActionTimestamp(epochMillis: Long, use24Hour: Boolean, useBirminghamClock: Boolean): String {
        val tz = activeTimeZone(useBirminghamClock)
        val pattern = if (use24Hour) "d MMM · HH:mm" else "d MMM · h:mm a"
        val fmt = SimpleDateFormat(pattern, Locale.UK)
        fmt.timeZone = tz
        return fmt.format(Date(epochMillis)).replace("AM", "am").replace("PM", "pm")
    }

    fun formatClockNow(use24Hour: Boolean, useBirminghamClock: Boolean): String {
        val tz = activeTimeZone(useBirminghamClock)
        val pattern = if (use24Hour) "HH:mm" else "h:mm a"
        val fmt = SimpleDateFormat(pattern, Locale.UK)
        fmt.timeZone = tz
        return fmt.format(Date())
    }

    fun formatMonthYear(year: Int, monthZeroIndexed: Int): String {
        val cal = Calendar.getInstance(UK_TIMEZONE).apply {
            set(year, monthZeroIndexed, 1, 0, 0, 0)
        }
        val fmt = SimpleDateFormat("MMMM yyyy", Locale.UK)
        fmt.timeZone = UK_TIMEZONE
        return fmt.format(cal.time)
    }

    fun daysInMonth(year: Int, monthZeroIndexed: Int): Int {
        val cal = Calendar.getInstance(UK_TIMEZONE).apply {
            set(year, monthZeroIndexed, 1, 0, 0, 0)
        }
        return cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    }

    fun dateIsoForDay(year: Int, monthZeroIndexed: Int, day: Int): String {
        val cal = Calendar.getInstance(UK_TIMEZONE).apply {
            set(year, monthZeroIndexed, day, 0, 0, 0)
        }
        return calendarToIso(cal)
    }

    fun weekDayLetter(dateIso: String): String {
        val cal = isoToCalendar(dateIso)
        return when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> "M"
            Calendar.TUESDAY -> "T"
            Calendar.WEDNESDAY -> "W"
            Calendar.THURSDAY -> "T"
            Calendar.FRIDAY -> "F"
            Calendar.SATURDAY -> "S"
            Calendar.SUNDAY -> "S"
            else -> ""
        }
    }

    fun dayOfMonthNumber(dateIso: String): String {
        val parts = dateIso.split("-")
        return parts.getOrNull(2)?.toIntOrNull()?.toString() ?: ""
    }

    fun computeLocalHijriDate(dateIso: String): String {
        return try {
            val greg = isoToCalendar(dateIso)
            val islamic = IslamicCalendar(ULocale("@calendar=islamic-umalqura"))
            islamic.timeInMillis = greg.timeInMillis
            val day = islamic.get(Calendar.DAY_OF_MONTH)
            val month = islamic.get(Calendar.MONTH)
            val year = islamic.get(Calendar.YEAR)
            val monthNames = listOf(
                "Muḥarram", "Ṣafar", "Rabīʿ al-awwal", "Rabīʿ al-thānī",
                "Jumādā al-ūlā", "Jumādā al-ākhirah", "Rajab", "Shaʿbān",
                "Ramaḍān", "Shawwāl", "Dhū al-Qaʿdah", "Dhū al-Ḥijjah"
            )
            val monthName = monthNames.getOrElse(month) { "Hijri" }
            "$day $monthName $year AH"
        } catch (_: Throwable) {
            ""
        }
    }

    fun formatTimeDisplay(time24: String, use24Hour: Boolean): String {
        val minutes = parseMinutesOfDay(time24) ?: return time24
        val hour24 = (minutes / 60) % 24
        val min = minutes % 60
        return if (use24Hour) {
            String.format(Locale.US, "%02d:%02d", hour24, min)
        } else {
            val amPm = if (hour24 < 12) "AM" else "PM"
            val hour12 = when {
                hour24 == 0 -> 12
                hour24 > 12 -> hour24 - 12
                else -> hour24
            }
            String.format(Locale.US, "%d:%02d %s", hour12, min, amPm)
        }
    }

    fun parseMinutesOfDay(timeStr: String): Int? {
        val cleaned = timeStr.trim().uppercase(Locale.US)
        val regex = Regex("""(\d{1,2}):(\d{2})(?:\s*(AM|PM))?""")
        val match = regex.find(cleaned) ?: return null
        var hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: return null
        val amPm = match.groupValues[3]
        if (amPm == "PM" && hour < 12) hour += 12
        if (amPm == "AM" && hour == 12) hour = 0
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }

    fun minutesToTime24(minutesOfDay: Int): String {
        val normalized = ((minutesOfDay % 1440) + 1440) % 1440
        return String.format(Locale.US, "%02d:%02d", normalized / 60, normalized % 60)
    }

    fun currentMinutesOfDay(useBirminghamClock: Boolean): Int {
        val cal = Calendar.getInstance(activeTimeZone(useBirminghamClock))
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }

    fun epochMillisForDateAndTime(dateIso: String, time24: String, useBirminghamClock: Boolean): Long? {
        val minutes = parseMinutesOfDay(time24) ?: return null
        val cal = isoToCalendar(dateIso, activeTimeZone(useBirminghamClock))
        cal.set(Calendar.HOUR_OF_DAY, minutes / 60)
        cal.set(Calendar.MINUTE, minutes % 60)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    fun formatCountdown(minutesUntil: Int): String {
        return when {
            minutesUntil <= 1 -> "in 1 min"
            minutesUntil < 60 -> "in $minutesUntil min"
            else -> {
                val h = minutesUntil / 60
                val m = minutesUntil % 60
                if (m == 0) "in ${h}h" else "in ${h}h ${m}m"
            }
        }
    }

    fun normalizeMosqueTime(raw: String, prayerType: PrayerType?): String? {
        val cleaned = raw.trim().uppercase(Locale.US)
        val match = Regex("""(\d{1,2})[:.](\d{2})(?:\s*(AM|PM))?""").find(cleaned) ?: return null
        var hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: return null
        val amPm = match.groupValues[3]

        if (amPm == "PM" && hour < 12) hour += 12
        else if (amPm == "AM" && hour == 12) hour = 0
        else if (amPm.isEmpty() && prayerType != null) {
            when (prayerType) {
                PrayerType.FAJR -> if (hour == 12) hour = 0
                PrayerType.DHUHR -> if (hour in 1..10) hour += 12
                PrayerType.ASR, PrayerType.MAGHRIB, PrayerType.ISHA -> if (hour in 1..11) hour += 12
            }
        }
        if (hour !in 0..23 || minute !in 0..59) return null
        return String.format(Locale.US, "%02d:%02d", hour, minute)
    }

    fun defaultJamaatFromStart(start24: String, prayer: PrayerType): String {
        val mins = parseMinutesOfDay(start24) ?: return start24
        val jamaatMins = when (prayer) {
            PrayerType.FAJR -> mins + 25
            PrayerType.DHUHR -> maxOf(mins + 30, 12 * 60 + 45)
            PrayerType.ASR -> mins + 25
            PrayerType.MAGHRIB -> mins + 3
            PrayerType.ISHA -> mins + 30
        }
        return minutesToTime24(jamaatMins)
    }
}
