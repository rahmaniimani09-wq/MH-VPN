package com.mhvpn.app

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * کانفیگ‌های شخصی کاربر، جدا از موتورهای برنامه.
 *
 * هر کانفیگی که کاربر وارد یا ایمپورت می‌کند فقط در همین بخش می‌ماند و هیچ‌وقت به
 * لیست سرورهای موتورهای اصلی (AutoConfigHarvester) اضافه نمی‌شود. اتصال هم فقط با
 * همان کانفیگ انتخاب‌شده انجام می‌شود.
 */
object PersonalConfigs {

    private const val PREFS = "mh_vpn_personal_configs_v1"
    private const val KEY_ITEMS = "items"
    private const val KEY_SHARE_URL = "share_url"
    private const val KEY_UPDATED_AT = "updated_at"

    private const val MAX_ITEMS = 200

    data class Item(
        val uri: String,
        val label: String,
        val scheme: String,
        val host: String,
        val port: Int,
        val sourceUrl: String = ""
    )

    private val linkRegex = Regex(
        """(vless|vmess|trojan|ss|hysteria2|hy2|tuic)://[^\s"'<>]+""",
        RegexOption.IGNORE_CASE
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** لینکی که کاربر برای دریافت گروهی کانفیگ‌ها وارد کرده (اختیاری). */
    fun getShareUrl(context: Context): String =
        prefs(context).getString(KEY_SHARE_URL, "").orEmpty().trim()

    fun setShareUrl(context: Context, url: String) {
        prefs(context).edit().putString(KEY_SHARE_URL, url.trim()).apply()
    }

    fun lastUpdatedAt(context: Context): Long =
        prefs(context).getLong(KEY_UPDATED_AT, 0L)

    fun items(context: Context): List<Item> {
        val raw = prefs(context).getString(KEY_ITEMS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<Item>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val uri = o.optString("uri")
                if (uri.isBlank()) continue
                out.add(
                    Item(
                        uri = uri,
                        label = o.optString("label"),
                        scheme = o.optString("scheme"),
                        host = o.optString("host"),
                        port = o.optInt("port", 0),
                        sourceUrl = o.optString("source_url")
                    )
                )
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun save(context: Context, list: List<Item>) {
        val arr = JSONArray()
        for (item in list) {
            arr.put(org.json.JSONObject().apply {
                put("uri", item.uri)
                put("label", item.label)
                put("scheme", item.scheme)
                put("host", item.host)
                put("port", item.port)
                put("source_url", item.sourceUrl)
            })
        }
        prefs(context).edit().putString(KEY_ITEMS, arr.toString()).apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_ITEMS).remove(KEY_SHARE_URL).remove(KEY_UPDATED_AT).apply()
    }

    /**
     * متن واردشده (چند لینک، یا یک بلوک base64) را می‌خواند و به لیست اضافه می‌کند.
     * تعداد کانفیگ‌های جدید را برمی‌گرداند.
     */
    fun addFromText(context: Context, text: String): Int =
        storeLinks(context, linksIn(text), "")

    /** بدنهٔ سابسکریپشن را اضافه می‌کند؛ اگر URL داده شود، کانفیگ‌های همان منبع به‌روزرسانی می‌شوند. */
    fun addFromBody(context: Context, body: String, sourceUrl: String? = null): Int {
        val source = sourceUrl.orEmpty().trim()
        return storeLinks(context, linksIn(decodeIfBase64(body)), source)
    }

    private fun storeLinks(context: Context, links: List<String>, sourceUrl: String): Int {
        if (links.isEmpty()) return 0
        val existing = LinkedHashMap<String, Item>()
        for (item in items(context)) existing[item.uri] = item

        if (sourceUrl.isNotBlank()) {
            val obsolete = existing.filterValues { it.sourceUrl == sourceUrl }.keys
            for (uri in obsolete) existing.remove(uri)
        }

        for (uri in links) {
            if (existing.containsKey(uri)) continue
            if (existing.size >= MAX_ITEMS) break
            existing[uri] = describe(uri).copy(sourceUrl = sourceUrl)
        }
        save(context, existing.values.toList())
        if (sourceUrl.isNotBlank()) {
            prefs(context).edit().putLong(KEY_UPDATED_AT, System.currentTimeMillis()).apply()
        }
        return links.size
    }

    fun removeAt(context: Context, uri: String) {
        save(context, items(context).filter { it.uri != uri })
    }

    /** همهٔ لینک‌های کانفیگ موجود در یک متن. */
    fun linksIn(text: String): List<String> {
        val out = LinkedHashSet<String>()
        for (match in linkRegex.findAll(text)) {
            val link = match.value.trim().trimEnd(',', '.', ')', ']', '"', '\'')
            if (link.isNotEmpty() && isUsable(link)) out.add(link)
        }
        return out.toList()
    }

    /** پینگ TCP بر حسب میلی‌ثانیه؛ ۰ یعنی بی‌پاسخ و -1 یعنی پروتکل UDP-only است. */
    fun ping(item: Item): Long {
        if (item.scheme.equals("hysteria2", true) || item.scheme.equals("hy2", true) || item.scheme.equals("tuic", true)) {
            return -1L
        }
        val candidate = AutoConfigHarvester.parseCandidateOnly(item.uri) ?: return 0L
        val startedAt = System.currentTimeMillis()
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(candidate.host, candidate.port), 1500)
            }
            (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
        } catch (_: Throwable) {
            0L
        }
    }

