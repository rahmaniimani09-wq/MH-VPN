package com.mhvpn.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object VpnSessionHistory {
    private const val PREFERENCES = "mh_vpn_session_history"
    private const val KEY_SESSIONS = "completed_sessions_v1"
    private const val KEY_ACTIVE_SESSION = "active_session_v1"

    private val lock = Any()

    data class Session(
        val startedAtMillis: Long,
        val endedAtMillis: Long,
        val region: String,
        val engine: String
    )

    private data class ActiveSession(
        val startedAtMillis: Long,
        val region: String,
        val engine: String
    )

    fun begin(context: Context, startedAtMillis: Long, region: String, engine: String) {
        if (startedAtMillis <= 0L) return
        val active = JSONObject()
            .put("started_at", startedAtMillis)
            .put("region", region.trim().take(80).ifBlank { "خودکار" })
            .put("engine", engine.trim().take(60).ifBlank { "نامشخص" })
        val preferences = context.applicationContext
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        synchronized(lock) {
            preferences.edit().putString(KEY_ACTIVE_SESSION, active.toString()).commit()
        }
    }

    fun finish(context: Context, endedAtMillis: Long = System.currentTimeMillis()) {
        val preferences = context.applicationContext
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        synchronized(lock) {
            val active = readActive(preferences) ?: run {
                preferences.edit().remove(KEY_ACTIVE_SESSION).commit()
                return
            }
            val endedAt = endedAtMillis.coerceAtLeast(active.startedAtMillis)
            val session = Session(
                active.startedAtMillis,
                endedAt,
                active.region,
                active.engine
            )
            val sessions = readSessions(preferences).toMutableList()
            if (sessions.none { it.startedAtMillis == session.startedAtMillis }) {
                sessions.add(session)
            }
            saveSessions(preferences, sessions)
            preferences.edit().remove(KEY_ACTIVE_SESSION).commit()
        }
    }

    fun sessions(context: Context): List<Session> {
        val preferences = context.applicationContext
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        return synchronized(lock) {
            readSessions(preferences).sortedByDescending { it.startedAtMillis }
        }
    }

    fun clearCompleted(context: Context) {
        val preferences = context.applicationContext
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        synchronized(lock) {
            preferences.edit().remove(KEY_SESSIONS).commit()
        }
    }

    private fun readActive(preferences: android.content.SharedPreferences): ActiveSession? {
        val raw = preferences.getString(KEY_ACTIVE_SESSION, null) ?: return null
        return runCatching {
            val row = JSONObject(raw)
            val startedAt = row.optLong("started_at", 0L)
            val region = row.optString("region", "").trim()
            val engine = row.optString("engine", "").trim()
            if (startedAt <= 0L || region.isEmpty() || engine.isEmpty()) null
            else ActiveSession(startedAt, region, engine)
        }.getOrNull()
    }

    private fun readSessions(preferences: android.content.SharedPreferences): List<Session> {
        val raw = preferences.getString(KEY_SESSIONS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val row = array.optJSONObject(index) ?: continue
                    val startedAt = row.optLong("started_at", 0L)
                    val endedAt = row.optLong("ended_at", 0L)
                    val region = row.optString("region", "").trim()
                    val engine = row.optString("engine", "").trim()
                    if (startedAt > 0L && endedAt >= startedAt && region.isNotEmpty() && engine.isNotEmpty()) {
                        add(Session(startedAt, endedAt, region, engine))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveSessions(preferences: android.content.SharedPreferences, sessions: List<Session>) {
        if (sessions.isEmpty()) {
            preferences.edit().remove(KEY_SESSIONS).commit()
            return
        }
        val array = JSONArray()
        sessions.forEach { session ->
            array.put(JSONObject()
                .put("started_at", session.startedAtMillis)
                .put("ended_at", session.endedAtMillis)
                .put("region", session.region)
                .put("engine", session.engine))
        }
        preferences.edit().putString(KEY_SESSIONS, array.toString()).commit()
    }
}
