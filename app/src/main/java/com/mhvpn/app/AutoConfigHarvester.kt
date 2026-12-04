package com.mhvpn.app

import android.content.Context
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

object AutoConfigHarvester {

    data class ServerCandidate(
        val id: String,
        val rawUri: String,
        val remark: String,
        val country: String,
        val host: String,
        val port: Int,
        val protocolType: String,
        var pingMs: Long
    )

    // مخازن اصلی گیت‌هاب (تفکیک‌شده و پرسرعت) + ربات و باران وی‌پی‌ان
    private val tier1GeneralFeeds = listOf(
        "https://cdn.jsdelivr.net/gh/MohammadBahemmat/V2ray-Collector@main/Tested.txt",
        "https://cdn.jsdelivr.net/gh/rzashakeri/v2ray-configs@main/configs/vless.txt",
        "https://cdn.jsdelivr.net/gh/SoliSpirit/v2ray-configs@main/Protocols/vless.txt",
        "https://cdn.jsdelivr.net/gh/itsyebekhe/PSG@main/config.txt",
        "https://cdn.jsdelivr.net/gh/mhcfpTopic/config@main/xray_final.txt",
        "https://cdn.jsdelivr.net/gh/patterniha/Free-Configs@main/configs.txt",
        "https://raw.githubusercontent.com/AppBaran/BaranVpn/main/server.txt",
        "https://free.alien7878.workers.dev/"
    )

    // فید اختصاصی حالت توربو و گیمینگ (Sing-box: Hysteria2 / TUIC / VLESS)
    private val singBoxFeeds = listOf(
        "https://cdn.jsdelivr.net/gh/SoliSpirit/v2ray-configs@main/Protocols/hysteria2.txt",
        "https://cdn.jsdelivr.net/gh/SoliSpirit/v2ray-configs@main/Protocols/tuic.txt",
        "https://cdn.jsdelivr.net/gh/MohammadBahemmat/V2ray-Collector@main/Tested.txt",
        "https://cdn.jsdelivr.net/gh/rzashakeri/v2ray-configs@main/configs/vless.txt",
        "https://cdn.jsdelivr.net/gh/itsyebekhe/PSG@main/config.txt",
        "https://free.alien7878.workers.dev/"
    )

    private val realityFeeds = listOf(
        "https://raw.githubusercontent.com/soroushmirzaei/telegram-configs-collector/main/protocols/reality",
        "https://cdn.jsdelivr.net/gh/rzashakeri/v2ray-configs@main/configs/vless.txt",
        "https://cdn.jsdelivr.net/gh/SoliSpirit/v2ray-configs@main/Protocols/vless.txt",
        "https://cdn.jsdelivr.net/gh/mhcfpTopic/config@main/xray_final.txt",
        "https://cdn.jsdelivr.net/gh/itsyebekhe/PSG@main/config.txt",
        "https://free.alien7878.workers.dev/"
    )

    private val cdnFeeds = listOf(
        "https://cdn.jsdelivr.net/gh/rzashakeri/v2ray-configs@main/configs/vmess.txt",
        "https://cdn.jsdelivr.net/gh/rzashakeri/v2ray-configs@main/configs/trojan.txt",
        "https://cdn.jsdelivr.net/gh/MohammadBahemmat/V2ray-Collector@main/Tested.txt",
        "https://cdn.jsdelivr.net/gh/SoliSpirit/v2ray-configs@main/Protocols/vmess.txt",
        "https://cdn.jsdelivr.net/gh/SoliSpirit/v2ray-configs@main/Protocols/trojan.txt",
        "https://free.alien7878.workers.dev/"
    )

    // منابع پشتیبان: فقط وقتی منابع اصلی خالی یا خیلی کم برگردند استفاده می‌شوند
    private val emergencyFeeds = listOf(
        "https://cdn.jsdelivr.net/gh/barry-far/V2ray-Config@main/All_Configs_Sub.txt",
        "https://cdn.jsdelivr.net/gh/Epodonios/v2ray-configs@main/All_Configs_Sub.txt",
        "https://cdn.jsdelivr.net/gh/mahdibland/V2RayAggregator@master/Eternity.txt",
        "https://raw.githubusercontent.com/ALIILAPRO/v2rayNG-Config/main/server.txt",
        "https://raw.githubusercontent.com/soroushmirzaei/telegram-configs-collector/main/protocols/vless"
    )

    // گلچین کانال‌های فعال تلگرامی (انتخاب چرخشی ۶ کانال در هر بار دریافت برای تنوع و سرعت بالا)
    private val telegramChannelPool = listOf(
        "AzadNet", "configraygan", "iranvasll", "filtershekan_channel",
        "mitivpn", "pewezavpn", "anty_filter", "vpn_hubtm", "Coonfigs",
        "vpniiranam", "vipv2rayngnp", "v2raymelliii", "mtmvpn", "persianvpnhub",
        "vpnbaz", "proxy_kafee", "anonymouskeys", "argo_vpnn", "azadinternet_tv",
        "blackray", "config_fre", "config_magazine", "configir98", "configpluse",
        "configshub", "configx2ray", "confiig_connect", "dalton_ping", "eliv2ray",
        "fast_conect0", "fastnettools", "flyv2ray", "free1_vpn", "freeland8",
        "g0dv2ray", "ghalagyann", "ghoflshcan", "gozargahazad", "hddify",
        "hiddify_nexttt", "icv2ray", "ipv2ray", "iranconnecting", "irv2rey",
        "jkvpn", "kurdconfing", "maramivpn", "masster_vpn", "maznet",
        "merlin_vip", "moft_vpn", "net2proxy", "proxy_mtm", "proxysnipe",
        "servernett", "pewezatech", "proxystore11", "rk_vps", "server01012"
    )

