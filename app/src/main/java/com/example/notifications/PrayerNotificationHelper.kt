package com.example.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

object PrayerNotificationHelper {

    // Versioned channel IDs ensure upgraded installs pick up the custom Salah chimes & importance
    const val CHANNEL_START = "prayer_start_channel_v2"
    const val CHANNEL_ENDING = "prayer_ending_channel_v2"

    private const val LEGACY_CHANNEL_START = "prayer_start_channel"
    private const val LEGACY_CHANNEL_ENDING = "prayer_ending_channel"

    private const val PREFS_DISPATCHED = "salah_dispatched_alerts"
    private const val KEY_DISPATCHED_SET = "dispatched_keys"

    fun startSoundUri(context: Context): Uri =
        Uri.parse("${ContentResolver.SCHEME_ANDROID_RESOURCE}://${context.packageName}/${R.raw.salah_start_chime}")

    fun endingSoundUri(context: Context): Uri =
        Uri.parse("${ContentResolver.SCHEME_ANDROID_RESOURCE}://${context.packageName}/${R.raw.salah_ending_chime}")

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            // Remove legacy silent/default channels if present
            manager.deleteNotificationChannel(LEGACY_CHANNEL_START)
            manager.deleteNotificationChannel(LEGACY_CHANNEL_ENDING)

            val audioAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val startChannel = NotificationChannel(
                CHANNEL_START,
                context.getString(R.string.notif_channel_start_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.notif_channel_start_desc)
                setSound(startSoundUri(context), audioAttrs)
                enableVibration(true)
                vibrationPattern = longArrayOf(0L, 220L, 120L, 240L)
                enableLights(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setShowBadge(true)
            }

            val endingChannel = NotificationChannel(
                CHANNEL_ENDING,
                context.getString(R.string.notif_channel_ending_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.notif_channel_ending_desc)
                setSound(endingSoundUri(context), audioAttrs)
                enableVibration(true)
                vibrationPattern = longArrayOf(0L, 260L, 100L, 260L, 100L, 320L)
                enableLights(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setShowBadge(true)
            }

            manager.createNotificationChannel(startChannel)
            manager.createNotificationChannel(endingChannel)
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @Synchronized
    fun wasAlertDispatched(context: Context, dateIso: String, prayerName: String, alertType: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_DISPATCHED, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(KEY_DISPATCHED_SET, emptySet()) ?: emptySet()
        return set.contains("${dateIso}_${prayerName}_${alertType}")
    }

    @Synchronized
    fun markAlertDispatched(context: Context, dateIso: String, prayerName: String, alertType: String) {
        val prefs = context.getSharedPreferences(PREFS_DISPATCHED, Context.MODE_PRIVATE)
        val existing = prefs.getStringSet(KEY_DISPATCHED_SET, emptySet())?.toMutableSet() ?: mutableSetOf()
        val key = "${dateIso}_${prayerName}_${alertType}"
        existing.add(key)
        // Keep only the latest ~40 keys so preferences stay tiny
        val trimmed = if (existing.size > 40) existing.sortedDescending().take(40).toSet() else existing
        prefs.edit().putStringSet(KEY_DISPATCHED_SET, trimmed).apply()
    }

    fun showPrayerNotification(
        context: Context,
        notificationId: Int,
        channelId: String,
        title: String,
        body: String
    ) {
        if (!hasNotificationPermission(context)) return
        createChannels(context)

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val isEndingSoon = channelId == CHANNEL_ENDING
        val soundUri = if (isEndingSoon) endingSoundUri(context) else startSoundUri(context)
        val vibration = if (isEndingSoon) {
            longArrayOf(0L, 260L, 100L, 260L, 100L, 320L)
        } else {
            longArrayOf(0L, 220L, 120L, 240L)
        }

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSound(soundUri)
            .setVibrate(vibration)
            .setDefaults(NotificationCompat.DEFAULT_LIGHTS)
            .setOnlyAlertOnce(false)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            // Distinct group key ensures Start + 20-Min Ending appear as stacked separate notifications
            .setGroup("salah_alert_$notificationId")
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .build()

        NotificationManagerCompat.from(context).notify(notificationId, notification)
    }

    fun showTestNotifications(context: Context) {
        showPrayerNotification(
            context = context,
            notificationId = 9901,
            channelId = CHANNEL_START,
            title = "Asr Prayer Begins",
            body = "Asr begins now · Jama'at at 2:45 PM"
        )
        showPrayerNotification(
            context = context,
            notificationId = 9902,
            channelId = CHANNEL_ENDING,
            title = "20 Minutes Left for Asr",
            body = "Asr ends soon before Maghrib"
        )
    }
}
