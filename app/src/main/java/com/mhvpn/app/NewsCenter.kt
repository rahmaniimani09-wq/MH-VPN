package com.mhvpn.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** مرکز محلی اخبار و اطلاعیه‌های دلخواه کاربر. */
object NewsCenter {

    data class Item(
        val id: Long,
        val title: String,
        val body: String,
        val createdAt: Long
    )

    private const val PREFS = "mh_vpn_news_center_v1"
    private const val KEY_ITEMS = "items"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): List<Item> {
        val raw = prefs(context).getString(KEY_ITEMS, "[]").orEmpty()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val title = obj.optString("title").trim()
                    val body = obj.optString("body").trim()
                    if (title.isEmpty() && body.isEmpty()) continue
                    add(
                        Item(
                            id = obj.optLong("id", 0L),
                            title = title,
                            body = body,
                            createdAt = obj.optLong("createdAt", 0L)
                        )
                    )
                }
            }.sortedByDescending { it.createdAt }
        }.getOrDefault(emptyList())
    }

    fun add(context: Context, title: String, body: String): Item? {
        val cleanTitle = title.trim()
        val cleanBody = body.trim()
        if (cleanTitle.isEmpty() && cleanBody.isEmpty()) return null
        val current = load(context)
        val now = System.currentTimeMillis()
        val item = Item(
            id = maxOf(now, (current.maxOfOrNull { it.id } ?: 0L) + 1L),
            title = cleanTitle.ifEmpty { "اطلاعیه" },
            body = cleanBody,
            createdAt = now
        )
        save(context, current + item)
        return item
    }

    fun remove(context: Context, id: Long) {
        save(context, load(context).filterNot { it.id == id })
    }

    private fun save(context: Context, items: List<Item>) {
        val array = JSONArray()
        for (item in items) {
            array.put(JSONObject().apply {
                put("id", item.id)
                put("title", item.title)
                put("body", item.body)
                put("createdAt", item.createdAt)
            })
        }
        prefs(context).edit().putString(KEY_ITEMS, array.toString()).apply()
    }
}
