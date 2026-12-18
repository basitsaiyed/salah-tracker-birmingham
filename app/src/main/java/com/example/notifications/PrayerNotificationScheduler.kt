package com.example.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import com.example.MainActivity
import com.example.data.local.DailyTimetableEntity
import com.example.domain.model.PrayerType
import com.example.domain.model.UserPreferences
import com.example.util.PrayerTimeUtils
import java.util.Calendar

data class ScheduledPrayerAlert(
    val requestCode: Int,
    val dateIso: String,
    val prayer: PrayerType,
    val alertType: String,
    val triggerAtMillis: Long,
    val endMillis: Long,
    val displayTriggerTime: String,
    val title: String,
    val body: String
)

class PrayerNotificationScheduler(private val context: Context) {

    companion object {
        const val EXTRA_PRAYER_NAME = "extra_prayer_name"
        const val EXTRA_PRAYER_DISPLAY = "extra_prayer_display"
        const val EXTRA_DATE_ISO = "extra_date_iso"
        const val EXTRA_ALERT_TYPE = "extra_alert_type"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_BODY = "extra_body"
        const val EXTRA_NOTIF_ID = "extra_notif_id"
        const val EXTRA_END_MILLIS = "extra_end_millis"

        const val ALERT_START = "START"
        const val ALERT_ENDING_SOON = "ENDING_SOON"

        const val ENDING_LEAD_MILLIS = 20 * 60 * 1000L
        private const val FOREGROUND_GRACE_MILLIS = 2 * 60 * 1000L
        private const val SHOW_ALARM_REQUEST_CODE = 4201
        private const val DAILY_SYNC_REQUEST_CODE = 4202
        private const val PREFS_ALARMS = "salah_scheduled_alarms"
        private const val KEY_REQUEST_CODES = "scheduled_request_codes"

        fun computeNotificationId(dateIso: String, prayer: PrayerType, alertType: String): Int {
            val dayNum = dateIso.replace("-", "").toIntOrNull() ?: 0
            val typeOffset = if (alertType == ALERT_ENDING_SOON) 1 else 0
            return ((dayNum % 10000) * 10) + (prayer.order * 2) + typeOffset + 1000
        }

        fun formatEndingSoonTitle(prayerDisplayName: String, endMillis: Long, nowMillis: Long): String? {
            if (endMillis <= 0L) return "20 Minutes Left for $prayerDisplayName"
            val remainingMillis = endMillis - nowMillis
            if (remainingMillis <= 0L) return null
            val remainingMinutes = ((remainingMillis + 30_000L) / 60_000L).toInt().coerceAtLeast(1)
            return if (remainingMinutes >= 19) {
                "20 Minutes Left for $prayerDisplayName"
            } else {
                "$remainingMinutes Min Left for $prayerDisplayName"
            }
        }

        fun computeNextDailySyncMillis(
            dailySyncMinutes: Int,
            useBirminghamClock: Boolean,
            nowMillis: Long
        ): Long {
            val normalized = ((dailySyncMinutes % 1440) + 1440) % 1440
            val hour = normalized / 60
            val minute = normalized % 60
            val cal = Calendar.getInstance(PrayerTimeUtils.activeTimeZone(useBirminghamClock)).apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (cal.timeInMillis <= nowMillis + 15_000L) {
                cal.add(Calendar.DAY_OF_MONTH, 1)
            }
            return cal.timeInMillis
        }

        fun computeUpcomingAlerts(
            timetables: List<DailyTimetableEntity>,
            prefs: UserPreferences,
            nowMillis: Long
        ): List<ScheduledPrayerAlert> {
            if (!prefs.notifyPrayerStart && !prefs.notifyEndingSoon) return emptyList()

            val ordered = timetables
                .distinctBy { it.dateIso }
                .sortedBy { it.dateIso }

            val alerts = mutableListOf<ScheduledPrayerAlert>()
            ordered.forEachIndexed { dayIndex, timetable ->
                val nextDayFajr = ordered.getOrNull(dayIndex + 1)?.fajrStart ?: timetable.fajrStart
                val windows = buildWindows(
                    timetable = timetable,
                    nextDayFajr = nextDayFajr,
                    prefs = prefs
                )
                for (w in windows) {
                    if (prefs.notifyPrayerStart && w.startMillis != null && w.startMillis > nowMillis) {
                        alerts.add(
                            ScheduledPrayerAlert(
                                requestCode = computeNotificationId(timetable.dateIso, w.prayer, ALERT_START),
                                dateIso = timetable.dateIso,
                                prayer = w.prayer,
                                alertType = ALERT_START,
                                triggerAtMillis = w.startMillis,
                                endMillis = w.endMillis ?: 0L,
                                displayTriggerTime = w.displayStart,
                                title = "${w.prayer.displayName} Prayer Begins",
                                body = "${w.prayer.displayName} begins at ${w.displayStart} · Jama'at at ${w.displayJamaat}"
                            )
                        )
                    }

                    if (prefs.notifyEndingSoon && w.startMillis != null && w.endMillis != null) {
                        val endingTrigger = w.endMillis - ENDING_LEAD_MILLIS
                        if (endingTrigger > nowMillis && endingTrigger > w.startMillis) {
                            val triggerMins = PrayerTimeUtils.parseMinutesOfDay(w.endTime24)?.minus(20)
                            val displayTrigger = triggerMins?.let {
                                PrayerTimeUtils.formatTimeDisplay(
                                    PrayerTimeUtils.minutesToTime24(it),
                                    prefs.use24HourFormat
                                )
                            } ?: w.displayEnd
                            alerts.add(
                                ScheduledPrayerAlert(
                                    requestCode = computeNotificationId(timetable.dateIso, w.prayer, ALERT_ENDING_SOON),
                                    dateIso = timetable.dateIso,
                                    prayer = w.prayer,
                                    alertType = ALERT_ENDING_SOON,
                                    triggerAtMillis = endingTrigger,
                                    endMillis = w.endMillis,
                                    displayTriggerTime = displayTrigger,
                                    title = "20 Minutes Left for ${w.prayer.displayName}",
                                    body = "${w.prayer.displayName} ends at ${w.displayEnd} (${w.endLabel})"
                                )
                            )
                        }
                    }
                }
            }
            return alerts.sortedBy { it.triggerAtMillis }
        }

        private fun buildWindows(
            timetable: DailyTimetableEntity,
            nextDayFajr: String,
            prefs: UserPreferences
        ): List<ComputedWindow> {
            val nextDayIso = PrayerTimeUtils.addDaysIso(timetable.dateIso, 1)
            val specs = listOf(
                Triple(PrayerType.FAJR, timetable.fajrStart to timetable.fajrJamaat, Pair(timetable.dateIso, timetable.sunrise) to "Sunrise"),
                Triple(PrayerType.DHUHR, timetable.dhuhrStart to timetable.dhuhrJamaat, Pair(timetable.dateIso, timetable.asrStart) to "Asr"),
                Triple(PrayerType.ASR, timetable.asrStart to timetable.asrJamaat, Pair(timetable.dateIso, timetable.maghribStart) to "Maghrib"),
                Triple(PrayerType.MAGHRIB, timetable.maghribStart to timetable.maghribJamaat, Pair(timetable.dateIso, timetable.ishaStart) to "Isha"),
                Triple(PrayerType.ISHA, timetable.ishaStart to timetable.ishaJamaat, Pair(nextDayIso, nextDayFajr) to "Fajr")
            )
            return specs.map { (prayer, startAndJamaat, endAndLabel) ->
                val (start24, jamaat24) = startAndJamaat
                val (endPair, endLabel) = endAndLabel
                val (endDateIso, end24) = endPair
                ComputedWindow(
                    prayer = prayer,
                    startMillis = PrayerTimeUtils.epochMillisForDateAndTime(timetable.dateIso, start24, prefs.useBirminghamClock),
                    endMillis = PrayerTimeUtils.epochMillisForDateAndTime(endDateIso, end24, prefs.useBirminghamClock),
                    endTime24 = end24,
                    displayStart = PrayerTimeUtils.formatTimeDisplay(start24, prefs.use24HourFormat),
                    displayJamaat = PrayerTimeUtils.formatTimeDisplay(jamaat24, prefs.use24HourFormat),
                    displayEnd = PrayerTimeUtils.formatTimeDisplay(end24, prefs.use24HourFormat),
                    endLabel = endLabel
                )
            }
        }
    }