    private val linkExtractRegex = Regex(
        """(vless|vmess|trojan|ss|hysteria2|hy2|tuic)://[^\s"'<>\\]+""",
        RegexOption.IGNORE_CASE
    )

    private const val CACHE_TTL_MS = 10 * 60 * 1000L
    private const val DEAD_TTL_MS = 12 * 60 * 1000L

    private val cachedByMode = ConcurrentHashMap<String, Pair<Long, List<ServerCandidate>>>()
    private val deadEndpoints = ConcurrentHashMap<String, Long>()

    // کش پایدار آخرین لیست سالم روی دیسک: اگر همه منابع بسته باشند، اتصال با همان لیست انجام می‌شود
    private const val HARVEST_DISK_PREFS = "mh_vpn_harvest_cache_v1"
    private const val HARVEST_SNAPSHOT_MAX_AGE_MS = 6 * 60 * 60 * 1000L
    @Volatile private var appContext: Context? = null

    fun attach(context: Context) {
        appContext = context.applicationContext
    }

    private fun saveHarvestSnapshot(cacheKey: String, list: List<ServerCandidate>) {
        val ctx = appContext ?: return
        try {
            val uris = JSONArray()
            for (item in list.take(40)) uris.put(item.rawUri)
            val payload = JSONObject().put("ts", System.currentTimeMillis()).put("uris", uris)
            ctx.getSharedPreferences(HARVEST_DISK_PREFS, Context.MODE_PRIVATE)
                .edit().putString(cacheKey, payload.toString()).apply()
        } catch (_: Throwable) { }
    }