    fun pingAll(items: List<Item>): Map<String, Long> {
        if (items.isEmpty()) return emptyMap()
        val pool = Executors.newFixedThreadPool(items.size.coerceAtMost(16))
        val futures = items.associate { item -> item.uri to pool.submit<Long> { ping(item) } }
        pool.shutdown()
        val results = LinkedHashMap<String, Long>()
        for ((uri, future) in futures) {
            results[uri] = try { future.get(2200, TimeUnit.MILLISECONDS) } catch (_: Throwable) { 0L }
        }
        pool.shutdownNow()
        return results
    }

    private fun isUsable(uri: String): Boolean = try {
        val rest = uri.substringAfter("://")
        rest.isNotBlank() && !rest.contains(' ')
    } catch (_: Throwable) {
        false
    }

    private fun describe(uri: String): Item {
        val scheme = uri.substringBefore("://").lowercase()
        var host = ""
        var port = 0
        var label = ""
        try {
            val main = uri.substringAfter("://").substringBefore('#').substringBefore('?')
            if (scheme == "vmess") {
                val json = decodeIfBase64(main.trim())
                val obj = org.json.JSONObject(json)
                host = obj.optString("add")
                port = obj.optInt("port", 0)
                label = obj.optString("ps")
            } else {
                val at = main.lastIndexOf('@')
                if (at > 0) {
                    val hostPort = main.substring(at + 1)
                    host = hostPort.substringBeforeLast(':')
                    port = hostPort.substringAfterLast(':', "").toIntOrNull() ?: 0
                }
            }
            if (label.isBlank()) {
                label = runCatching { URLDecoder.decode(uri.substringAfter('#', ""), "UTF-8") }.getOrDefault("")
            }
        } catch (_: Throwable) {
        }
        if (label.isBlank()) label = if (host.isNotBlank()) "$host:$port" else scheme
        return Item(uri = uri, label = label, scheme = scheme, host = host, port = port)
    }

    private fun decodeIfBase64(body: String): String {
        val raw = body.trim()
        if (raw.isEmpty() || raw.contains("://")) return raw
        val cleaned = raw.replace(Regex("\\s"), "").replace('-', '+').replace('_', '/')
        val pad = cleaned.length % 4
        if (pad == 1) return raw
        val fixed = if (pad == 0) cleaned else cleaned + "=".repeat(4 - pad)
        return try {
            val text = String(Base64.decode(fixed, Base64.DEFAULT), Charsets.UTF_8)
            if (text.contains("://")) text else raw
        } catch (_: Throwable) {
            raw
        }
    }
}
