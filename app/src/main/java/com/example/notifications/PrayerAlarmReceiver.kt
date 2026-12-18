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

class PrayerAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val prayerName = intent.getStringExtra(PrayerNotificationScheduler.EXTRA_PRAYER_NAME) ?: return
        val prayerDisplay = intent.getStringExtra(PrayerNotificationScheduler.EXTRA_PRAYER_DISPLAY) ?: prayerName
        val dateIso = intent.getStringExtra(PrayerNotificationScheduler.EXTRA_DATE_ISO) ?: return
        val alertType = intent.getStringExtra(PrayerNotificationScheduler.EXTRA_ALERT_TYPE) ?: return
        val title = intent.getStringExtra(PrayerNotificationScheduler.EXTRA_TITLE) ?: return
        val body = intent.getStringExtra(PrayerNotificationScheduler.EXTRA_BODY) ?: return
        val notifId = intent.getIntExtra(PrayerNotificationScheduler.EXTRA_NOTIF_ID, 2000)
        val endMillis = intent.getLongExtra(PrayerNotificationScheduler.EXTRA_END_MILLIS, 0L)

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "SalahTracker:PrayerAlarmWakeLock"
        ).apply {
            setReferenceCounted(false)
            acquire(15_000L)
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as SalahTrackerApp
                val nowMillis = System.currentTimeMillis()
                if (!PrayerNotificationHelper.wasAlertDispatched(context, dateIso, prayerName, alertType)) {
                    val windowExpired = endMillis > 0L && nowMillis >= endMillis
                    var shouldShow = !windowExpired
                    var effectiveTitle = title

                    if (shouldShow && alertType == PrayerNotificationScheduler.ALERT_ENDING_SOON) {
                        val completion = app.database.prayerCompletionDao().getOne(dateIso, prayerName)
                        if (completion?.isPrayed == true) {
                            shouldShow = false
                        } else {
                            val dynamicTitle = PrayerNotificationScheduler.formatEndingSoonTitle(
                                prayerDisplayName = prayerDisplay,
                                endMillis = endMillis,
                                nowMillis = nowMillis
                            )
                            if (dynamicTitle == null) {
                                shouldShow = false
                            } else {
                                effectiveTitle = dynamicTitle
                            }
                        }
                    }

                    PrayerNotificationHelper.markAlertDispatched(context, dateIso, prayerName, alertType)
                    if (shouldShow) {
                        val channel = if (alertType == PrayerNotificationScheduler.ALERT_ENDING_SOON) {
                            PrayerNotificationHelper.CHANNEL_ENDING
                        } else {
                            PrayerNotificationHelper.CHANNEL_START
                        }
                        PrayerNotificationHelper.showPrayerNotification(
                            context = context,
                            notificationId = notifId,
                            channelId = channel,
                            title = effectiveTitle,
                            body = body
                        )
                    }
                }

                // Keep upcoming alarms chained across days even if app stays in background
                val prefs = app.userPreferencesRepository.preferencesFlow.first()
                val todayIso = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)
                val upcoming = (0..2).mapNotNull { offset ->
                    app.timetableRepository.getCachedTimetable(PrayerTimeUtils.addDaysIso(todayIso, offset))
                }
                if (upcoming.isNotEmpty()) {
                    app.notificationScheduler.rescheduleForTimetables(upcoming, prefs)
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
