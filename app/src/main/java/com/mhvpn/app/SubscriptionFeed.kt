package com.mhvpn.app

import android.content.Context
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * سابسکریپشن دلخواه کاربر.
 *
 * این فایل کاملاً مستقل از موتورهای اتصال کار می‌کند: فقط لینک را دانلود می‌کند،
 * سرورهایش را با همان پارسر موجود برنامه (AutoConfigHarvester.parseCandidateOnly)
 * می‌خواند و در حافظه نگه می‌دارد. اگر لینک خالی باشد یا دریافت شکست بخورد،
 * لیست خالی برمی‌گردد و رفتار برنامه دقیقاً مثل قبل می‌ماند.
 */
object SubscriptionFeed {

    private const val PREFS = "mh_vpn_subscription_v1"
    private const val KEY_URL = "url"
    private const val KEY_LINKS = "links"
    private const val KEY_FETCHED_AT = "fetched_at"

    private const val MAX_STORED = 80
    private const val MAX_USED = 10

    private val linkRegex = Regex(
        """(vless|vmess|trojan|ss)://[^\s"'<>\\]+""",
        RegexOption.IGNORE_CASE
    )

    @Volatile private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getUrl(context: Context): String =
        prefs(context).getString(KEY_URL, "").orEmpty().trim()

    fun setUrl(context: Context, url: String) {
        prefs(context).edit().putString(KEY_URL, url.trim()).apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_URL).remove(KEY_LINKS).remove(KEY_FETCHED_AT).apply()
    }

    fun cachedCount(context: Context): Int = try {
        val raw = prefs(context).getString(KEY_LINKS, null)
        if (raw.isNullOrBlank()) 0 else JSONArray(raw).length()
    } catch (_: Throwable) {
        0
    }

    fun lastFetchAt(context: Context): Long =
        prefs(context).getLong(KEY_FETCHED_AT, 0L)

    /** دانلود و ذخیره سرورهای سابسکریپشن. تعداد سرورهای ذخیره‌شده را برمی‌گرداند. */
    fun refresh(context: Context, onProgress: (String) -> Unit = {}): Int {
        val url = getUrl(context)
        if (url.isBlank()) return 0
        onProgress("دریافت سابسکریپشن...")
        val body = try {
            val client = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .callTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "MH-VPN/2.0.9.9")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return 0
                resp.body?.string().orEmpty()
            }
        } catch (_: Throwable) {
            return 0
        }

        val text = decodeBody(body).let { fromSip008(it) ?: it }
        if (text.isBlank()) return 0

        val links = linkedSetOf<String>()
        for (match in linkRegex.findAll(text)) {
            val link = match.value.trim()
            if (link.isEmpty()) continue
            if (AutoConfigHarvester.parseCandidateOnly(link, links.size) == null) continue
            links.add(link)
            if (links.size >= MAX_STORED) break
        }
        if (links.isEmpty()) return 0

        try {
            val arr = JSONArray()
            for (link in links) arr.put(link)
            prefs(context).edit()
                .putString(KEY_LINKS, arr.toString())
                .putLong(KEY_FETCHED_AT, System.currentTimeMillis())
                .apply()
        } catch (_: Throwable) {
            return 0
        }
        onProgress("${links.size} سرور از سابسکریپشن ذخیره شد")
        return links.size
    }

    /** سرورهای ذخیره‌شده به‌صورت کاندید آماده برای مسیر اتصال فعلی. */
    fun cachedCandidates(): List<AutoConfigHarvester.ServerCandidate> {
        val ctx = appContext ?: return emptyList()
        return try {
            val raw = prefs(ctx).getString(KEY_LINKS, null) ?: return emptyList()
            if (raw.isBlank()) return emptyList()
            val arr = JSONArray(raw)
            val out = ArrayList<AutoConfigHarvester.ServerCandidate>(arr.length())
            for (i in 0 until arr.length()) {
                val link = arr.optString(i, "")
                if (link.isBlank()) continue
                val cand = AutoConfigHarvester.parseCandidateOnly(link, 500 + i) ?: continue
                out.add(cand.copy(pingMs = 1L))
                if (out.size >= MAX_USED) break
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * سرورهای سابسکریپشن را جلوی لیست عادی می‌گذارد (اولویت اتصال).
     * اگر سابسکریپشن تنظیم نشده یا خالی باشد، همان لیست ورودی بدون تغییر برمی‌گردد.
     */
    fun mergeWithCandidates(
        base: List<AutoConfigHarvester.ServerCandidate>
    ): List<AutoConfigHarvester.ServerCandidate> {
        val extra = try {
            cachedCandidates()
        } catch (_: Throwable) {
            emptyList()
        }
        if (extra.isEmpty()) return base
        val seen = HashSet<String>()
        val merged = ArrayList<AutoConfigHarvester.ServerCandidate>(extra.size + base.size)
        for (cand in extra) {
            if (seen.add("${cand.host}:${cand.port}")) merged.add(cand)
        }
        for (cand in base) {
            if (seen.add("${cand.host}:${cand.port}")) merged.add(cand)
        }
        return merged
    }

    /**
     * قالب SIP008 (JSON): آرایه‌ای از سرورهای Shadowsocks. هر مورد به یک لینک ss:// تبدیل
     * می‌شود تا از همان فیلتر و پارسر موجود بگذرد. اگر متن JSON آرایه نباشد null برمی‌گرداند.
     */
    private fun fromSip008(text: String): String? {
        val t = text.trim()
        if (!t.startsWith("[")) return null
        return try {
            val arr = JSONArray(t)
            val out = StringBuilder()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val method = o.optString("method")
                val password = o.optString("password")
                val host = o.optString("server")
                val port = o.optInt("server_port", 0)
                if (method.isBlank() || password.isBlank() || host.isBlank() || port !in 1..65535) continue
                if (o.optString("plugin").isNotBlank()) continue
                val userInfo = Base64.encodeToString("$method:$password".toByteArray(), Base64.NO_WRAP or Base64.URL_SAFE)
                val hostPart = if (host.contains(':')) "[$host]" else host
                val name = o.optString("remarks").takeIf { it.isNotBlank() }?.let { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
                out.append("ss://").append(userInfo).append('@').append(hostPart).append(':').append(port)
                if (name != null) out.append('#').append(name)
                out.append('\n')
            }
            out.toString().takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
    }

    /** بدنهٔ بلوک base64 یا متن خام را برمی‌گرداند. */
    private fun decodeBody(body: String): String {
        val raw = body.trim()
        if (raw.isEmpty()) return ""
        if (raw.contains("://")) return raw
        val b64 = raw.replace('-', '+').replace('_', '/')
        val pad = b64.length % 4
        if (pad == 1) return raw
        val fixed = if (pad == 0) b64 else b64 + "=".repeat(4 - pad)
        return try {
            String(Base64.decode(fixed, Base64.DEFAULT), Charsets.UTF_8)
        } catch (_: Throwable) {
            raw
        }
    }
}
