package com.example.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.example.SalahTrackerApp
import com.example.util.PrayerTimeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Triggered once per day (e.g. 5:00 AM / 6:00 AM) to refresh the day's live mosque
 * timetable and pre-queue all prayer start and 20-minute ending alerts into AlarmManager.
 */
class DailySyncReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "SalahTracker:DailySyncWakeLock"
        ).apply {
            setReferenceCounted(false)
            acquire(25_000L)
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as SalahTrackerApp
                val prefs = app.userPreferencesRepository.preferencesFlow.first()
                val todayIso = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)

                // Fetch fresh live timetable for today + next 2 days under a strict timeout
                withTimeoutOrNull(20_000L) {
                    runCatching {
                        app.timetableRepository.ensureTimetable(
                            dateIso = todayIso,
                            todayIso = todayIso,
                            sourceMode = prefs.timetableSourceMode,
                            forceRefresh = false
                        )
                        app.timetableRepository.prefetchSurroundingDays(todayIso, prefs.timetableSourceMode)
                    }
                }

                val upcoming = (0..2).mapNotNull { offset ->
                    app.timetableRepository.getCachedTimetable(PrayerTimeUtils.addDaysIso(todayIso, offset))
                }
                if (upcoming.isNotEmpty()) {
                    app.notificationScheduler.rescheduleForTimetables(upcoming, prefs)
                } else {
                    app.notificationScheduler.scheduleDailySyncAlarm(prefs = prefs)
                }
            } finally {
                if (wakeLock.isHeld) {
                    wakeLock.release()
                }
                pendingResult.finish()
            }
        }
    }
}
