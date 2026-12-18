package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.util.PrayerTimeUtils
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.imageTimetableDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "salah_image_timetable"
)

@JsonClass(generateAdapter = true)
data class ParsedDayTimetable(
    val dayOfMonth: Int,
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
    val ishaJamaat: String
)

@JsonClass(generateAdapter = true)
data class StoredMonthlyImageTimetable(
    val monthKey: String,          // Format: "yyyy-MM", e.g. "2026-12"
    val monthDisplayName: String,  // e.g. "December 2026"
    val uploadedAtMillis: Long,
    val days: List<ParsedDayTimetable>
)

sealed class MonthlyImageStatus {
    data object None : MonthlyImageStatus()
    data class Active(
        val monthKey: String,
        val monthDisplayName: String,
        val dayCount: Int,
        val expiresAtMonthEndLabel: String,
        val uploadedAtMillis: Long
    ) : MonthlyImageStatus()

    data class Expired(
        val previousMonthDisplayName: String
    ) : MonthlyImageStatus()
}

class MonthlyImageTimetableStore(
    private val context: Context,
    moshi: Moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
) {
    private val adapter = moshi.adapter(StoredMonthlyImageTimetable::class.java)

    private object Keys {
        val TIMETABLE_JSON = stringPreferencesKey("monthly_image_timetable_json")
        val LAST_EXPIRED_MONTH = stringPreferencesKey("last_expired_month_label")
    }

    fun observeStatus(todayIso: String): Flow<MonthlyImageStatus> =
        context.imageTimetableDataStore.data.map { prefs ->
            val raw = prefs[Keys.TIMETABLE_JSON]
            val stored = raw?.let { runCatching { adapter.fromJson(it) }.getOrNull() }
            if (stored != null) {
                if (isExpired(stored.monthKey, todayIso)) {
                    MonthlyImageStatus.Expired(stored.monthDisplayName)
                } else {
                    MonthlyImageStatus.Active(
                        monthKey = stored.monthKey,
                        monthDisplayName = stored.monthDisplayName,
                        dayCount = stored.days.size,
                        expiresAtMonthEndLabel = formatMonthExpiryLabel(stored.monthKey),
                        uploadedAtMillis = stored.uploadedAtMillis
                    )
                }
            } else {
                val expiredLabel = prefs[Keys.LAST_EXPIRED_MONTH]
                if (!expiredLabel.isNullOrBlank()) {
                    MonthlyImageStatus.Expired(expiredLabel)
                } else {
                    MonthlyImageStatus.None
                }
            }
        }

    suspend fun save(timetable: StoredMonthlyImageTimetable) {
        val json = adapter.toJson(timetable)
        context.imageTimetableDataStore.edit { prefs ->
            prefs[Keys.TIMETABLE_JSON] = json
            prefs.remove(Keys.LAST_EXPIRED_MONTH)
        }
    }

    suspend fun clear() {
        context.imageTimetableDataStore.edit { prefs ->
            prefs.remove(Keys.TIMETABLE_JSON)
            prefs.remove(Keys.LAST_EXPIRED_MONTH)
        }
    }

    suspend fun getValidForDate(dateIso: String, todayIso: String): DailyTimetableEntity? {
        val prefs = context.imageTimetableDataStore.data.first()
        val raw = prefs[Keys.TIMETABLE_JSON] ?: return null
        val stored = runCatching { adapter.fromJson(raw) }.getOrNull() ?: return null

        if (isExpired(stored.monthKey, todayIso)) {
            // Automatically expire and prune outdated month's image data once the month ends
            context.imageTimetableDataStore.edit { mutablePrefs ->
                mutablePrefs.remove(Keys.TIMETABLE_JSON)
                mutablePrefs[Keys.LAST_EXPIRED_MONTH] = stored.monthDisplayName
            }
            return null
        }

        if (!isDateInMonth(dateIso, stored.monthKey)) {
            return null
        }

        val day = dateIso.split("-").getOrNull(2)?.toIntOrNull() ?: return null
        val match = stored.days.firstOrNull { it.dayOfMonth == day } ?: return null

        return DailyTimetableEntity(
            dateIso = dateIso,
            fajrStart = match.fajrStart,
            fajrJamaat = match.fajrJamaat,
            sunrise = match.sunrise,
            dhuhrStart = match.dhuhrStart,
            dhuhrJamaat = match.dhuhrJamaat,
            asrStart = match.asrStart,
            asrJamaat = match.asrJamaat,
            maghribStart = match.maghribStart,
            maghribJamaat = match.maghribJamaat,
            ishaStart = match.ishaStart,
            ishaJamaat = match.ishaJamaat,
            hijriDate = PrayerTimeUtils.computeLocalHijriDate(dateIso),
            sourceLabel = "Timetable Image (${stored.monthDisplayName})",
            fetchedAtMillis = stored.uploadedAtMillis
        )
    }

    suspend fun hasValidNonExpiredForDate(dateIso: String, todayIso: String): Boolean =
        getValidForDate(dateIso, todayIso) != null

    companion object {
        fun isExpired(storedMonthKey: String, todayIso: String): Boolean {
            if (storedMonthKey.length != 7 || todayIso.length < 7) return true
            val currentMonthKey = todayIso.substring(0, 7)
            return storedMonthKey < currentMonthKey
        }

        fun isDateInMonth(dateIso: String, monthKey: String): Boolean =
            dateIso.length >= 7 && dateIso.substring(0, 7) == monthKey

        fun formatMonthDisplay(monthKey: String): String {
            val parts = monthKey.split("-")
            val year = parts.getOrNull(0)?.toIntOrNull() ?: return monthKey
            val monthZeroIndexed = (parts.getOrNull(1)?.toIntOrNull() ?: 1) - 1
            return PrayerTimeUtils.formatMonthYear(year, monthZeroIndexed)
        }

        fun formatMonthExpiryLabel(monthKey: String): String {
            val parts = monthKey.split("-")
            val year = parts.getOrNull(0)?.toIntOrNull() ?: return monthKey
            val monthZeroIndexed = (parts.getOrNull(1)?.toIntOrNull() ?: 1) - 1
            val lastDay = PrayerTimeUtils.daysInMonth(year, monthZeroIndexed)
            val dateIso = PrayerTimeUtils.dateIsoForDay(year, monthZeroIndexed, lastDay)
            return PrayerTimeUtils.formatShortDate(dateIso)
        }
    }
}
