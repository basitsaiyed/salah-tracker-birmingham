package com.example.notifications

import com.example.SalahTrackerApp
import com.example.util.PrayerTimeUtils
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class SalahFirebaseMessagingService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val app = applicationContext as? SalahTrackerApp ?: return
        serviceScope.launch {
            val prefs = app.userPreferencesRepository.preferencesFlow.first()
            app.fcmPushManager.onTokenRefreshed(token, prefs)
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val app = applicationContext as? SalahTrackerApp ?: return

        runBlocking(Dispatchers.IO) {
            val prefs = app.userPreferencesRepository.preferencesFlow.first()
            val parsed = FcmSalahPayloadParser.parse(message.data)

            if (parsed == null) {
                // Support direct Firebase Console Composer test notifications gracefully
                val notifTitle = message.notification?.title ?: message.data["title"]
                val notifBody = message.notification?.body ?: message.data["body"]
                if (!notifTitle.isNullOrBlank() && PrayerNotificationHelper.hasNotificationPermission(applicationContext)) {
                    val pushId = (System.currentTimeMillis() % 10000L).toInt() + 8000
                    PrayerNotificationHelper.showPrayerNotification(
                        context = applicationContext,
                        notificationId = pushId,
                        channelId = PrayerNotificationHelper.CHANNEL_START,
                        title = notifTitle,
                        body = notifBody ?: "Birmingham Central Mosque"
                    )
                    app.fcmPushManager.recordIncomingPush(notifTitle)
                }
                return@runBlocking
            }

            // Cache pushed daily mosque times locally so Today screen stays current offline too
            parsed.embeddedTimetable?.let { timetableEntity ->
                runCatching { app.database.timetableDao().upsert(timetableEntity) }
            }

            if (!PrayerNotificationHelper.hasNotificationPermission(applicationContext)) {
                return@runBlocking
            }

            val isEnding = parsed.alertType == PrayerNotificationScheduler.ALERT_ENDING_SOON
            val enabledByUser = if (isEnding) prefs.notifyEndingSoon else prefs.notifyPrayerStart
            if (!enabledByUser) {
                return@runBlocking
            }

            val nowMillis = System.currentTimeMillis()
            val fallbackEndMillis = if (parsed.end24.isNotBlank()) {
                PrayerTimeUtils.epochMillisForDateAndTime(parsed.dateIso, parsed.end24, prefs.useBirminghamClock) ?: 0L
            } else 0L
            val effectiveEndMillis = if (parsed.endMillis > 0L) parsed.endMillis else fallbackEndMillis

            val windowExpired = effectiveEndMillis > 0L && nowMillis >= effectiveEndMillis
            if (windowExpired) {
                PrayerNotificationHelper.markAlertDispatched(
                    applicationContext,
                    parsed.dateIso,
                    parsed.prayer.name,
                    parsed.alertType
                )
                return@runBlocking
            }

            if (PrayerNotificationHelper.wasAlertDispatched(
                    applicationContext,
                    parsed.dateIso,
                    parsed.prayer.name,
                    parsed.alertType
                )
            ) {
                return@runBlocking
            }

            if (isEnding) {
                val alreadyPrayed = app.trackerRepository.isPrayerCompleted(parsed.dateIso, parsed.prayer.name)
                if (alreadyPrayed) {
                    PrayerNotificationHelper.markAlertDispatched(
                        applicationContext,
                        parsed.dateIso,
                        parsed.prayer.name,
                        parsed.alertType
                    )
                    return@runBlocking
                }
            }

            val displayStart = if (parsed.start24.isNotBlank()) {
                PrayerTimeUtils.formatTimeDisplay(parsed.start24, prefs.use24HourFormat)
            } else ""
            val displayJamaat = if (parsed.jamaat24.isNotBlank()) {
                PrayerTimeUtils.formatTimeDisplay(parsed.jamaat24, prefs.use24HourFormat)
            } else ""
            val displayEnd = if (parsed.end24.isNotBlank()) {
                PrayerTimeUtils.formatTimeDisplay(parsed.end24, prefs.use24HourFormat)
            } else ""

            val title: String
            val body: String
            val channelId: String

            if (isEnding) {
                val dynamicTitle = PrayerNotificationScheduler.formatEndingSoonTitle(
                    prayerDisplayName = parsed.prayer.displayName,
                    endMillis = effectiveEndMillis,
                    nowMillis = nowMillis
                ) ?: return@runBlocking

                title = dynamicTitle
                body = buildString {
                    append("${parsed.prayer.displayName} ends")
                    if (displayEnd.isNotBlank()) append(" at $displayEnd")
                    if (parsed.endLabel.isNotBlank()) append(" (${parsed.endLabel})")
                }
                channelId = PrayerNotificationHelper.CHANNEL_ENDING
            } else {
                title = "${parsed.prayer.displayName} Prayer Begins"
                body = buildString {
                    append(parsed.prayer.displayName)
                    if (displayStart.isNotBlank()) append(" begins at $displayStart") else append(" begins now")
                    if (displayJamaat.isNotBlank()) append(" · Jama'at at $displayJamaat")
                }
                channelId = PrayerNotificationHelper.CHANNEL_START
            }

            PrayerNotificationHelper.markAlertDispatched(
                applicationContext,
                parsed.dateIso,
                parsed.prayer.name,
                parsed.alertType
            )

            val notifId = PrayerNotificationScheduler.computeNotificationId(
                parsed.dateIso,
                parsed.prayer,
                parsed.alertType
            )
            PrayerNotificationHelper.showPrayerNotification(
                context = applicationContext,
                notificationId = notifId,
                channelId = channelId,
                title = title,
                body = body
            )
            app.fcmPushManager.recordIncomingPush(title, nowMillis)
        }
    }
}