    private data class ComputedWindow(
        val prayer: PrayerType,
        val startMillis: Long?,
        val endMillis: Long?,
        val endTime24: String,
        val displayStart: String,
        val displayJamaat: String,
        val displayEnd: String,
        val endLabel: String
    )

    fun computeNotificationId(dateIso: String, prayer: PrayerType, alertType: String): Int =
        Companion.computeNotificationId(dateIso, prayer, alertType)

    fun canScheduleExactAlarms(): Boolean {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }

    fun isIgnoringBatteryOptimizations(): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun rescheduleForDays(
        todayTimetable: DailyTimetableEntity?,
        tomorrowTimetable: DailyTimetableEntity?,
        prefs: UserPreferences
    ) {
        rescheduleForTimetables(listOfNotNull(todayTimetable, tomorrowTimetable), prefs)
    }

    fun rescheduleForTimetables(
        timetables: List<DailyTimetableEntity>,
        prefs: UserPreferences
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        cancelAllScheduled(alarmManager)

        val nowMillis = System.currentTimeMillis()
        scheduleDailySyncAlarm(alarmManager, prefs, nowMillis)

        val alerts = computeUpcomingAlerts(
            timetables = timetables,
            prefs = prefs,
            nowMillis = nowMillis
        )
        if (alerts.isEmpty()) {
            context.getSharedPreferences(PREFS_ALARMS, Context.MODE_PRIVATE)
                .edit()
                .putStringSet(KEY_REQUEST_CODES, emptySet())
                .apply()
            return
        }

        val newRequestCodes = mutableSetOf<String>()
        for (alert in alerts) {
            scheduleExactOrInexact(
                alarmManager = alarmManager,
                requestCode = alert.requestCode,
                triggerAtMillis = alert.triggerAtMillis,
                endMillis = alert.endMillis,
                prayer = alert.prayer,
                dateIso = alert.dateIso,
                alertType = alert.alertType,
                title = alert.title,
                body = alert.body
            )
            newRequestCodes.add(alert.requestCode.toString())
        }

        context.getSharedPreferences(PREFS_ALARMS, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_REQUEST_CODES, newRequestCodes)
            .apply()
    }