    private fun loadHarvestSnapshot(cacheKey: String): List<ServerCandidate> {
        val ctx = appContext ?: return emptyList()
        return try {
            val raw = ctx.getSharedPreferences(HARVEST_DISK_PREFS, Context.MODE_PRIVATE)
                .getString(cacheKey, null)
            if (raw.isNullOrBlank()) return emptyList()
            val payload = JSONObject(raw)
            if (System.currentTimeMillis() - payload.optLong("ts", 0L) > HARVEST_SNAPSHOT_MAX_AGE_MS) return emptyList()
            val uris = payload.optJSONArray("uris") ?: return emptyList()
            val restored = ArrayList<ServerCandidate>(uris.length())
            for (i in 0 until uris.length()) {
                val uri = uris.optString(i, "")
                if (uri.isBlank()) continue
                parseCandidateOnly(uri, 7000 + i)?.let { restored.add(it) }
            }
            restored
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private val ipv4LiteralRegex = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

    /** SNI واقعی سرور: پارامتر sni یا host لینک، وگرنه خود میزبان. */
    private fun extractSni(uriStr: String, fallbackHost: String): String {
        return try {
            val query = uriStr.substringBefore("#").substringAfter("?", "")
            if (query.isNotEmpty()) {
                for (pair in query.split("&")) {
                    val eq = pair.indexOf('=')
                    if (eq <= 0) continue
                    val key = pair.substring(0, eq).lowercase()
                    if (key == "sni" || key == "host") {
                        val value = URLDecoder.decode(pair.substring(eq + 1), "UTF-8").trim()
                        if (value.isNotEmpty() && !value.startsWith("[")) return value
                    }
                }
            }
            fallbackHost
        } catch (_: Throwable) {
            fallbackHost
        }
    }

    /** آیا این سرور TLS ساده دارد؟ (REALITY و Shadowsocks و Hysteria و TUIC نه) */
    private fun isPlainTlsCandidate(uriStr: String): Boolean {
        val lower = uriStr.lowercase()
        if (lower.startsWith("ss://") || lower.startsWith("hysteria2://") ||
            lower.startsWith("hy2://") || lower.startsWith("tuic://")
        ) return false
        if (lower.startsWith("vmess://")) {
            return try {
                val json = decodeBase64Safe(uriStr.substringAfter("://").trim())
                json != null && JSONObject(json).optString("tls", "none").equals("tls", ignoreCase = true)
            } catch (_: Throwable) {
                false
            }
        }
        if (lower.startsWith("trojan://")) return true
        val query = uriStr.substringBefore("#").substringAfter("?", "")
        if (query.isEmpty()) return false
        return query.split("&").any { it.equals("security=tls", ignoreCase = true) }
    }

    /** دست‌دادن واقعی TLS با SNI؛ فقط اثبات می‌کند مسیر تا سرور کار می‌کند. عدد منفی = شکست. */
    private fun tlsHandshakeProbe(host: String, sni: String, port: Int, timeoutMs: Int = 1500): Long {
        return try {
            val start = System.currentTimeMillis()
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            (factory.createSocket() as SSLSocket).use { ssl ->
                ssl.soTimeout = timeoutMs
                ssl.connect(InetSocketAddress(host, port), timeoutMs)
                if (sni.isNotBlank() && sni.contains('.') && !ipv4LiteralRegex.matches(sni)) {
                    try {
                        val params = ssl.sslParameters
                        params.serverNames = listOf(SNIHostName(sni))
                        ssl.sslParameters = params
                    } catch (_: Throwable) { }
                }
                ssl.startHandshake()
            }
            (System.currentTimeMillis() - start).coerceAtLeast(1L)
        } catch (_: Throwable) {
            -1L
        }
    }

    /**
     * رتبه‌بندی واقعی‌تر: برای سرورهای TLS یک دست‌دادن واقعی زده می‌شود.
     * سروری که پورتش باز است ولی TLS را ریست می‌کند حذف نمی‌شود؛ فقط به انتهای لیست می‌رود
     * تا هیچ سروری از دست نرود و اگر همه رد شوند، همان ترتیب قبلی حفظ شود.
     */
    private fun refineWithTlsProbe(candidates: List<ServerCandidate>): List<ServerCandidate> {
        if (candidates.isEmpty() || FreeOfficialCores.isAborted) return candidates
        val targets = candidates.filter { isPlainTlsCandidate(it.rawUri) }.take(18)
        if (targets.isEmpty()) return candidates
        val pool = Executors.newFixedThreadPool(targets.size.coerceAtMost(14))
        val futures = targets.map { cand ->
            cand.id to pool.submit<Long> {
                if (FreeOfficialCores.isAborted) return@submit -1L
                tlsHandshakeProbe(cand.host, extractSni(cand.rawUri, cand.host), cand.port)
            }
        }
        pool.shutdown()
        val measuredById = HashMap<String, Long>(targets.size)
        val deadline = System.currentTimeMillis() + 2000L
        for ((id, future) in futures) {
            val remaining = deadline - System.currentTimeMillis()
            measuredById[id] = try {
                future.get(remaining.coerceIn(100L, 1800L), TimeUnit.MILLISECONDS)
            } catch (_: Throwable) {
                -1L
            }
        }
        try { pool.shutdownNow() } catch (_: Throwable) { }
        return candidates.map { cand ->
            val measured = measuredById[cand.id]
            when {
                measured == null -> cand
                measured > 0L -> cand.copy(pingMs = measured)
                else -> cand.copy(pingMs = cand.pingMs + 4000L)
            }
        }
    }

    @Volatile var lastHarvestedList: List<ServerCandidate> = emptyList()
    @Volatile var pinnedServer: ServerCandidate? = null

    fun markDead(candidate: ServerCandidate) {
        deadEndpoints["${candidate.host}:${candidate.port}"] = System.currentTimeMillis()
    }

    fun clearDeadList() {
        deadEndpoints.clear()
    }

    fun isDead(candidate: ServerCandidate): Boolean {
        val key = "${candidate.host}:${candidate.port}"
        val ts = deadEndpoints[key] ?: return false
        if (System.currentTimeMillis() - ts > DEAD_TTL_MS) {
            deadEndpoints.remove(key)
            return false
        }
        return true
    }

    private fun isLoopbackHost(host: String): Boolean {
        val h = host.trim().lowercase()
        return h.isEmpty() || h == "localhost" || h == "::1" || h == "[::1]" || h.startsWith("127.") || h == "0.0.0.0"
    }

    private fun isFakeInfoRemark(remark: String): Boolean {
        val r = remark.lowercase()
        return r.contains("expire") || r.contains("validity") || r.contains("remaining") ||
            r.contains("balance") || r.contains("status:") || r.contains("traffic:")
    }

    fun harvestAndRankServers(
        preferredCountry: String = "",
        filterMode: String = "ALL",
        forceRefresh: Boolean = false,
        onProgress: (String) -> Unit
    ): List<ServerCandidate> {
        if (!forceRefresh) {
            pinnedServer?.let { pinned ->
                if (preferredCountry.isBlank() || preferredCountry == "ALL" || pinned.country.contains(preferredCountry)) {
                    val others = lastHarvestedList.filter { it.id != pinned.id && !isDead(it) }
                    return listOf(pinned) + others
                }
            }
        }

        val cacheKey = "${filterMode}_${preferredCountry.ifBlank { "ALL" }}"
        if (!forceRefresh) {
            cachedByMode[cacheKey]?.let { (ts, cachedList) ->
                val alive = cachedList.filter { !isDead(it) }
                if (alive.isNotEmpty() && (System.currentTimeMillis() - ts) < CACHE_TTL_MS) {
                    onProgress("استفاده از لیست آماده سرورها (${alive.size} سرور)...")
                    return alive
                }
            }
        } else {
            deadEndpoints.clear()
        }

        val baseFeeds = when (filterMode) {
            "REALITY" -> realityFeeds
            "CDN_WS" -> cdnFeeds
            "SINGBOX" -> singBoxFeeds
            else -> tier1GeneralFeeds
        }

        // همیشه ۶ کانال تلگرامی تصادفی کنار مخازن گیت‌هاب هم‌زمان خوانده می‌شود
        val rotatingTgFeeds = telegramChannelPool.shuffled().take(6).map { "https://t.me/s/$it" }
        val combinedFeeds = (baseFeeds + rotatingTgFeeds).distinct()

        var rawLinks = fetchFeedBatch(
            feeds = combinedFeeds,
            maxLinks = 180,
            includeSingBoxOnly = (filterMode == "SINGBOX"),
            onProgress = onProgress,
            progressMsg = "دریافت هم‌زمان از مخازن پرسرعت و کانال‌های فعال..."
        )

        // اگر منابع اصلی چیزی نداشتند یا خیلی کم بود، منابع پشتیبان امتحان می‌شوند
        if (!FreeOfficialCores.isAborted && rawLinks.size < 6) {
            onProgress("منابع اصلی کم بودند؛ بررسی منابع پشتیبان...")
            val backupLinks = fetchFeedBatch(
                feeds = emergencyFeeds,
                maxLinks = 120,
                includeSingBoxOnly = (filterMode == "SINGBOX"),
                onProgress = onProgress,
                progressMsg = "دریافت از منابع پشتیبان..."
            )
            if (backupLinks.isNotEmpty()) rawLinks = (rawLinks + backupLinks).distinct()
        }

        if (FreeOfficialCores.isAborted) return emptyList()

        // آخرین راه‌حل: لیست سالم ذخیره‌شده روی دستگاه
        if (rawLinks.isEmpty()) {
            val snapshot = loadHarvestSnapshot(cacheKey)
            if (snapshot.isNotEmpty()) {
                onProgress("منابع در دسترس نبودند؛ استفاده از آخرین لیست ذخیره‌شده (${snapshot.size} سرور)...")
                cachedByMode[cacheKey] = System.currentTimeMillis() to snapshot
                return snapshot
            }
            return emptyList()
        }
        onProgress("پینگ موازی ${rawLinks.size} سرور کشف‌شده...")

        val pool = Executors.newFixedThreadPool(28)
        val futures = rawLinks.mapIndexed { idx, link ->
            pool.submit<ServerCandidate?> {
                if (FreeOfficialCores.isAborted) return@submit null
                parseAndTcpPing(link, idx)
            }
        }
        pool.shutdown()

        val seenEndpoints = HashSet<String>()
        val healthy = mutableListOf<ServerCandidate>()
        val pingDeadline = System.currentTimeMillis() + 4200L

        for (f in futures) {
            if (FreeOfficialCores.isAborted) break
            val remaining = pingDeadline - System.currentTimeMillis()
            if (remaining <= 0L && healthy.size >= 10) break
            try {
                val cand = f.get(remaining.coerceIn(80L, 1400L), TimeUnit.MILLISECONDS) ?: continue
                if (isDead(cand)) continue
                val epKey = "${cand.host}:${cand.port}"
                if (seenEndpoints.add(epKey)) healthy.add(cand)
            } catch (_: Throwable) { }
        }
        try { pool.shutdownNow() } catch (_: Throwable) { }

        val refined = refineWithTlsProbe(healthy)
        val sorted = if (filterMode == "SINGBOX") {
            refined.sortedWith(compareBy<ServerCandidate> {
                if (it.protocolType == "hysteria2" || it.protocolType == "tuic") 0 else 1
            }.thenBy { it.pingMs })
        } else {
            refined.filter { it.protocolType != "hysteria2" && it.protocolType != "tuic" }.sortedBy { it.pingMs }
        }

        if (sorted.isNotEmpty()) lastHarvestedList = sorted.take(50)

        var result = sorted
        if (filterMode == "REALITY") {
            val r = result.filter { it.protocolType == "reality" }
            if (r.isNotEmpty()) result = r
        } else if (filterMode == "CDN_WS") {
            val w = result.filter { it.protocolType == "ws" || it.protocolType == "tls" || it.protocolType == "vmess" }
            if (w.isNotEmpty()) result = w
        }

        if (preferredCountry.isNotBlank() && preferredCountry != "ALL") {
            val c = result.filter { it.country.contains(preferredCountry, ignoreCase = true) }
            if (c.isNotEmpty()) result = c
        }

        val finalList = result.take(35)
        if (finalList.isNotEmpty()) {
            cachedByMode[cacheKey] = System.currentTimeMillis() to finalList
            saveHarvestSnapshot(cacheKey, finalList)
        } else {
            val snapshot = loadHarvestSnapshot(cacheKey)
            if (snapshot.isNotEmpty()) {
                onProgress("سرور زنده‌ای پیدا نشد؛ آخرین لیست ذخیره‌شده بررسی می‌شود (${snapshot.size} سرور)...")
                return snapshot
            }
        }
        return finalList
    }

    private fun fetchFeedBatch(
        feeds: List<String>,
        maxLinks: Int,
        includeSingBoxOnly: Boolean,
        onProgress: (String) -> Unit,
        progressMsg: String
    ): List<String> {
        onProgress(progressMsg)
        val client = OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        val fetchPool = Executors.newFixedThreadPool(feeds.size.coerceAtMost(10))
        val futures = feeds.map { url ->
            fetchPool.submit<List<String>> {
                if (FreeOfficialCores.isAborted) return@submit emptyList()
                try {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) MH-VPN/2.0.9")
                        .build()
                    client.newCall(req).execute().use { resp ->
                        val body = resp.body?.string()?.trim().orEmpty()
                        if (!resp.isSuccessful || body.isEmpty()) return@submit emptyList()

                        val extracted = if (url.contains("t.me/s/")) {
                            val cleanHtml = body
                                .replace("&amp;", "&")
                                .replace("<br/>", "\n")
                                .replace("<br>", "\n")
                            linkExtractRegex.findAll(cleanHtml).map { it.value.trim() }.toList().takeLast(30).reversed()
                        } else {
                            tryDecodeBase64(body).lines().map { it.trim() }
                        }

                        extracted.filter { line ->
                            val l = line.lowercase()
                            l.startsWith("vless://") ||
                                l.startsWith("trojan://") ||
                                l.startsWith("vmess://") ||
                                l.startsWith("ss://") ||
                                (includeSingBoxOnly && (l.startsWith("hysteria2://") || l.startsWith("hy2://") || l.startsWith("tuic://")))
                        }.shuffled().take(35)
                    }
                } catch (_: Throwable) {
                    emptyList()
                }
            }
        }
        fetchPool.shutdown()

        val perFeedLists = mutableListOf<List<String>>()
        val fetchDeadline = System.currentTimeMillis() + 5500L
        for (f in futures) {
            if (FreeOfficialCores.isAborted) break
            val rem = fetchDeadline - System.currentTimeMillis()
            if (rem <= 0L && perFeedLists.size >= 3) break
            try {
                val list = f.get(rem.coerceIn(150L, 4000L), TimeUnit.MILLISECONDS)
                if (!list.isNullOrEmpty()) perFeedLists.add(list)
            } catch (_: Throwable) { }
        }
        try { fetchPool.shutdownNow() } catch (_: Throwable) { }

        // ترکیب متعادل (Round-Robin) از همه منابع تا هیچ منبع یا رباتی کل لیست را اشغال نکند
        val links = linkedSetOf<String>()
        var round = 0
        while (links.size < maxLinks) {
            var addedInRound = false
            for (list in perFeedLists) {
                if (round < list.size) {
                    links.add(list[round])
                    addedInRound = true
                    if (links.size >= maxLinks) break
                }
            }
            if (!addedInRound) break
            round++
        }
        return links.toList()
    }

    fun rePingExistingServers(servers: List<ServerCandidate>): List<ServerCandidate> {
        if (servers.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(16)
        val futures = servers.map { srv ->
            pool.submit<ServerCandidate?> {
                if (srv.protocolType == "hysteria2" || srv.protocolType == "tuic") {
                    return@submit srv
                }
                val start = System.currentTimeMillis()
                val ok = try {
                    Socket().use { it.connect(InetSocketAddress(srv.host, srv.port), 1200); true }
                } catch (_: Exception) { false }
                if (ok) srv.copy(pingMs = System.currentTimeMillis() - start) else null
            }
        }
        pool.shutdown()
        val updated = mutableListOf<ServerCandidate>()
        for (f in futures) {
            try { f.get(2000, TimeUnit.MILLISECONDS)?.let { updated.add(it) } } catch (_: Throwable) { }
        }
        try { pool.shutdownNow() } catch (_: Throwable) { }
        val sorted = updated.sortedBy { it.pingMs }
        if (sorted.isNotEmpty()) lastHarvestedList = sorted
        return sorted
    }

    fun parseCandidateOnly(uriStr: String, index: Int = 0): ServerCandidate? {
        return try {
            var host: String? = null
            var port = 443
            var tag = "Auto Server"
            var pType = "other"
            val lower = uriStr.lowercase()

            when {
                lower.startsWith("vmess://") -> {
                    val jsonStr = decodeBase64Safe(uriStr.substringAfter("://").trim()) ?: return null
                    val obj = JSONObject(jsonStr)
                    host = obj.optString("add")
                    port = obj.optString("port", "443").toIntOrNull() ?: 443
                    tag = obj.optString("ps", "VMess Server")
                    pType = if (obj.optString("net") == "ws") "ws" else "vmess"
                }
                lower.startsWith("ss://") -> {
                    val clean = uriStr.substringBefore("#")
                    tag = try { URLDecoder.decode(uriStr.substringAfter("#", "SS Server"), "UTF-8") } catch (_: Exception) { "SS Server" }
                    val body = clean.substringAfter("://")
                    val hostPort = if (body.contains("@")) {
                        body.substringAfter("@").substringBefore("?")
                    } else {
                        decodeBase64Safe(body.substringBefore("?"))?.substringAfter("@") ?: return null
                    }
                    host = hostPort.substringBefore(":")
                    port = hostPort.substringAfter(":", "443").toIntOrNull() ?: 443
                    pType = "ss"
                }
                lower.startsWith("hysteria2://") || lower.startsWith("hy2://") -> {
                    val clean = uriStr.substringBefore("#")
                    tag = try { URLDecoder.decode(uriStr.substringAfter("#", "Hysteria2"), "UTF-8") } catch (_: Exception) { "Hysteria2" }
                    val afterAt = clean.substringAfter("@", "").substringBefore("?").substringBefore("/")
                    host = afterAt.substringBefore(":").trim('[', ']')
                    port = afterAt.substringAfter(":", "443").toIntOrNull() ?: 443
                    pType = "hysteria2"
                }
                lower.startsWith("tuic://") -> {
                    val clean = uriStr.substringBefore("#")
                    tag = try { URLDecoder.decode(uriStr.substringAfter("#", "TUIC"), "UTF-8") } catch (_: Exception) { "TUIC" }
                    val afterAt = clean.substringAfter("@", "").substringBefore("?").substringBefore("/")
                    host = afterAt.substringBefore(":").trim('[', ']')
                    port = afterAt.substringAfter(":", "443").toIntOrNull() ?: 443
                    pType = "tuic"
                }
                else -> {
                    val clean = uriStr.substringBefore("#")
                    val tagRaw = uriStr.substringAfter("#", "Auto Server")
                    tag = try { URLDecoder.decode(tagRaw, "UTF-8") } catch (_: Exception) { tagRaw }
                    val uri = URI(clean)
                    host = uri.host
                    port = if (uri.port > 0) uri.port else 443
                    val q = uri.rawQuery.orEmpty().lowercase()
                    pType = when {
                        q.contains("security=reality") -> "reality"
                        q.contains("type=ws") -> "ws"
                        q.contains("type=xhttp") || q.contains("type=splithttp") -> "xhttp"
                        q.contains("security=tls") -> "tls"
                        else -> "other"
                    }
                }
            }

            if (host.isNullOrBlank() || port !in 1..65535) return null
            if (isLoopbackHost(host) || isFakeInfoRemark(tag)) return null
            ServerCandidate("srv_$index", uriStr, tag, detectCountryFromTag(tag), host, port, pType, 100L)
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseAndTcpPing(uriStr: String, index: Int): ServerCandidate? {
        val cand = parseCandidateOnly(uriStr, index) ?: return null
        if (isDead(cand)) return null
        if (cand.protocolType == "hysteria2" || cand.protocolType == "tuic") {
            return cand.copy(pingMs = 110L)
        }
        return try {
            val start = System.currentTimeMillis()
            Socket().use { s -> s.connect(InetSocketAddress(cand.host, cand.port), 1000) }
            cand.copy(pingMs = (System.currentTimeMillis() - start).coerceAtLeast(1L))
        } catch (_: Throwable) {
            null
        }
    }

    private fun detectCountryFromTag(tag: String): String {
        val lower = tag.lowercase()
        return when {
            lower.contains("de") || lower.contains("germany") || tag.contains("🇩🇪") -> "🇩🇪 آلمان"
            lower.contains("nl") || lower.contains("netherlands") || tag.contains("🇳🇱") -> "🇳🇱 هلند"
            lower.contains("us") || lower.contains("united states") || tag.contains("🇺🇸") -> "🇺🇸 آمریکا"
            lower.contains("gb") || lower.contains("uk") || tag.contains("🇬🇧") -> "🇬🇧 انگلیس"
            lower.contains("fr") || lower.contains("france") || tag.contains("🇫🇷") -> "🇫🇷 فرانسه"
            lower.contains("fi") || lower.contains("finland") || tag.contains("🇫🇮") -> "🇫🇮 فنلاند"
            lower.contains("tr") || lower.contains("turkey") || tag.contains("🇹🇷") -> "🇹🇷 ترکیه"
            lower.contains("ae") || lower.contains("uae") || tag.contains("🇦🇪") -> "🇦🇪 امارات"
            lower.contains("ca") || lower.contains("canada") || tag.contains("🇨🇦") -> "🇨🇦 کانادا"
            lower.contains("sg") || lower.contains("singapore") || tag.contains("🇸🇬") -> "🇸🇬 سنگاپور"
            lower.contains("se") || lower.contains("sweden") || tag.contains("🇸🇪") -> "🇸🇪 سوئد"
            lower.contains("ch") || lower.contains("switzerland") || tag.contains("🇨🇭") -> "🇨🇭 سوئیس"
            else -> "🌐 سرور بهینه"
        }
    }

    fun buildXrayJson(
        candidate: ServerCandidate,
        socksPort: Int,
        fragmentMode: Int = 0,
        httpPort: Int = -1
    ): String? {
        return try {
            val raw = candidate.rawUri
            val proxyOutbound = JSONObject().apply { put("tag", "proxy") }
            var useFrag = false

            when {
                raw.startsWith("vmess://", true) -> {
                    val jsonStr = decodeBase64Safe(raw.substringAfter("://").trim()) ?: return null
                    val obj = JSONObject(jsonStr)
                    val host = obj.optString("add")
                    val port = obj.optString("port", "443").toIntOrNull() ?: 443
                    val net = obj.optString("net", "tcp").ifBlank { "tcp" }
                    val tls = obj.optString("tls", "none").ifBlank { "none" }
                    val sni = obj.optString("sni").ifBlank { obj.optString("host").ifBlank { host } }
                    val path = obj.optString("path", "/").ifBlank { "/" }
                    val wsHost = obj.optString("host").ifBlank { sni }

                    proxyOutbound.put("protocol", "vmess")
                    val userObj = JSONObject().apply {
                        put("id", obj.optString("id"))
                        put("alterId", obj.optString("aid", "0").toIntOrNull() ?: 0)
                        put("security", obj.optString("scy", "auto").ifBlank { "auto" })
                    }
                    proxyOutbound.put("settings", JSONObject().put("vnext", JSONArray().put(JSONObject().apply {
                        put("address", host)
                        put("port", port)
                        put("users", JSONArray().put(userObj))
                    })))

                    useFrag = (fragmentMode > 0 && tls == "tls" && (net == "tcp" || net == "ws"))
                    proxyOutbound.put("streamSettings", JSONObject().apply {
                        put("network", net)
                        put("security", if (tls == "tls") "tls" else "none")
                        put("sockopt", JSONObject().apply {
                            put("tcpNoDelay", true)
                            put("tcpKeepAliveInterval", 25)
                            if (useFrag) {
                                put("dialerProxy", "fragment_out")
                                put("tcpFastOpen", true)
                            }
                        })
                        if (tls == "tls") put("tlsSettings", JSONObject().apply { put("serverName", sni); put("fingerprint", "chrome") })
                        if (net == "ws") put("wsSettings", JSONObject().apply { put("path", path); put("headers", JSONObject().put("Host", wsHost)) })
                    })
                }

                raw.startsWith("ss://", true) -> {
                    val clean = raw.substringBefore("#").substringAfter("://")
                    val decodedPart: String
                    val hostPort: String
                    if (clean.contains("@")) {
                        val userPart = clean.substringBefore("@")
                        decodedPart = if (userPart.contains(":")) userPart else (decodeBase64Safe(userPart) ?: return null)
                        hostPort = clean.substringAfter("@").substringBefore("?")
                    } else {
                        val full = decodeBase64Safe(clean.substringBefore("?")) ?: return null
                        decodedPart = full.substringBefore("@")
                        hostPort = full.substringAfter("@")
                    }
                    proxyOutbound.put("protocol", "shadowsocks")
                    proxyOutbound.put("settings", JSONObject().put("servers", JSONArray().put(JSONObject().apply {
                        put("address", hostPort.substringBefore(":"))
                        put("port", hostPort.substringAfter(":", "443").toIntOrNull() ?: 443)
                        put("method", decodedPart.substringBefore(":"))
                        put("password", decodedPart.substringAfter(":"))
                    })))
                    proxyOutbound.put("streamSettings", JSONObject().apply {
                        put("sockopt", JSONObject().apply {
                            put("tcpNoDelay", true)
                            put("tcpKeepAliveInterval", 25)
                        })
                    })
                }

                else -> {
                    val clean = raw.substringBefore("#")
                    val uri = URI(clean)
                    val userInfo = uri.userInfo ?: return null
                    val host = uri.host ?: return null
                    val port = if (uri.port > 0) uri.port else 443
                    val queryParams = (uri.rawQuery ?: "").split("&").mapNotNull {
                        val idx = it.indexOf('=')
                        if (idx > 0) it.substring(0, idx) to URLDecoder.decode(it.substring(idx + 1), "UTF-8") else null
                    }.toMap()

                    val security = queryParams["security"] ?: "none"
                    val networkRaw = queryParams["type"] ?: "tcp"
                    val network = if (networkRaw == "splithttp") "xhttp" else networkRaw
                    val sni = (queryParams["sni"] ?: queryParams["host"] ?: host).ifBlank { host }
                    val fp = (queryParams["fp"] ?: "chrome").ifBlank { "chrome" }
                    val pbk = queryParams["pbk"] ?: ""
                    val sid = queryParams["sid"] ?: ""
                    val path = (queryParams["path"] ?: "/").ifBlank { "/" }
                    val wsHost = (queryParams["host"] ?: sni).ifBlank { sni }

                    if (clean.startsWith("vless://", true)) {
                        proxyOutbound.put("protocol", "vless")
                        val userObj = JSONObject().apply {
                            put("id", userInfo)
                            put("encryption", "none")
                            if (security == "reality" || security == "tls") {
                                val flow = queryParams["flow"].orEmpty()
                                if (flow.isNotBlank()) put("flow", flow)
                            }
                        }
                        proxyOutbound.put("settings", JSONObject().put("vnext", JSONArray().put(JSONObject().apply {
                            put("address", host)
                            put("port", port)
                            put("users", JSONArray().put(userObj))
                        })))
                    } else if (clean.startsWith("trojan://", true)) {
                        proxyOutbound.put("protocol", "trojan")
                        proxyOutbound.put("settings", JSONObject().put("servers", JSONArray().put(JSONObject().apply {
                            put("address", host)
                            put("port", port)
                            put("password", URLDecoder.decode(userInfo, "UTF-8"))
                        })))
                    } else return null

                    // فرگمنت فقط روی TLS+WS/TCP اعمال شود و روی Reality خاموش بماند تا سرعت نیفتد
                    useFrag = (fragmentMode > 0 && security == "tls" && (network == "tcp" || network == "ws"))
                    proxyOutbound.put("streamSettings", JSONObject().apply {
                        put("network", network)
                        put("security", security)
                        put("sockopt", JSONObject().apply {
                            put("tcpNoDelay", true)
                            put("tcpKeepAliveInterval", 25)
                            if (useFrag) {
                                put("dialerProxy", "fragment_out")
                                put("tcpFastOpen", true)
                            }
                        })
                        if (security == "tls") {
                            put("tlsSettings", JSONObject().apply { put("serverName", sni); put("fingerprint", fp) })
                        } else if (security == "reality") {
                            if (pbk.isBlank()) return null
                            put("realitySettings", JSONObject().apply {
                                put("serverName", sni); put("fingerprint", fp); put("publicKey", pbk); put("shortId", sid)
                            })
                        }
                        when (network) {
                            "ws" -> put("wsSettings", JSONObject().apply { put("path", path); put("headers", JSONObject().put("Host", wsHost)) })
                            "xhttp" -> put("xhttpSettings", JSONObject().apply { put("path", path); put("host", wsHost) })
                            "grpc" -> put("grpcSettings", JSONObject().put("serviceName", queryParams["serviceName"] ?: ""))
                        }
                    })
                }
            }

            val outboundsArr = JSONArray()
                .put(proxyOutbound)
                .put(JSONObject().apply { put("tag", "direct"); put("protocol", "freedom") })
                .put(JSONObject().apply { put("tag", "block"); put("protocol", "blackhole") })

            if (useFrag) {
                val (lenStr, intStr) = if (fragmentMode == 2) "2-5" to "5-10" else "10-20" to "10-20"
                outboundsArr.put(JSONObject().apply {
                    put("tag", "fragment_out")
                    put("protocol", "freedom")
                    put("settings", JSONObject().put("fragment", JSONObject().apply {
                        put("packets", "tlshello"); put("length", lenStr); put("interval", intStr)
                    }))
                })
            }

            val sniffingObj = JSONObject().apply {
                put("enabled", true)
                put("destOverride", JSONArray().put("http").put("tls").put("quic"))
                put("routeOnly", false)
            }

            val inboundsArr = JSONArray().put(JSONObject().apply {
                put("tag", "socks_in")
                put("port", socksPort)
                put("listen", "127.0.0.1")
                put("protocol", "socks")
                put("sniffing", sniffingObj)
                put("settings", JSONObject().apply { put("auth", "noauth"); put("udp", true) })
                put("streamSettings", JSONObject().put("sockopt", JSONObject().apply {
                    put("tcpNoDelay", true)
                    put("tcpKeepAliveInterval", 15)
                }))
            })

            val inboundTags = JSONArray().put("socks_in")
            if (httpPort > 0) {
                inboundsArr.put(JSONObject().apply {
                    put("tag", "http_in")
                    put("port", httpPort)
                    put("listen", "127.0.0.1")
                    put("protocol", "http")
                    put("sniffing", sniffingObj)
                })
                inboundTags.put("http_in")
            }

            val rulesArr = JSONArray()
                .put(JSONObject().apply {
                    put("type", "field")
                    put("ip", JSONArray().put("10.10.34.0/24").put("2001:4188:2:600::/64"))
                    put("outboundTag", "block")
                })
                .put(JSONObject().apply {
                    put("type", "field")
                    put("network", "udp")
                    put("port", "443")
                    put("outboundTag", "block")
                })
                .put(JSONObject().apply {
                    put("type", "field")
                    put("domain", JSONArray().put("domain:ir").put("geosite:category-ir").put("geosite:private"))
                    put("outboundTag", "direct")
                })
                .put(JSONObject().apply {
                    put("type", "field")
                    put("ip", JSONArray().put("geoip:ir").put("geoip:private"))
                    put("outboundTag", "direct")
                })
                .put(JSONObject().apply {
                    put("type", "field")
                    put("inboundTag", inboundTags)
                    put("outboundTag", "proxy")
                })

            // افزایش connIdle به ۳۰۰ ثانیه برای جلوگیری از قطع شدن اتصال‌های زنده وسط چت، دانلود و گیم
            val policyObj = JSONObject().put("levels", JSONObject().put("0", JSONObject().apply {
                put("uplinkOnly", 2)
                put("downlinkOnly", 5)
                put("connIdle", 300)
            }))

            JSONObject().apply {
                put("log", JSONObject().put("loglevel", "error"))
                put("policy", policyObj)
                put("inbounds", inboundsArr)
                put("outbounds", outboundsArr)
                put("routing", JSONObject().apply {
                    put("domainStrategy", "IPIfNonMatch")
                    put("rules", rulesArr)
                })
            }.toString()
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeBase64Safe(raw: String): String? = try {
        var b64 = raw.trim().replace('-', '+').replace('_', '/')
        val pad = b64.length % 4
        if (pad == 1) null
        else {
            if (pad > 0) b64 += "=".repeat(4 - pad)
            String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
        }
    } catch (_: Throwable) {
        null
    }

    private fun tryDecodeBase64(input: String): String = try {
        if (input.contains("://")) input
        else decodeBase64Safe(input) ?: input
    } catch (_: Exception) {
        input
    }
}
