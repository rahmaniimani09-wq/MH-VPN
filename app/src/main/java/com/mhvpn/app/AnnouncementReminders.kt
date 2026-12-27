package com.mhvpn.app

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

object AnnouncementReminderManager {
    const val ACTION_FIRE_REMINDER = "com.mhvpn.app.action.FIRE_ANNOUNCEMENT_REMINDER"

    private const val PREFERENCES = "mh_vpn_announcements"
    private const val KEY_REMINDERS = "saved_announcement_reminders_v1"
    private const val CHANNEL_ID = "mh_vpn_announcements"
    private const val EXTRA_ANNOUNCEMENT_ID = "announcement_id"
    private const val EXTRA_ANNOUNCEMENT_TITLE = "announcement_title"
    private const val EXTRA_ANNOUNCEMENT_BODY = "announcement_body"
    private const val EXTRA_ANNOUNCEMENT_PUBLISHED_AT = "announcement_published_at"
    private const val REMINDER_NOTIFICATION_TAG = "announcement_reminder"

    private val lock = Any()

    data class Reminder(
        val announcement: AnnouncementsClient.Announcement,
        val triggerAtMillis: Long
    )

    fun reminder(context: Context, announcementId: String): Reminder? = synchronized(lock) {
        readReminders(context.applicationContext)[announcementId]
    }

    fun schedule(
        context: Context,
        announcement: AnnouncementsClient.Announcement,
        triggerAtMillis: Long
    ): Boolean {
        val app = context.applicationContext
        if (announcement.id.isBlank() || triggerAtMillis <= System.currentTimeMillis() ||
            announcement.id !in AnnouncementsClient.savedIds(app)
        ) return false

        return synchronized(lock) {
            val reminders = readReminders(app)
            reminders[announcement.id] = Reminder(announcement, triggerAtMillis)
            saveReminders(app, reminders)
            if (scheduleAlarm(app, reminders.getValue(announcement.id))) {
                true
            } else {
                reminders.remove(announcement.id)
                saveReminders(app, reminders)
                false
            }
        }
    }

    fun cancel(context: Context, announcementId: String) {
        if (announcementId.isBlank()) return
        val app = context.applicationContext
        synchronized(lock) {
            cancelAlarm(app, announcementId)
            val reminders = readReminders(app)
            if (reminders.remove(announcementId) != null) saveReminders(app, reminders)
        }
    }

    fun rescheduleAll(context: Context) {
        val app = context.applicationContext
        val reminders = synchronized(lock) { readReminders(app).values.toList() }
        val savedIds = AnnouncementsClient.savedIds(app)
        reminders.forEach { reminder ->
            val id = reminder.announcement.id
            when {
                id !in savedIds -> cancel(app, id)
                reminder.triggerAtMillis <= System.currentTimeMillis() -> deliver(app, id)
                else -> synchronized(lock) { scheduleAlarm(app, reminder) }
            }
        }
    }

    fun deliver(context: Context, announcementId: String) {
        if (announcementId.isBlank()) return
        val app = context.applicationContext
        val reminder = synchronized(lock) {
            val reminders = readReminders(app)
            val dueReminder = reminders.remove(announcementId)
            if (dueReminder != null) saveReminders(app, reminders)
            cancelAlarm(app, announcementId)
            dueReminder
        } ?: return

        if (announcementId !in AnnouncementsClient.savedIds(app)) return
        postNotification(app, reminder.announcement)
    }

    private fun readReminders(context: Context): LinkedHashMap<String, Reminder> {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val raw = preferences.getString(KEY_REMINDERS, null) ?: return linkedMapOf()
        return runCatching {
            val reminders = linkedMapOf<String, Reminder>()
            val array = JSONArray(raw)
            for (index in 0 until array.length()) {
                val row = array.optJSONObject(index) ?: continue
                val id = row.optString("id", "").trim()
                val title = row.optString("title", "").trim()
                val body = row.optString("body", "").trim()
                val publishedAt = row.optString("published_at", "")
                val triggerAtMillis = row.optLong("trigger_at", 0L)
                if (id.isNotEmpty() && title.isNotEmpty() && body.isNotEmpty() && triggerAtMillis > 0L) {
                    val announcement = AnnouncementsClient.Announcement(id, title, body, publishedAt)
                    reminders[id] = Reminder(announcement, triggerAtMillis)
                }
            }
            reminders
        }.getOrElse {
            preferences.edit().remove(KEY_REMINDERS).commit()
            linkedMapOf()
        }
    }

    private fun saveReminders(context: Context, reminders: Map<String, Reminder>) {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        if (reminders.isEmpty()) {
            preferences.edit().remove(KEY_REMINDERS).commit()
            return
        }
        val array = JSONArray()
        reminders.values.forEach { reminder ->
            val item = reminder.announcement
            array.put(JSONObject()
                .put("id", item.id)
                .put("title", item.title)
                .put("body", item.body)
                .put("published_at", item.publishedAt)
                .put("trigger_at", reminder.triggerAtMillis))
        }
        preferences.edit().putString(KEY_REMINDERS, array.toString()).commit()
    }

    private fun scheduleAlarm(context: Context, reminder: Reminder): Boolean {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                reminder.triggerAtMillis,
                reminderPendingIntent(context, reminder.announcement.id)
            )
            true
        }.getOrDefault(false)
    }

    private fun cancelAlarm(context: Context, announcementId: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        alarmManager.cancel(reminderPendingIntent(context, announcementId))
    }

    private fun reminderPendingIntent(context: Context, announcementId: String): PendingIntent {
        val intent = Intent(context, AnnouncementReminderReceiver::class.java).apply {
            action = ACTION_FIRE_REMINDER
            data = Uri.parse("mhvpn://announcement-reminder/${Uri.encode(announcementId)}")
            putExtra(EXTRA_ANNOUNCEMENT_ID, announcementId)
        }
        return PendingIntent.getBroadcast(
            context,
            announcementId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun postNotification(context: Context, item: AnnouncementsClient.Announcement) {
        val notificationManager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        if (!notificationManager.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "اعلان‌های MH VPN",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "اعلان‌ها و یادآوری‌های MH VPN"
            }
            notificationManager.createNotificationChannel(channel)
            if (notificationManager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE) {
                return
            }
        }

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
            .setContentTitle("یادآوری: ${item.title}")
            .setContentText(item.body)
            .setSubText("MH VPN")
            .setStyle(NotificationCompat.BigTextStyle().bigText(item.body))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching { notificationManager.notify(REMINDER_NOTIFICATION_TAG, item.id.hashCode(), notification) }
    }
}

class AnnouncementReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            AnnouncementReminderManager.ACTION_FIRE_REMINDER -> {
                AnnouncementReminderManager.deliver(
                    context,
                    intent.getStringExtra("announcement_id").orEmpty()
                )
            }
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> AnnouncementReminderManager.rescheduleAll(context)
        }
    }
}