    fun scheduleDailySyncAlarm(
        alarmManager: AlarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager,
        prefs: UserPreferences,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val syncIntent = Intent(context, DailySyncReceiver::class.java)
        val syncPendingIntent = PendingIntent.getBroadcast(
            context,
            DAILY_SYNC_REQUEST_CODE,
            syncIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(syncPendingIntent)

        if (!prefs.notifyPrayerStart && !prefs.notifyEndingSoon) return

        val triggerAtMillis = computeNextDailySyncMillis(
            dailySyncMinutes = prefs.dailySyncMinutes,
            useBirminghamClock = prefs.useBirminghamClock,
            nowMillis = nowMillis
        )

        if (canScheduleExactAlarms()) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, syncPendingIntent)
            } catch (_: SecurityException) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, syncPendingIntent)
            }
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, syncPendingIntent)
        }
    }

    /**
     * Ensures prayer start and 20-minute ending reminders fire immediately even while
     * the app is actively open on screen or reopened right as an alert boundary occurred.
     */
    suspend fun checkAndFireDueAlertsInForeground(
        todayTimetable: DailyTimetableEntity?,
        tomorrowTimetable: DailyTimetableEntity?,
        prefs: UserPreferences,
        isPrayerAlreadyPrayed: suspend (dateIso: String, prayerName: String) -> Boolean
    ) {
        if (todayTimetable == null) return
        if (!prefs.notifyPrayerStart && !prefs.notifyEndingSoon) return
        if (!PrayerNotificationHelper.hasNotificationPermission(context)) return

        val nowMillis = System.currentTimeMillis()
        val windowStart = nowMillis - FOREGROUND_GRACE_MILLIS
        val windows = buildWindows(
            timetable = todayTimetable,
            nextDayFajr = tomorrowTimetable?.fajrStart ?: todayTimetable.fajrStart,
            prefs = prefs
        )

        for (w in windows) {
            if (prefs.notifyPrayerStart && w.startMillis != null && w.startMillis in windowStart..nowMillis) {
                if (w.endMillis == null || nowMillis < w.endMillis) {
                    if (!PrayerNotificationHelper.wasAlertDispatched(context, todayTimetable.dateIso, w.prayer.name, ALERT_START)) {
                        PrayerNotificationHelper.markAlertDispatched(context, todayTimetable.dateIso, w.prayer.name, ALERT_START)
                        val notifId = computeNotificationId(todayTimetable.dateIso, w.prayer, ALERT_START)
                        PrayerNotificationHelper.showPrayerNotification(
                            context = context,
                            notificationId = notifId,
                            channelId = PrayerNotificationHelper.CHANNEL_START,
                            title = "${w.prayer.displayName} Prayer Begins",
                            body = "${w.prayer.displayName} begins at ${w.displayStart} · Jama'at at ${w.displayJamaat}"
                        )
                    }
                }
            }

            if (prefs.notifyEndingSoon && w.startMillis != null && w.endMillis != null) {
                val endingTrigger = w.endMillis - ENDING_LEAD_MILLIS
                if (endingTrigger > w.startMillis && endingTrigger in windowStart..nowMillis) {
                    if (!PrayerNotificationHelper.wasAlertDispatched(context, todayTimetable.dateIso, w.prayer.name, ALERT_ENDING_SOON)) {
                        val prayed = isPrayerAlreadyPrayed(todayTimetable.dateIso, w.prayer.name)
                        PrayerNotificationHelper.markAlertDispatched(context, todayTimetable.dateIso, w.prayer.name, ALERT_ENDING_SOON)
                        val dynamicTitle = formatEndingSoonTitle(w.prayer.displayName, w.endMillis, nowMillis)
                        if (!prayed && dynamicTitle != null) {
                            val notifId = computeNotificationId(todayTimetable.dateIso, w.prayer, ALERT_ENDING_SOON)
                            PrayerNotificationHelper.showPrayerNotification(
                                context = context,
                                notificationId = notifId,
                                channelId = PrayerNotificationHelper.CHANNEL_ENDING,
                                title = dynamicTitle,
                                body = "${w.prayer.displayName} ends at ${w.displayEnd} (${w.endLabel})"
                            )
                        }
                    }
                }
            }
        }
    }

    private fun scheduleExactOrInexact(
        alarmManager: AlarmManager,
        requestCode: Int,
        triggerAtMillis: Long,
        endMillis: Long,
        prayer: PrayerType,
        dateIso: String,
        alertType: String,
        title: String,
        body: String
    ) {
        val intent = Intent(context, PrayerAlarmReceiver::class.java).apply {
            putExtra(EXTRA_PRAYER_NAME, prayer.name)
            putExtra(EXTRA_PRAYER_DISPLAY, prayer.displayName)
            putExtra(EXTRA_DATE_ISO, dateIso)
            putExtra(EXTRA_ALERT_TYPE, alertType)
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_BODY, body)
            putExtra(EXTRA_NOTIF_ID, requestCode)
            putExtra(EXTRA_END_MILLIS, endMillis)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        if (canScheduleExactAlarms()) {
            try {
                val showIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val showPendingIntent = PendingIntent.getActivity(
                    context,
                    SHOW_ALARM_REQUEST_CODE,
                    showIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val info = AlarmManager.AlarmClockInfo(triggerAtMillis, showPendingIntent)
                alarmManager.setAlarmClock(info, pendingIntent)
            } catch (_: SecurityException) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            }
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        }
    }

    private fun cancelAllScheduled(alarmManager: AlarmManager) {
        val savedCodes = context.getSharedPreferences(PREFS_ALARMS, Context.MODE_PRIVATE)
            .getStringSet(KEY_REQUEST_CODES, emptySet())
            .orEmpty()
        savedCodes.mapNotNull { it.toIntOrNull() }.forEach { requestCode ->
            val intent = Intent(context, PrayerAlarmReceiver::class.java)
            val existing = PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (existing != null) {
                alarmManager.cancel(existing)
                existing.cancel()
            }
        }
    }
}
