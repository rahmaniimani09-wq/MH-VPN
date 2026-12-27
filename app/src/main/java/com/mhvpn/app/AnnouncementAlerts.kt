package com.mhvpn.app

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver as AndroidBroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZonedDateTime

object AnnouncementAlertManager {
    const val ACTION_DELIVER_PENDING = "com.mhvpn.app.action.DELIVER_PENDING_ANNOUNCEMENTS"

    private const val PREFERENCES = "mh_vpn_announcements"
    private const val KEY_NOTIFICATIONS_ENABLED = "notifications_enabled_v1"
    private const val KEY_QUIET_HOURS_ENABLED = "quiet_hours_enabled_v1"
    private const val KEY_QUIET_HOURS_START_MINUTE = "quiet_hours_start_minute_v1"
    private const val KEY_QUIET_HOURS_END_MINUTE = "quiet_hours_end_minute_v1"
    private const val KEY_PENDING_ANNOUNCEMENTS = "pending_alerts_v1"
    private const val CHANNEL_ID = "mh_vpn_announcements"
    private const val ALARM_REQUEST_CODE = 7234
    private const val NOTIFICATION_ID = 1
    private const val EXTRA_ANNOUNCEMENT_ID = "announcement_id"
    private const val EXTRA_ANNOUNCEMENT_TITLE = "announcement_title"
    private const val EXTRA_ANNOUNCEMENT_BODY = "announcement_body"
    private const val EXTRA_ANNOUNCEMENT_PUBLISHED_AT = "announcement_published_at"

    private val lock = Any()

    data class QuietHours(
        val enabled: Boolean,
        val startMinute: Int,
        val endMinute: Int
    )

    fun areNotificationsEnabled(context: Context): Boolean = preferences(context)
        .getBoolean(KEY_NOTIFICATIONS_ENABLED, true)

