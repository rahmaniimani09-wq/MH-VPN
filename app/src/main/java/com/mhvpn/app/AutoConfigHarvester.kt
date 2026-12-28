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
import java.util.concurrent.CompletionService
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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
        "https://raw.githubusercontent.com/MMDMORGAN/MMD-LIST/refs/heads/main/mmdlist",
        "https://raw.githubusercontent.com/mcodersir/DicodeConfigChecker/refs/heads/main/sub.txt",
        "https://cdn.jsdelivr.net/gh/MohammadBahemmat/V2ray-Collector@main/Tested.txt",
        "https://cdn.jsdelivr.net/gh/rzashakeri/v2ray-configs@main/configs/vless.txt",
        "https://cdn.jsdelivr.net/gh/SoliSpirit/v2ray-configs@main/Protocols/vless.txt",
        "https://cdn.jsdelivr.net/gh/SoliSpirit/v2ray-configs@main/Protocols/vmess.txt",
        "https://cdn.jsdelivr.net/gh/SoliSpirit/v2ray-configs@main/Protocols/trojan.txt",
        "https://cdn.jsdelivr.net/gh/rzashakeri/v2ray-configs@main/configs/trojan.txt",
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

    private const val CACHE_TTL_MS = 2 * 60 * 1000L
    private const val DEAD_TTL_MS = 3 * 60 * 1000L

    private const val PREFS = "mh_vpn_harvest_state_v1"
    private const val KEY_DEAD = "dead"

    private val cachedByMode = ConcurrentHashMap<String, Pair<Long, List<ServerCandidate>>>()
    private val deadEndpoints = ConcurrentHashMap<String, Long>()
    private val deadLoadLock = Any()
    @Volatile private var deadStateLoaded = false

    @Volatile var lastHarvestedList: List<ServerCandidate> = emptyList()
    @Volatile var lastHarvestAtMs: Long = 0L
    @Volatile var lastHarvestFeedCount: Int = 0
    @Volatile var lastHarvestRawCount: Int = 0
    @Volatile var lastHarvestHealthyCount: Int = 0
    @Volatile var pinnedServer: ServerCandidate? = null

    /**
     * سرورهای مرده را روی دستگاه نگه می‌دارد تا بعد از بستن برنامه هم دوباره امتحان نشوند.
     * کلید: host:port|timestamp
     */
    private fun loadDeadFromDisk(context: Context) {
        if (deadStateLoaded) return
        synchronized(deadLoadLock) {
            if (deadStateLoaded) return
            val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_DEAD, "").orEmpty()
            val now = System.currentTimeMillis()
            for (line in raw.lines()) {
                val sep = line.lastIndexOf('|')
                if (sep <= 0) continue
                val key = line.substring(0, sep)
                val ts = line.substring(sep + 1).toLongOrNull() ?: continue
                if (now - ts <= DEAD_TTL_MS) deadEndpoints[key] = ts
            }
            deadStateLoaded = true
        }
    }

    private fun saveDeadToDisk(context: Context) {
        val now = System.currentTimeMillis()
        val lines = deadEndpoints.entries
            .filter { now - it.value <= DEAD_TTL_MS }
            .map { "${it.key}|${it.value}" }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_DEAD, lines.joinToString("\n"))
            .apply()
    }

    fun markDead(candidate: ServerCandidate, context: Context? = null) {
        deadEndpoints["${candidate.host}:${candidate.port}"] = System.currentTimeMillis()
        if (context != null) runCatching { saveDeadToDisk(context) }
    }

    fun clearDeadList(context: Context? = null) {
        deadEndpoints.clear()
        if (context != null) {
            deadStateLoaded = true
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(KEY_DEAD)
                .apply()
        }
    }

    fun markAlive(candidate: ServerCandidate, context: Context? = null) {
        deadEndpoints.remove("${candidate.host}:${candidate.port}")
        if (context != null) runCatching { saveDeadToDisk(context) }
    }

    fun isDead(candidate: ServerCandidate, context: Context? = null): Boolean {
        if (context != null) loadDeadFromDisk(context)
        val key = "${candidate.host}:${candidate.port}"
        val ts = deadEndpoints[key] ?: return false
        if (System.currentTimeMillis() - ts > DEAD_TTL_MS) {
            deadEndpoints.remove(key)
            return false
        }
        return true
    }

    /** زمان برقراری TCP را می‌سنجد؛ برای پروتکل‌های UDP زمان ساختگی جایگزین نمی‌شود. */
    fun pingCandidate(
        candidate: ServerCandidate,
        context: Context? = null,
        timeoutMs: Int = 1000
    ): ServerCandidate? {
        if (candidate.protocolType == "hysteria2" || candidate.protocolType == "tuic") {
            return candidate.copy(pingMs = -1L)
        }
        return try {
            val start = System.nanoTime()
            Socket().use { socket ->
                socket.connect(InetSocketAddress(candidate.host, candidate.port), timeoutMs)
            }
            candidate.copy(pingMs = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L))
        } catch (_: Throwable) {
            markDead(candidate, context)
            null
        }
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
        return harvestAndRankInternal(preferredCountry, filterMode, forceRefresh, onProgress, null, null)
    }

    /** نسخهٔ آگاه از context: مرده‌ها روی دستگاه ذخیره می‌شوند تا در اجرای بعدی هم کنار بروند. */
    fun harvestAndRankServers(
        context: Context,
        preferredCountry: String = "",
        filterMode: String = "ALL",
        forceRefresh: Boolean = false,
        onProgress: (String) -> Unit,
        onProgressDetail: ((String, Int) -> Unit)? = null
    ): List<ServerCandidate> {
        loadDeadFromDisk(context)
        return harvestAndRankInternal(preferredCountry, filterMode, forceRefresh, onProgress, context, onProgressDetail)
    }

    private fun harvestAndRankInternal(
        preferredCountry: String = "",
        filterMode: String = "ALL",
        forceRefresh: Boolean = false,
        onProgress: (String) -> Unit,
        context: Context? = null,
        onProgressDetail: ((String, Int) -> Unit)? = null
    ): List<ServerCandidate> {
        fun report(message: String, percent: Int) {
            onProgress(message)
            onProgressDetail?.invoke(message, percent.coerceIn(0, 100))
        }

        if (!forceRefresh) {
            pinnedServer?.let { pinned ->
                if (!isDead(pinned) &&
                    (preferredCountry.isBlank() || preferredCountry == "ALL" || pinned.country.contains(preferredCountry))) {
                    val others = lastHarvestedList.filter { it.id != pinned.id && !isDead(it) }
                    report("سرور انتخابی و ${others.size} سرور ذخیره‌شده آماده است...", 100)
                    return listOf(pinned) + others
                }
            }
        }

        val cacheKey = "${filterMode}_${preferredCountry.ifBlank { "ALL" }}"
        if (!forceRefresh) {
            cachedByMode[cacheKey]?.let { (ts, cachedList) ->
                val alive = cachedList.filter { !isDead(it) }
                if (alive.isNotEmpty() && (System.currentTimeMillis() - ts) < CACHE_TTL_MS) {
                    report("استفاده از لیست آماده سرورها (${alive.size} سرور)...", 100)
                    return alive
                }
            }
        } else {
            // اگر دریافت تازه شکست خورد، کش قدیمی نباید در تلاش بعدی دوباره جلو بیفتد.
            cachedByMode.remove(cacheKey)
        }

        val baseFeeds = when (filterMode) {
            "REALITY" -> realityFeeds
            "CDN_WS" -> cdnFeeds
            "SINGBOX" -> singBoxFeeds
            else -> tier1GeneralFeeds
        }

        // ده کانال تصادفی کنار همهٔ مخازن گیت‌هاب هم‌زمان خوانده می‌شوند تا هر بار بخش تازه‌تری از منابع دیده شود.
        val rotatingTgFeeds = telegramChannelPool.shuffled().take(10).map { "https://t.me/s/$it" }
        val combinedFeeds = (baseFeeds + rotatingTgFeeds).distinct()

        report("آماده‌سازی دریافت از ${combinedFeeds.size} منبع سرور...", 8)
        val fetchResult = fetchFeedBatch(
            feeds = combinedFeeds,
            maxLinks = 360,
            includeSingBoxOnly = (filterMode == "SINGBOX"),
            onProgress = onProgress,
            onProgressDetail = onProgressDetail,
            progressMsg = "دریافت هم‌زمان از مخازن پرسرعت و کانال‌های فعال..."
        )
        val rawLinks = fetchResult.links
        lastHarvestFeedCount = fetchResult.feedsOk
        lastHarvestRawCount = rawLinks.size

        if (rawLinks.isEmpty() || FreeOfficialCores.isAborted) {
            lastHarvestHealthyCount = 0
            if (forceRefresh && !FreeOfficialCores.isAborted) {
                lastHarvestedList = emptyList()
                report("هیچ سروری از منابع دریافت نشد؛ اتصال اینترنت را بررسی کنید.", 100)
            }
            return emptyList()
        }
        report("دریافت از ${fetchResult.feedsOk}/${fetchResult.feedsTotal} منبع: ${rawLinks.size} پیوند سرور", 46)
        report("سنجش هم‌زمان اتصال ${rawLinks.size} سرور کشف‌شده...", 48)

        val pool = Executors.newFixedThreadPool(48)
        val completion: CompletionService<ServerCandidate?> = ExecutorCompletionService(pool)
        rawLinks.forEachIndexed { idx, link ->
            completion.submit {
                if (FreeOfficialCores.isAborted) return@submit null
                parseAndTcpPing(link, idx)
            }
        }

        val seenEndpoints = HashSet<String>()
        val healthy = mutableListOf<ServerCandidate>()
        val pingDeadline = System.currentTimeMillis() + 7000L
        val total = rawLinks.size
        var completed = 0
        while (completed < total && !FreeOfficialCores.isAborted) {
            val remaining = pingDeadline - System.currentTimeMillis()
            if (remaining <= 0L) break
            val future = try {
                completion.poll(remaining, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            } ?: break
            completed++
            val cand = runCatching { future.get() }.getOrNull()
            if (cand != null && !isDead(cand)) {
                val epKey = "${cand.host}:${cand.port}"
                if (seenEndpoints.add(epKey)) healthy.add(cand)
            }
            if (completed == total || completed % 20 == 0) {
                val percent = 48 + ((completed * 44) / total.coerceAtLeast(1))
                report("سنجش اتصال سرورها ($completed/$total • ${healthy.size} سالم)...", percent)
            }
        }
        try { pool.shutdownNow() } catch (_: Throwable) { }
        try { pool.awaitTermination(1200L, TimeUnit.MILLISECONDS) } catch (_: Throwable) { }
        if (context != null) runCatching { saveDeadToDisk(context) }
        lastHarvestHealthyCount = healthy.size

        val sorted = if (filterMode == "SINGBOX") {
            healthy.sortedWith(compareBy<ServerCandidate> {
                if (it.protocolType == "hysteria2" || it.protocolType == "tuic") 0 else 1
            }.thenBy { it.pingMs })
        } else {
            healthy.filter { it.protocolType != "hysteria2" && it.protocolType != "tuic" }.sortedBy { it.pingMs }
        }

        // در دریافت تازه، فهرست نمایشی هم باید جایگزین شود؛ نتیجهٔ خالی نباید سرورهای قدیمی را نگه دارد.
        lastHarvestedList = sorted.take(120)
        lastHarvestAtMs = System.currentTimeMillis()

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

        // تنوع: اگر همیشه فقط سریع‌ترین‌ها اول امتحان شوند، هر بار همان چند سرور قدیمی
        // انتخاب می‌شوند. نیمهٔ بهتر لیست را تصادفی می‌کنیم تا هر اتصال سرورهای تازه‌تری
        // ببیند، ولی کیفیت (پینگ پایین) حفظ شود.
        val finalList = if (result.size > 16) {
            val half = result.size / 2
            (result.take(half).shuffled() + result.drop(half)).take(60)
        } else {
            result.take(60)
        }
        if (finalList.isNotEmpty()) {
            cachedByMode[cacheKey] = System.currentTimeMillis() to finalList
        }
        report(
            "آماده شد: ${finalList.size} سرور برتر از ${healthy.size} سرور سالم • ${fetchResult.feedsOk}/${fetchResult.feedsTotal} منبع",
            100
        )
        return finalList
    }

    private data class FeedFetchResult(
        val links: List<String>,
        val feedsOk: Int,
        val feedsTotal: Int
    )

    private fun fetchFeedBatch(
        feeds: List<String>,
        maxLinks: Int,
        includeSingBoxOnly: Boolean,
        onProgress: (String) -> Unit,
        onProgressDetail: ((String, Int) -> Unit)?,
        progressMsg: String
    ): FeedFetchResult {
        onProgress(progressMsg)
        onProgressDetail?.invoke(progressMsg, 10)
        val client = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        val fetchPool = Executors.newFixedThreadPool(feeds.size.coerceAtMost(16))
        val completion = ExecutorCompletionService<List<String>>(fetchPool)
        feeds.forEach { url ->
            completion.submit {
                if (FreeOfficialCores.isAborted) return@submit emptyList()
                try {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) MH-VPN/2.1.8.1")
                        .build()
                    client.newCall(req).execute().use { resp ->
                        val body = resp.body?.string()?.trim().orEmpty()
                        if (!resp.isSuccessful || body.isEmpty()) return@submit emptyList()

                        val extracted = if (url.contains("t.me/s/")) {
                            val cleanHtml = body
                                .replace("&amp;", "&")
                                .replace("<br/>", "\n")
                                .replace("<br>", "\n")
                            linkExtractRegex.findAll(cleanHtml).map { it.value.trim() }.toList().takeLast(60).reversed()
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
                        }.shuffled().take(80)
                    }
                } catch (_: Throwable) {
                    emptyList()
                }
            }
        }

        val perFeedLists = mutableListOf<List<String>>()
        val fetchDeadline = System.currentTimeMillis() + 9000L
        var completed = 0
        var feedsOk = 0
        while (completed < feeds.size && !FreeOfficialCores.isAborted) {
            val rem = fetchDeadline - System.currentTimeMillis()
            if (rem <= 0L) break
            val future = try {
                completion.poll(rem, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            } ?: break
            completed++
            val list = runCatching { future.get() }.getOrNull()
            if (!list.isNullOrEmpty()) {
                perFeedLists.add(list)
                feedsOk++
            }
            val percent = 10 + ((completed * 34) / feeds.size.coerceAtLeast(1))
            onProgressDetail?.invoke("دریافت فهرست منابع ($completed/${feeds.size})...", percent)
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
        return FeedFetchResult(links.toList(), feedsOk, feeds.size)
    }

    fun rePingExistingServers(servers: List<ServerCandidate>): List<ServerCandidate> {
        if (servers.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(16)
        val futures = servers.map { srv ->
            pool.submit<ServerCandidate?> {
                if (srv.protocolType == "hysteria2" || srv.protocolType == "tuic") {
                    return@submit srv.copy(pingMs = -1L)
                }
                val start = System.nanoTime()
                val ok = try {
                    Socket().use { it.connect(InetSocketAddress(srv.host, srv.port), 1200); true }
                } catch (_: Exception) { false }
                if (ok) srv.copy(pingMs = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)) else null
            }
        }
        pool.shutdown()
        val updated = mutableListOf<ServerCandidate>()
        for (f in futures) {
            try { f.get(2000, TimeUnit.MILLISECONDS)?.let { updated.add(it) } } catch (_: Throwable) { }
        }
        try { pool.shutdownNow() } catch (_: Throwable) { }
        val sorted = updated.sortedWith(compareBy<ServerCandidate> { it.pingMs <= 0L }.thenBy { it.pingMs })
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
            ServerCandidate("srv_$index", uriStr, tag, detectCountryFromTag(tag), host, port, pType, -1L)
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseAndTcpPing(uriStr: String, index: Int): ServerCandidate? {
        val cand = parseCandidateOnly(uriStr, index) ?: return null
        if (isDead(cand)) return null
        return pingCandidate(cand)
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
        httpPort: Int = -1,
        adBlock: Boolean = false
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
            rulesArr.put(JSONObject().apply {
                put("type", "field")
                put("domain", JSONArray().apply {
                    for (domain in AdBlock.TELEGRAM_EXCLUDED_DOMAINS) put("domain:$domain")
                })
                put("outboundTag", "proxy")
            })
            if (adBlock) {
                val adDomains = JSONArray()
                for (domain in AdBlock.BLOCKED_DOMAINS) adDomains.put("domain:$domain")
                rulesArr.put(JSONObject().apply {
                    put("type", "field")
                    put("domain", adDomains)
                    put("outboundTag", "block")
                })
            }
            rulesArr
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
