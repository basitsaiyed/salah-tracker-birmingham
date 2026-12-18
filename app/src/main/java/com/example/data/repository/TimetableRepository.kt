package com.example.data.repository

import com.example.data.local.DailyTimetableEntity
import com.example.data.local.MonthlyImageTimetableStore
import com.example.data.local.TimetableDao
import com.example.data.local.UserPreferencesRepository
import com.example.data.remote.TimetableScraper
import com.example.domain.model.TimetableSourceMode
import com.example.util.PrayerTimeUtils
import kotlinx.coroutines.flow.Flow

class TimetableRepository(
    private val timetableDao: TimetableDao,
    private val scraper: TimetableScraper,
    private val monthlyImageStore: MonthlyImageTimetableStore,
    private val preferencesRepository: UserPreferencesRepository? = null
) {

    @Volatile
    private var verifiedParserCacheVersion = false

    fun observeTimetable(dateIso: String): Flow<DailyTimetableEntity?> =
        timetableDao.observeByDate(dateIso)

    suspend fun getCachedTimetable(dateIso: String): DailyTimetableEntity? =
        timetableDao.getByDate(dateIso)

    suspend fun ensureTimetable(
        dateIso: String,
        todayIso: String,
        sourceMode: TimetableSourceMode,
        forceRefresh: Boolean = false
    ): DailyTimetableEntity? {
        invalidateStaleParserCacheOnce()

        val cached = timetableDao.getByDate(dateIso)
        if (!forceRefresh && cached != null) {
            val cachedIsImage = cached.sourceLabel.startsWith("Timetable Image", ignoreCase = true)
            val cachedIsAlAdhan = cached.sourceLabel.contains("AlAdhan", ignoreCase = true)
            val cachedIsTopTier = cached.sourceLabel.equals("Birmingham Central Mosque", ignoreCase = true) ||
                cached.sourceLabel.startsWith("Masjid 24/7", ignoreCase = true)
            val validImageExists = monthlyImageStore.hasValidNonExpiredForDate(dateIso, todayIso)

            val isStaleMode = when (sourceMode) {
                TimetableSourceMode.ALADHAN_ONLY -> !cachedIsAlAdhan
                TimetableSourceMode.MOSQUE_WITH_FALLBACK -> {
                    (cachedIsImage && !validImageExists) || (cachedIsAlAdhan && validImageExists)
                }
            }
            val ttlMillis = if (cachedIsTopTier || cachedIsImage || sourceMode == TimetableSourceMode.ALADHAN_ONLY) {
                6 * 60 * 60 * 1000L
            } else {
                // Retry Tier 1 & Tier 2 quickly when currently on a lower-priority mirror or AlAdhan fallback
                30 * 60 * 1000L
            }
            val ageMillis = System.currentTimeMillis() - cached.fetchedAtMillis
            if (!isStaleMode && ageMillis < ttlMillis) {
                return cached
            }
        }

        val fetched: DailyTimetableEntity? = when (sourceMode) {
            TimetableSourceMode.MOSQUE_WITH_FALLBACK -> {
                // 1) Birmingham Central Mosque website
                scraper.fetchFromBirminghamCentralMosque(dateIso, todayIso)
                    // 2) Secondary Birmingham Central Mosque timetable sites (Masjid 24/7, etc.)
                    ?: scraper.fetchFromSecondaryWebsite(dateIso, todayIso)
                    // 3) Timetable Image (monthly backup, expires at end of its month)
                    ?: monthlyImageStore.getValidForDate(dateIso, todayIso)
                    // 4) AlAdhan API
                    ?: scraper.fetchFromAlAdhan(dateIso)
            }
            TimetableSourceMode.ALADHAN_ONLY -> {
                scraper.fetchFromAlAdhan(dateIso)
            }
        }

        if (fetched != null) {
            timetableDao.upsert(fetched)
            return fetched
        }

        if (cached != null &&
            cached.sourceLabel.startsWith("Timetable Image", ignoreCase = true) &&
            !monthlyImageStore.hasValidNonExpiredForDate(dateIso, todayIso)
        ) {
            return null
        }

        return cached
    }

    suspend fun prefetchSurroundingDays(
        todayIso: String,
        sourceMode: TimetableSourceMode
    ) {
        for (offset in 1..2) {
            val targetIso = PrayerTimeUtils.addDaysIso(todayIso, offset)
            val cached = timetableDao.getByDate(targetIso)
            if (cached == null || !cached.sourceLabel.equals("Birmingham Central Mosque", ignoreCase = true)) {
                ensureTimetable(targetIso, todayIso, sourceMode, forceRefresh = false)
            }
        }
    }

    private suspend fun invalidateStaleParserCacheOnce() {
        if (verifiedParserCacheVersion) return
        val prefsRepo = preferencesRepository ?: run {
            verifiedParserCacheVersion = true
            return
        }
        val savedVersion = prefsRepo.getTimetableParserVersion()
        if (savedVersion < CURRENT_PARSER_VERSION) {
            timetableDao.clearAll()
            prefsRepo.setTimetableParserVersion(CURRENT_PARSER_VERSION)
        }
        verifiedParserCacheVersion = true
    }

    companion object {
        private const val CURRENT_PARSER_VERSION = 3
    }
}