    fun setNotificationsEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(KEY_NOTIFICATIONS_ENABLED, enabled).commit()
        synchronized(lock) {
            if (enabled) {
                deliverPendingLocked(context.applicationContext)
            } else {
                clearPending(context)
                cancelAlarm(context)
            }
        }
    }

    fun quietHours(context: Context): QuietHours {
        val prefs = preferences(context)
        return QuietHours(
            enabled = prefs.getBoolean(KEY_QUIET_HOURS_ENABLED, false),
            startMinute = prefs.getInt(KEY_QUIET_HOURS_START_MINUTE, 22 * 60).coerceIn(0, 1439),
            endMinute = prefs.getInt(KEY_QUIET_HOURS_END_MINUTE, 8 * 60).coerceIn(0, 1439)
        )
    }

    fun setQuietHoursEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(KEY_QUIET_HOURS_ENABLED, enabled).commit()
        synchronized(lock) { deliverPendingLocked(context.applicationContext) }
    }

    fun setQuietHoursTimes(context: Context, startMinute: Int, endMinute: Int) {
        preferences(context).edit()
            .putInt(KEY_QUIET_HOURS_START_MINUTE, startMinute.coerceIn(0, 1439))
            .putInt(KEY_QUIET_HOURS_END_MINUTE, endMinute.coerceIn(0, 1439))
            .commit()
        synchronized(lock) { deliverPendingLocked(context.applicationContext) }
    }

    fun postOrQueue(context: Context, announcements: List<AnnouncementsClient.Announcement>) {
        val app = context.applicationContext
        synchronized(lock) {
            if (!areNotificationsEnabled(app)) {
                clearPending(app)
                cancelAlarm(app)
                return
            }
            if (!canPostNotifications(app)) {
                clearPending(app)
                cancelAlarm(app)
                return
            }
            val pending = readPending(app)
            val combined = mergeAnnouncements(pending + announcements)
            if (combined.isEmpty()) {
                cancelAlarm(app)
                return
            }
            val quietHours = quietHours(app)
            val now = ZonedDateTime.now()
            if (isQuietNow(quietHours, now)) {
                savePending(app, combined)
                scheduleAtQuietEnd(app, quietHours, now)
            } else {
                cancelAlarm(app)
                clearPending(app)
                postNotifications(app, combined)
            }
        }
    }

    fun deliverPendingIfReady(context: Context) {
        synchronized(lock) { deliverPendingLocked(context.applicationContext) }
    }

    private fun deliverPendingLocked(context: Context) {
        val pending = readPending(context)
        if (pending.isEmpty()) {
            cancelAlarm(context)
            return
        }
        if (!areNotificationsEnabled(context) || !canPostNotifications(context)) {
            clearPending(context)
            cancelAlarm(context)
            return
        }
        val quietHours = quietHours(context)
        val now = ZonedDateTime.now()
        if (isQuietNow(quietHours, now)) {
            scheduleAtQuietEnd(context, quietHours, now)
            return
        }
        cancelAlarm(context)
        clearPending(context)
        postNotifications(context, pending)
    }

    private fun preferences(context: Context) =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    private fun mergeAnnouncements(
        announcements: List<AnnouncementsClient.Announcement>
    ): List<AnnouncementsClient.Announcement> {
        val byId = linkedMapOf<String, AnnouncementsClient.Announcement>()
        announcements.forEach { byId[it.id] = it }
        return byId.values.toList()
    }

    private fun readPending(context: Context): List<AnnouncementsClient.Announcement> {
        val raw = preferences(context).getString(KEY_PENDING_ANNOUNCEMENTS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val row = array.optJSONObject(index) ?: continue
                    val id = row.optString("id", "").trim()
                    val title = row.optString("title", "").trim()
                    val body = row.optString("body", "").trim()
                    val publishedAt = row.optString("published_at", "")
                    if (id.isNotEmpty() && title.isNotEmpty() && body.isNotEmpty()) {
                        add(AnnouncementsClient.Announcement(id, title, body, publishedAt))
                    }
                }
            }
        }.getOrElse {
            preferences(context).edit().remove(KEY_PENDING_ANNOUNCEMENTS).commit()
            emptyList()
        }
    }

    private fun savePending(context: Context, announcements: List<AnnouncementsClient.Announcement>) {
        val array = JSONArray()
        announcements.forEach { item ->
            array.put(JSONObject()
                .put("id", item.id)
                .put("title", item.title)
                .put("body", item.body)
                .put("published_at", item.publishedAt))
        }
        preferences(context).edit().putString(KEY_PENDING_ANNOUNCEMENTS, array.toString()).commit()
    }

    private fun clearPending(context: Context) {
        preferences(context).edit().remove(KEY_PENDING_ANNOUNCEMENTS).commit()
    }

    private fun isQuietNow(quietHours: QuietHours, now: ZonedDateTime): Boolean {
        if (!quietHours.enabled || quietHours.startMinute == quietHours.endMinute) return false
        val currentMinute = now.hour * 60 + now.minute
        return if (quietHours.startMinute < quietHours.endMinute) {
            currentMinute >= quietHours.startMinute && currentMinute < quietHours.endMinute
        } else {
            currentMinute >= quietHours.startMinute || currentMinute < quietHours.endMinute
        }
    }

    private fun scheduleAtQuietEnd(
        context: Context,
        quietHours: QuietHours,
        now: ZonedDateTime
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val currentMinute = now.hour * 60 + now.minute
        val endDate = if (
            quietHours.startMinute > quietHours.endMinute && currentMinute >= quietHours.startMinute
        ) {
            now.toLocalDate().plusDays(1)
        } else {
            now.toLocalDate()
        }
        val endTime = endDate.atTime(quietHours.endMinute / 60, quietHours.endMinute % 60)
            .atZone(now.zone)
        runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                endTime.toInstant().toEpochMilli(),
                alarmPendingIntent(context)
            )
        }
    }

    private fun alarmPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, AnnouncementQuietHoursReceiver::class.java).apply {
            action = ACTION_DELIVER_PENDING
        }
        return PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelAlarm(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = alarmPendingIntent(context)
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        ensureNotificationChannel(context)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!manager.areNotificationsEnabled()) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "اعلان‌های MH VPN",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "اعلان‌های تازه منتشرشده در MH VPN"
            }
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun postNotifications(context: Context, announcements: List<AnnouncementsClient.Announcement>) {
        val notificationManager = context.getSystemService(NotificationManager::class.java) ?: return
        announcements.forEach { item ->
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                data = Uri.parse("mhvpn://announcement/${Uri.encode(item.id)}")
                putExtra(EXTRA_ANNOUNCEMENT_ID, item.id)
                putExtra(EXTRA_ANNOUNCEMENT_TITLE, item.title)
                putExtra(EXTRA_ANNOUNCEMENT_BODY, item.body)
                putExtra(EXTRA_ANNOUNCEMENT_PUBLISHED_AT, item.publishedAt)
            }
            val contentIntent = PendingIntent.getActivity(
                context,
                item.id.hashCode(),
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(item.title)
                .setContentText(item.body)
                .setSubText("MH VPN")
                .setStyle(NotificationCompat.BigTextStyle().bigText(item.body))
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .setAutoCancel(true)
                .setContentIntent(contentIntent)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            runCatching { notificationManager.notify(item.id, NOTIFICATION_ID, notification) }
        }
    }
}

class AnnouncementQuietHoursReceiver : AndroidBroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            AnnouncementAlertManager.ACTION_DELIVER_PENDING,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> AnnouncementAlertManager.deliverPendingIfReady(context)
        }
    }
}
