package com.example.notifications

import android.content.Context
import com.example.data.local.DailyTimetableEntity
import com.example.domain.model.PrayerType
import com.example.domain.model.UserPreferences
import com.example.util.PrayerTimeUtils
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class FcmPushStatus(
    val isConfigured: Boolean = false,
    val fcmToken: String = "",
    val subscribedStartTopic: Boolean = false,
    val subscribedEndingTopic: Boolean = false,
    val lastPushReceivedAtMillis: Long = 0L,
    val lastPushSummary: String = "",
    val isSyncing: Boolean = false,
    val errorMessage: String? = null
)

data class ParsedFcmSalahAlert(
    val dateIso: String,
    val prayer: PrayerType,
    val alertType: String,
    val start24: String,
    val jamaat24: String,
    val end24: String,
    val endMillis: Long,
    val endLabel: String,
    val sourceLabel: String,
    val embeddedTimetable: DailyTimetableEntity?
)

object FcmSalahPayloadParser {

    fun parse(data: Map<String, String>): ParsedFcmSalahAlert? {
        val type = data["type"]?.trim().orEmpty()
        if (type.isNotEmpty() && type != "SALAH_ALERT") return null

        val dateIso = data["dateIso"]?.trim()?.takeIf { it.matches(Regex("""\d{4}-\d{2}-\d{2}""")) } ?: return null
        val prayer = data["prayer"]?.let { PrayerType.fromName(it) } ?: return null
        val alertType = data["alertType"]?.trim()?.uppercase()?.takeIf {
            it == PrayerNotificationScheduler.ALERT_START || it == PrayerNotificationScheduler.ALERT_ENDING_SOON
        } ?: return null

        val start24 = data["start24"]?.trim()?.takeIf { PrayerTimeUtils.parseMinutesOfDay(it) != null } ?: ""
        val jamaat24 = data["jamaat24"]?.trim()?.takeIf { PrayerTimeUtils.parseMinutesOfDay(it) != null } ?: start24
        val end24 = data["end24"]?.trim()?.takeIf { PrayerTimeUtils.parseMinutesOfDay(it) != null } ?: ""
        val endMillis = data["endMillis"]?.trim()?.toLongOrNull() ?: 0L
        val endLabel = data["endLabel"]?.trim().orEmpty()
        val sourceLabel = data["sourceLabel"]?.trim().orEmpty().ifBlank { "Birmingham Central Mosque (FCM)" }

        val embeddedTimetable = parseEmbeddedTimetable(data, dateIso, sourceLabel)

        return ParsedFcmSalahAlert(
            dateIso = dateIso,
            prayer = prayer,
            alertType = alertType,
            start24 = start24,
            jamaat24 = jamaat24,
            end24 = end24,
            endMillis = endMillis,
            endLabel = endLabel,
            sourceLabel = sourceLabel,
            embeddedTimetable = embeddedTimetable
        )
    }

    private fun parseEmbeddedTimetable(
        data: Map<String, String>,
        dateIso: String,
        sourceLabel: String
    ): DailyTimetableEntity? {
        val fajrStart = data["fajrStart"]?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val sunrise = data["sunrise"]?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val dhuhrStart = data["dhuhrStart"]?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val asrStart = data["asrStart"]?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val maghribStart = data["maghribStart"]?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val ishaStart = data["ishaStart"]?.trim()?.takeIf { it.isNotBlank() } ?: return null

        return DailyTimetableEntity(
            dateIso = dateIso,
            fajrStart = fajrStart,
            fajrJamaat = data["fajrJamaat"]?.trim()?.takeIf { it.isNotBlank() }
                ?: PrayerTimeUtils.defaultJamaatFromStart(fajrStart, PrayerType.FAJR),
            sunrise = sunrise,
            dhuhrStart = dhuhrStart,
            dhuhrJamaat = data["dhuhrJamaat"]?.trim()?.takeIf { it.isNotBlank() }
                ?: PrayerTimeUtils.defaultJamaatFromStart(dhuhrStart, PrayerType.DHUHR),
            asrStart = asrStart,
            asrJamaat = data["asrJamaat"]?.trim()?.takeIf { it.isNotBlank() }
                ?: PrayerTimeUtils.defaultJamaatFromStart(asrStart, PrayerType.ASR),
            maghribStart = maghribStart,
            maghribJamaat = data["maghribJamaat"]?.trim()?.takeIf { it.isNotBlank() }
                ?: PrayerTimeUtils.defaultJamaatFromStart(maghribStart, PrayerType.MAGHRIB),
            ishaStart = ishaStart,
            ishaJamaat = data["ishaJamaat"]?.trim()?.takeIf { it.isNotBlank() }
                ?: PrayerTimeUtils.defaultJamaatFromStart(ishaStart, PrayerType.ISHA),
            hijriDate = data["hijriDate"]?.trim().orEmpty().ifBlank {
                PrayerTimeUtils.computeLocalHijriDate(dateIso)
            },
            sourceLabel = sourceLabel,
            fetchedAtMillis = System.currentTimeMillis()
        )
    }
}

class FcmPushManager(private val context: Context) {

