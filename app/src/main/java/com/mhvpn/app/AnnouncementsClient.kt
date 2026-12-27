package com.mhvpn.app

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object AnnouncementsClient {
    private const val ENDPOINT = "https://mh-vpn-diagnostics-xuzn--preview.freemilk.app/api/announcements"
    private const val PREFS = "mh_vpn_announcements"
    private const val KEY_READ_IDS = "read_ids_v1"
    private const val KEY_CACHED_ANNOUNCEMENTS = "cached_announcements_v1"
    private const val KEY_SAVED_IDS = "saved_ids_v1"
    private const val KEY_SAVED_ANNOUNCEMENTS = "saved_announcements_v1"
    private const val KEY_HAS_OBSERVED_ANNOUNCEMENTS = "has_observed_announcements_v1"
    private const val KEY_OBSERVED_ANNOUNCEMENT_IDS = "observed_announcement_ids_v1"
    private val client = OkHttpClient.Builder()
        .callTimeout(12, TimeUnit.SECONDS)
        .build()
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "mh-vpn-announcements").apply { isDaemon = true }
    }
    private val savedAnnouncementsLock = Any()
    private val observedAnnouncementsLock = Any()
    private val uuidPattern = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    data class Announcement(
        val id: String,
        val title: String,
        val body: String,
        val publishedAt: String
    )

    fun fetch(
        context: Context,
        onComplete: (List<Announcement>?, List<Announcement>) -> Unit
    ) {
        val app = context.applicationContext
        executor.execute {
            val result = runCatching {
                val request = Request.Builder()
                    .url(ENDPOINT)
                    .get()
                    .header("Accept", "application/json")
                    .build()
                client.newCall(request).execute().use { response ->
                    check(response.isSuccessful) { "announcements_unavailable" }
                    val payload = JSONObject(response.body?.string().orEmpty())
                    val rows = payload.optJSONArray("announcements") ?: error("announcements_missing")
                    parseAnnouncements(rows)
                }
            }.getOrNull()
            val newlyObserved = if (result != null) {
                runCatching { recordSuccessfulFetch(app, result) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            if (result != null) {
                runCatching { updateSavedAnnouncementsFromFetch(app, result) }
                runCatching { saveCachedAnnouncements(app, result) }
            }
            onComplete(result, newlyObserved)
        }
    }

    private fun recordSuccessfulFetch(
        context: Context,
        announcements: List<Announcement>
    ): List<Announcement> = synchronized(observedAnnouncementsLock) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val fetchedIds = announcements.mapTo(linkedSetOf()) { it.id.lowercase() }
        if (!prefs.getBoolean(KEY_HAS_OBSERVED_ANNOUNCEMENTS, false)) {
            prefs.edit()
                .putStringSet(KEY_OBSERVED_ANNOUNCEMENT_IDS, HashSet(fetchedIds))
                .putBoolean(KEY_HAS_OBSERVED_ANNOUNCEMENTS, true)
                .commit()
            return@synchronized emptyList()
        }

        val observedIds = HashSet(
            prefs.getStringSet(KEY_OBSERVED_ANNOUNCEMENT_IDS, emptySet()) ?: emptySet()
        )
        val newlyObserved = announcements.filter { it.id.lowercase() !in observedIds }
        observedIds.addAll(fetchedIds)
        if (!prefs.edit()
                .putStringSet(KEY_OBSERVED_ANNOUNCEMENT_IDS, observedIds)
                .commit()
        ) {
            return@synchronized emptyList()
        }
        newlyObserved
    }

    fun cachedAnnouncements(context: Context): List<Announcement>? {
        val cached = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CACHED_ANNOUNCEMENTS, null) ?: return null
        return runCatching { parseAnnouncements(JSONArray(cached)) }.getOrNull()
    }

    private fun parseAnnouncements(rows: JSONArray): List<Announcement> = buildList {
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val id = row.optString("id", "")
            val title = row.optString("title", "").trim()
            val body = row.optString("body", "").trim()
            val publishedAt = row.optString("published_at", "")
            if (!uuidPattern.matches(id) || title.isEmpty() || title.length > 160 ||
                body.isEmpty() || body.length > 10_000 || publishedAt.length > 40
            ) continue
            add(Announcement(id, title, body, publishedAt))
        }
    }

    private fun encodeAnnouncements(announcements: Collection<Announcement>): String {
        val rows = JSONArray()
        announcements.forEach { item ->
            rows.put(JSONObject()
                .put("id", item.id)
                .put("title", item.title)
                .put("body", item.body)
                .put("published_at", item.publishedAt))
        }
        return rows.toString()
    }

    private fun saveCachedAnnouncements(context: Context, announcements: List<Announcement>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CACHED_ANNOUNCEMENTS, encodeAnnouncements(announcements))
            .commit()
    }

    private fun saveSavedAnnouncements(context: Context, announcements: Collection<Announcement>) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (announcements.isEmpty()) {
            editor.remove(KEY_SAVED_ANNOUNCEMENTS)
        } else {
            editor.putString(KEY_SAVED_ANNOUNCEMENTS, encodeAnnouncements(announcements))
        }
        editor.apply()
    }

    fun unreadIds(context: Context, announcements: List<Announcement>): Set<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val knownIds = announcements.mapTo(linkedSetOf()) { it.id }
        val retainedIds = knownIds + savedIds(context)
        val readIds = HashSet(prefs.getStringSet(KEY_READ_IDS, emptySet()) ?: emptySet())
        val previous = HashSet(readIds)
        readIds.retainAll(retainedIds)
        if (readIds != previous) prefs.edit().putStringSet(KEY_READ_IDS, HashSet(readIds)).apply()
        return knownIds.filterTo(linkedSetOf()) { it !in readIds }
    }

    fun isRead(context: Context, id: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_READ_IDS, emptySet())
            ?.contains(id) == true

    fun markRead(context: Context, id: String, announcements: List<Announcement>) {
        if (announcements.none { it.id == id }) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val knownIds = announcements.mapTo(linkedSetOf()) { it.id }
        val retainedIds = knownIds + savedIds(context)
        val readIds = HashSet(prefs.getStringSet(KEY_READ_IDS, emptySet()) ?: emptySet())
        readIds.retainAll(retainedIds)
        readIds.add(id)
        prefs.edit().putStringSet(KEY_READ_IDS, HashSet(readIds)).apply()
    }

    fun markUnread(context: Context, id: String) {
        if (id.isBlank()) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val readIds = HashSet(prefs.getStringSet(KEY_READ_IDS, emptySet()) ?: emptySet())
        if (readIds.remove(id)) {
            prefs.edit().putStringSet(KEY_READ_IDS, HashSet(readIds)).apply()
        }
    }

    fun markAllRead(context: Context, announcements: List<Announcement>) {
        if (announcements.isEmpty()) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val knownIds = announcements.mapTo(linkedSetOf()) { it.id }
        val retainedIds = knownIds + savedIds(context)
        val readIds = HashSet(prefs.getStringSet(KEY_READ_IDS, emptySet()) ?: emptySet())
        readIds.retainAll(retainedIds)
        readIds.addAll(knownIds)
        prefs.edit().putStringSet(KEY_READ_IDS, HashSet(readIds)).apply()
    }

    fun savedIds(context: Context): Set<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return HashSet(prefs.getStringSet(KEY_SAVED_IDS, emptySet()) ?: emptySet())
    }

    fun savedAnnouncements(context: Context): List<Announcement> {
        val savedIds = savedIds(context)
        if (savedIds.isEmpty()) return emptyList()
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SAVED_ANNOUNCEMENTS, null) ?: return emptyList()
        return runCatching { parseAnnouncements(JSONArray(stored)) }
            .getOrDefault(emptyList())
            .filter { it.id in savedIds }
    }

    private fun updateSavedAnnouncementsFromFetch(context: Context, fetched: List<Announcement>) {
        synchronized(savedAnnouncementsLock) {
            val savedIds = savedIds(context)
            if (savedIds.isEmpty()) {
                saveSavedAnnouncements(context, emptyList())
                return
            }

            val snapshots = linkedMapOf<String, Announcement>()
            savedAnnouncements(context).forEach { snapshots[it.id] = it }
            cachedAnnouncements(context).orEmpty().forEach { item ->
                if (item.id in savedIds && item.id !in snapshots) snapshots[item.id] = item
            }
            fetched.forEach { item ->
                if (item.id in savedIds) snapshots[item.id] = item
            }
            saveSavedAnnouncements(context, snapshots.values)
        }
    }

    fun toggleSaved(context: Context, announcement: Announcement): Boolean = synchronized(savedAnnouncementsLock) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val savedIds = HashSet(prefs.getStringSet(KEY_SAVED_IDS, emptySet()) ?: emptySet())
        val snapshots = linkedMapOf<String, Announcement>()
        savedAnnouncements(context).forEach { snapshots[it.id] = it }
        val isSaved = if (savedIds.remove(announcement.id)) {
            snapshots.remove(announcement.id)
            false
        } else {
            savedIds.add(announcement.id)
            snapshots[announcement.id] = announcement
            true
        }

        val editor = prefs.edit().putStringSet(KEY_SAVED_IDS, HashSet(savedIds))
        if (snapshots.isEmpty()) {
            editor.remove(KEY_SAVED_ANNOUNCEMENTS)
        } else {
            editor.putString(KEY_SAVED_ANNOUNCEMENTS, encodeAnnouncements(snapshots.values))
        }
        editor.apply()
        isSaved
    }
}
