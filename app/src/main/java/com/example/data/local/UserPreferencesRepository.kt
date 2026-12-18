package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.TimetableSourceMode
import com.example.domain.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "salah_prefs")

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val IS_DARK_MODE = booleanPreferencesKey("is_dark_mode")
        val USE_24_HOUR = booleanPreferencesKey("use_24_hour")
        val USE_BIRMINGHAM_CLOCK = booleanPreferencesKey("use_birmingham_clock")
        val TIMETABLE_SOURCE_MODE = stringPreferencesKey("timetable_source_mode")
        val NOTIFY_PRAYER_START = booleanPreferencesKey("notify_prayer_start")
        val NOTIFY_ENDING_SOON = booleanPreferencesKey("notify_ending_soon")
        val DAILY_SYNC_MINUTES = intPreferencesKey("daily_sync_minutes")
        val TIMETABLE_PARSER_VERSION = intPreferencesKey("timetable_parser_version")
    }

    val preferencesFlow: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        val mode = when (prefs[Keys.TIMETABLE_SOURCE_MODE]) {
            TimetableSourceMode.ALADHAN_ONLY.name -> TimetableSourceMode.ALADHAN_ONLY
            else -> TimetableSourceMode.MOSQUE_WITH_FALLBACK
        }
        UserPreferences(
            isDarkMode = prefs[Keys.IS_DARK_MODE] ?: false,
            use24HourFormat = prefs[Keys.USE_24_HOUR] ?: false,
            useBirminghamClock = prefs[Keys.USE_BIRMINGHAM_CLOCK] ?: true,
            timetableSourceMode = mode,
            notifyPrayerStart = prefs[Keys.NOTIFY_PRAYER_START] ?: true,
            notifyEndingSoon = prefs[Keys.NOTIFY_ENDING_SOON] ?: true,
            dailySyncMinutes = prefs[Keys.DAILY_SYNC_MINUTES] ?: (5 * 60)
        )
    }

    suspend fun getTimetableParserVersion(): Int =
        context.dataStore.data.first()[Keys.TIMETABLE_PARSER_VERSION] ?: 0

    suspend fun setTimetableParserVersion(version: Int) {
        context.dataStore.edit { it[Keys.TIMETABLE_PARSER_VERSION] = version }
    }

    suspend fun setDarkMode(enabled: Boolean) {
        context.dataStore.edit { it[Keys.IS_DARK_MODE] = enabled }
    }

    suspend fun set24HourFormat(enabled: Boolean) {
        context.dataStore.edit { it[Keys.USE_24_HOUR] = enabled }
    }

    suspend fun setBirminghamClock(enabled: Boolean) {
        context.dataStore.edit { it[Keys.USE_BIRMINGHAM_CLOCK] = enabled }
    }

    suspend fun setTimetableSourceMode(mode: TimetableSourceMode) {
        context.dataStore.edit { it[Keys.TIMETABLE_SOURCE_MODE] = mode.name }
    }

    suspend fun setNotifyPrayerStart(enabled: Boolean) {
        context.dataStore.edit { it[Keys.NOTIFY_PRAYER_START] = enabled }
    }

    suspend fun setNotifyEndingSoon(enabled: Boolean) {
        context.dataStore.edit { it[Keys.NOTIFY_ENDING_SOON] = enabled }
    }

    suspend fun setDailySyncMinutes(minutesOfDay: Int) {
        context.dataStore.edit { it[Keys.DAILY_SYNC_MINUTES] = minutesOfDay.coerceIn(0, 1439) }
    }

    suspend fun applyBackupPreferences(prefs: UserPreferences) {
        context.dataStore.edit {
            it[Keys.IS_DARK_MODE] = prefs.isDarkMode
            it[Keys.USE_24_HOUR] = prefs.use24HourFormat
            it[Keys.USE_BIRMINGHAM_CLOCK] = prefs.useBirminghamClock
            it[Keys.TIMETABLE_SOURCE_MODE] = prefs.timetableSourceMode.name
            it[Keys.NOTIFY_PRAYER_START] = prefs.notifyPrayerStart
            it[Keys.NOTIFY_ENDING_SOON] = prefs.notifyEndingSoon
            it[Keys.DAILY_SYNC_MINUTES] = prefs.dailySyncMinutes.coerceIn(0, 1439)
        }
    }
}