    companion object {
        const val TOPIC_START = "bhm_salah_start"
        const val TOPIC_ENDING = "bhm_salah_ending_20m"

        private const val PREFS_FCM = "salah_fcm_state"
        private const val KEY_TOKEN = "fcm_token"
        private const val KEY_SUB_START = "sub_start_topic"
        private const val KEY_SUB_ENDING = "sub_ending_topic"
        private const val KEY_LAST_PUSH_MILLIS = "last_push_millis"
        private const val KEY_LAST_PUSH_SUMMARY = "last_push_summary"
    }

    private val prefsStore by lazy {
        context.getSharedPreferences(PREFS_FCM, Context.MODE_PRIVATE)
    }

    private val _statusFlow = MutableStateFlow(loadPersistedStatus())
    val statusFlow: StateFlow<FcmPushStatus> = _statusFlow.asStateFlow()

    fun isFirebaseConfigured(): Boolean {
        return runCatching {
            if (FirebaseApp.getApps(context).isNotEmpty()) {
                true
            } else {
                val options = FirebaseOptions.fromResource(context)
                if (options != null) {
                    FirebaseApp.initializeApp(context, options) != null
                } else {
                    false
                }
            }
        }.getOrDefault(false)
    }

    suspend fun syncPreferencesAndToken(prefs: UserPreferences) {
        val current = loadPersistedStatus()
        if (!isFirebaseConfigured()) {
            _statusFlow.value = current.copy(
                isConfigured = false,
                subscribedStartTopic = false,
                subscribedEndingTopic = false,
                isSyncing = false,
                errorMessage = null
            )
            return
        }

        _statusFlow.value = current.copy(isConfigured = true, isSyncing = true, errorMessage = null)

        var errorMsg: String? = null
        val token = fetchTokenSafe() ?: current.fcmToken
        if (token.isNotBlank()) {
            prefsStore.edit().putString(KEY_TOKEN, token).apply()
        } else {
            errorMsg = "Waiting for Play Services to issue an FCM token."
        }

        val startOk = updateTopicSubscription(TOPIC_START, subscribe = prefs.notifyPrayerStart)
        val endingOk = updateTopicSubscription(TOPIC_ENDING, subscribe = prefs.notifyEndingSoon)

        val finalStart = if (startOk) prefs.notifyPrayerStart else current.subscribedStartTopic
        val finalEnding = if (endingOk) prefs.notifyEndingSoon else current.subscribedEndingTopic
        if (!startOk || !endingOk) {
            errorMsg = errorMsg ?: "Could not update FCM topics. Check internet connection."
        }

        prefsStore.edit()
            .putBoolean(KEY_SUB_START, finalStart)
            .putBoolean(KEY_SUB_ENDING, finalEnding)
            .apply()

        _statusFlow.value = loadPersistedStatus().copy(
            isConfigured = true,
            fcmToken = token,
            subscribedStartTopic = finalStart,
            subscribedEndingTopic = finalEnding,
            isSyncing = false,
            errorMessage = errorMsg
        )
    }

    suspend fun onTokenRefreshed(newToken: String, prefs: UserPreferences) {
        if (newToken.isNotBlank()) {
            prefsStore.edit().putString(KEY_TOKEN, newToken).apply()
        }
        syncPreferencesAndToken(prefs)
    }

    fun recordIncomingPush(summary: String, timestampMillis: Long = System.currentTimeMillis()) {
        prefsStore.edit()
            .putLong(KEY_LAST_PUSH_MILLIS, timestampMillis)
            .putString(KEY_LAST_PUSH_SUMMARY, summary)
            .apply()
        _statusFlow.value = _statusFlow.value.copy(
            isConfigured = isFirebaseConfigured(),
            lastPushReceivedAtMillis = timestampMillis,
            lastPushSummary = summary
        )
    }

    private fun loadPersistedStatus(): FcmPushStatus {
        val configured = isFirebaseConfigured()
        return FcmPushStatus(
            isConfigured = configured,
            fcmToken = prefsStore.getString(KEY_TOKEN, "").orEmpty(),
            subscribedStartTopic = configured && prefsStore.getBoolean(KEY_SUB_START, false),
            subscribedEndingTopic = configured && prefsStore.getBoolean(KEY_SUB_ENDING, false),
            lastPushReceivedAtMillis = prefsStore.getLong(KEY_LAST_PUSH_MILLIS, 0L),
            lastPushSummary = prefsStore.getString(KEY_LAST_PUSH_SUMMARY, "").orEmpty()
        )
    }

    private suspend fun fetchTokenSafe(): String? = suspendCancellableCoroutine { cont ->
        runCatching {
            FirebaseMessaging.getInstance().token
                .addOnCompleteListener { task ->
                    if (cont.isActive) {
                        val token = if (task.isSuccessful) task.result?.trim().takeIf { !it.isNullOrBlank() } else null
                        cont.resume(token)
                    }
                }
        }.onFailure {
            if (cont.isActive) cont.resume(null)
        }
    }

    private suspend fun updateTopicSubscription(topic: String, subscribe: Boolean): Boolean =
        suspendCancellableCoroutine { cont ->
            runCatching {
                val messaging = FirebaseMessaging.getInstance()
                val task = if (subscribe) messaging.subscribeToTopic(topic) else messaging.unsubscribeFromTopic(topic)
                task.addOnCompleteListener { result ->
                    if (cont.isActive) cont.resume(result.isSuccessful)
                }
            }.onFailure {
                if (cont.isActive) cont.resume(false)
            }
        }
}
