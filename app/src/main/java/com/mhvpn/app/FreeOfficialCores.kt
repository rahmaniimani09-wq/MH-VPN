package com.mhvpn.app

import android.content.Context
import android.content.SharedPreferences
import android.net.VpnService
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.lang.reflect.Proxy as ReflectProxy
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

object FreeOfficialCores {

    @Volatile var activeSocksPort: Int = -1
    @Volatile var activeHttpPort: Int = -1
    @Volatile var lastMeasuredPingMs: Long = 0L
    @Volatile var activeServerCountry: String = "🌐 سرور بهینه"
    @Volatile var isAborted: Boolean = false

    private const val FAST_CACHE_PREFS = "mh_vpn_fast_cache_v209"
    private const val DNSTT_PREFS = "mh_vpn_dnstt_prefs"
    private const val MAX_SAVED_POOL = 5
    /** عمر سرور برندهٔ ذخیره‌شده؛ بعد از این مدت دیگر اول امتحان نمی‌شود. */
    private const val SAVED_POOL_TTL_MS = 3 * 60 * 60 * 1000L

    private val coreLock = Any()
    @Volatile private var activeController: Any? = null
    @Volatile private var activeDnsttProcess: Process? = null
    @Volatile private var envInitialized = false

    data class DnsttConfig(
        val domain: String,
        val publicKey: String,
        val resolver: String
    )

    fun getDnsttConfig(context: Context): DnsttConfig {
        val p = context.getSharedPreferences(DNSTT_PREFS, Context.MODE_PRIVATE)
        return DnsttConfig(
            domain = p.getString("domain", "").orEmpty().trim(),
            publicKey = p.getString("pubkey", "").orEmpty().trim(),
            resolver = p.getString("resolver", "AUTO").orEmpty().trim().ifBlank { "AUTO" }
        )
    }

    fun saveDnsttConfig(context: Context, domain: String, publicKey: String, resolver: String) {
        context.getSharedPreferences(DNSTT_PREFS, Context.MODE_PRIVATE).edit()
            .putString("domain", domain.trim())
            .putString("pubkey", publicKey.trim())
            .putString("resolver", resolver.trim().ifBlank { "AUTO" })
            .apply()
    }

    fun findFreeLocalPort(): Int {
        return try {
            ServerSocket(0).use { it.localPort }
        } catch (_: Throwable) {
            10808 + (System.nanoTime() % 500).toInt().coerceAtLeast(0)
        }
    }

    private fun candidateLatency(candidate: AutoConfigHarvester.ServerCandidate): String = when {
        candidate.pingMs > 0L -> "TCP ${candidate.pingMs}ms"
        candidate.protocolType == "hysteria2" || candidate.protocolType == "tuic" -> "UDP • تأخیر نامشخص"
        else -> "تأخیر اندازه‌گیری‌نشده"
    }

    fun startXraySmartAuto(
        context: Context,
        vpnService: VpnService,
        preferredCountry: String = "ALL",
        forceNextServer: Boolean = false,
        fragmentMode: Int = 0,
        onLog: (String) -> Unit
    ): Int {
        return runStableSingleCorePipeline(
            context = context,
            vpnService = vpnService,
            preferredRegion = preferredCountry,
            filterMode = "ALL",
            fragmentMode = fragmentMode,
            forceRefresh = forceNextServer,
            engineTitle = "اتصال هوشمند خودکار",
            onLog = onLog
        )
    }

    fun startRealityEngine(
        context: Context,
        vpnService: VpnService,
        preferredRegion: String = "ALL",
        onLog: (String) -> Unit
    ): Int {
        return runStableSingleCorePipeline(
            context = context,
            vpnService = vpnService,
            preferredRegion = preferredRegion,
            filterMode = "REALITY",
            fragmentMode = 0,
            forceRefresh = false,
            engineTitle = "سپر ضد‌فیلتر پیشرفته",
            onLog = onLog
        )
    }

    fun startLanternCdnEngine(
        context: Context,
        vpnService: VpnService,
        preferredRegion: String = "ALL",
        fragmentMode: Int = 1,
        onLog: (String) -> Unit
    ): Int {
        return runStableSingleCorePipeline(
            context = context,
            vpnService = vpnService,
            preferredRegion = preferredRegion,
            filterMode = "CDN_WS",
            fragmentMode = fragmentMode,
            forceRefresh = false,
            engineTitle = "پل ابری ضد‌اختلال",
            onLog = onLog
        )
    }

    /**
     * حالت توربو و گیمینگ (موتور مستقل Sing-box با پشتیبانی Hysteria2 / TUIC)
     */
    fun startSingBoxEngine(
        context: Context,
        vpnService: VpnService,
        preferredRegion: String = "ALL",
        forceNextServer: Boolean = false,
        onLog: (String) -> Unit
    ): Int {
        isAborted = false
        stopAll()

        if (!SingBoxEngine.isAvailable(context)) {
            onLog("✕ هسته حالت توربو در این دستگاه یافت نشد؛ روی «اتصال هوشمند خودکار» تست کنید.")
            return -1
        }

        val regionKey = preferredRegion.ifBlank { "ALL" }
        val prefs = context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
        val poolPrefKey = "pool_SINGBOX_${regionKey}_${NetworkSmartAnalyzer.networkKey(context)}"
        val adBlock = AdBlock.isEnabled(context)
        val balancerOn = NetworkSmartAnalyzer.isBalancerEnabled(context)

        if (!forceNextServer) {
            AutoConfigHarvester.pinnedServer?.let { pinned ->
                if (!isAborted && !AutoConfigHarvester.isDead(pinned, context) && SingBoxConfigBuilder.isSupportedUri(pinned.rawUri)) {
                    onLog("🚀 تست مستقیم روی سرور انتخابی: ${pinned.country}...")
                    val reachable = AutoConfigHarvester.pingCandidate(pinned, context)
                    if (reachable != null) {
                        val port = trySingleSingBoxCandidate(context, reachable, prefs, poolPrefKey, strictSpeed = false, onLog = onLog, adBlock = adBlock)
                        if (port > 0) {
                            AutoConfigHarvester.markAlive(reachable, context)
                            return port
                        }
                    }
                    AutoConfigHarvester.markDead(pinned, context)
                }
            }
        }

        if (isAborted) return -1

        // مسیر سریع: سرورهای تأییدشدهٔ ذخیره‌شده بدون خواندن دوبارهٔ فیدها (~۲ ثانیه).
        val cachedAlive = aliveCached(prefs, poolPrefKey)
        if (balancerOn && cachedAlive.size >= 2) {
            val port = tryBalancer(context, cachedAlive.map { it.rawUri }, prefs, poolPrefKey, adBlock, onLog)
            if (port > 0) return port
            if (isAborted) return -1
        }
        for ((idx, cand) in cachedAlive.take(2).withIndex()) {
            if (isAborted) return -1
            onLog("⚡ تلاش سریع با سرور ذخیره‌شده #${idx + 1} (${candidateLatency(cand)})...")
            val port = trySingleSingBoxCandidate(context, cand, prefs, poolPrefKey, strictSpeed = false, onLog = onLog, adBlock = adBlock)
            if (port > 0) {
                AutoConfigHarvester.markAlive(cand, context)
                return port
            }
            AutoConfigHarvester.markDead(cand, context)
        }

        // هر اتصال، فیدها را تازه می‌خواند؛ سرورهای ذخیره‌شده فقط آخرین راه برگشت‌اند.
        AutoConfigHarvester.clearDeadList(context)
        val candidates = AutoConfigHarvester.harvestAndRankServers(
            context = context,
            preferredCountry = regionKey,
            filterMode = "SINGBOX",
            forceRefresh = true,
            onProgress = onLog
        )

        if (balancerOn && candidates.size >= 2 && !isAborted) {
            val port = tryBalancer(context, candidates.take(6).map { it.rawUri }, prefs, poolPrefKey, adBlock, onLog)
            if (port > 0) return port
            if (isAborted) return -1
            onLog("⚠ بالانسر بالا نیامد؛ اتصال تک‌سروره امتحان می‌شود...")
        }

        val attempted = HashSet<String>()
        for ((idx, cand) in candidates.take(18).withIndex()) {
            if (isAborted) return -1
            if (!attempted.add("${cand.host}:${cand.port}")) continue
            if (AutoConfigHarvester.isDead(cand)) continue
            if (!SingBoxConfigBuilder.isSupportedUri(cand.rawUri)) continue
            onLog("تست سرور تازهٔ توربو #${idx + 1}: ${cand.country} • ${candidateLatency(cand)}...")
            val port = trySingleSingBoxCandidate(context, cand, prefs, poolPrefKey, strictSpeed = (idx < 4), onLog = onLog, adBlock = adBlock)
            if (port > 0) {
                AutoConfigHarvester.markAlive(cand, context)
                return port
            }
            AutoConfigHarvester.markDead(cand, context)
        }

        if (!isAborted) {
            for ((idx, uri) in loadSavedPool(prefs, poolPrefKey).withIndex()) {
                if (isAborted) return -1
                val saved = AutoConfigHarvester.parseCandidateOnly(uri, 950 + idx) ?: continue
                if (!attempted.add("${saved.host}:${saved.port}") || AutoConfigHarvester.isDead(saved, context)) continue
                val cand = AutoConfigHarvester.pingCandidate(saved, context) ?: continue
                onLog("تست نهایی سرور ذخیره‌شده #${idx + 1} (${cand.country})...")
                val port = trySingleSingBoxCandidate(context, cand, prefs, poolPrefKey, strictSpeed = false, onLog = onLog, adBlock = adBlock)
                if (port > 0) {
                    AutoConfigHarvester.markAlive(cand, context)
                    return port
                }
                AutoConfigHarvester.markDead(cand, context)
            }
        }

        onLog("✕ هیچ سرور سالمی در حالت توربو پاسخ نداد.")
        return -1
    }

    private fun trySingleSingBoxCandidate(
        context: Context,
        candidate: AutoConfigHarvester.ServerCandidate,
        prefs: SharedPreferences,
        poolPrefKey: String,
        strictSpeed: Boolean,
        onLog: (String) -> Unit,
        adBlock: Boolean = false
    ): Int {
        if (isAborted) return -1
        stopAll()

        val socksPort = findFreeLocalPort()
        val cfgJson = SingBoxConfigBuilder.buildConfig(candidate.rawUri, socksPort, adBlock)
        if (cfgJson == null) {
            onLog("⚠ پیوند سرور ${candidate.country} به کانفیگ sing-box تبدیل نشد؛ نامزد رد شد.")
            return -1
        }

        if (!SingBoxEngine.start(context, cfgJson, socksPort, onLog = onLog)) {
            SingBoxEngine.stop()
            return -1
        }

        synchronized(coreLock) {
            activeSocksPort = socksPort
            activeHttpPort = -1
        }

        try {
            if (isAborted) {
                stopAll()
                return -1
            }

            val probe = SingBoxEngine.measureRealSpeedThroughSocks(socksPort)
            if (!probe.ok) onLog("⚠ آزمون خروجی sing-box ناموفق بود: ${probe.failureReason ?: "TLS مقصدها پاسخ ندادند"}.")
            if (probe.ok && !isAborted) {
                if (strictSpeed && probe.speedKbps in 1..45 && probe.realPingMs > 2000L) {
                    onLog("⏭ سرور کند بود (${probe.realPingMs}ms • ${probe.speedKbps} KB/s)؛ بررسی سرور سریع‌تر...")
                    stopAll()
                    return -1
                }

                synchronized(coreLock) {
                    lastMeasuredPingMs = probe.realPingMs.coerceAtLeast(1L)
                    activeServerCountry = candidate.country
                }
                saveWinnerToPool(prefs, poolPrefKey, candidate.rawUri)
                val speedText = if (probe.speedKbps > 0) " • ${probe.speedKbps} KB/s" else ""
                onLog("✓ حالت توربو متصل شد: ${candidate.country} (${probe.realPingMs}ms$speedText)")
                return socksPort
            }
        } catch (t: Throwable) {
            onLog("⚠ خطای سنجش سرور sing-box: ${rootCauseText(t)}")
        }

        stopAll()
        return -1
    }

    /**
     * بالانسر چندسروره را بالا می‌آورد: چند سرور در یک گروه urltest قرار می‌گیرند تا
     * هسته خودش سرور سالم را نگه دارد و در صورت افت، بدون قطعی سوییچ کند.
     */
    private fun tryBalancer(
        context: Context,
        uris: List<String>,
        prefs: SharedPreferences,
        poolPrefKey: String,
        adBlock: Boolean,
        onLog: (String) -> Unit
    ): Int {
        if (isAborted) return -1
        val picked = uris.filter { SingBoxConfigBuilder.isSupportedUri(it) }
            .distinct()
            .take(5)
        if (picked.size < 2) return -1

        stopAll()
        val socksPort = findFreeLocalPort()
        val cfgJson = SingBoxConfigBuilder.buildBalancerConfig(
            rawUris = picked,
            localSocksPort = socksPort,
            adblock = adBlock,
            maxServers = 5
        ) ?: run {
            onLog("⚠ ساخت کانفیگ بالانسر sing-box ناموفق بود.")
            return -1
        }

        if (!SingBoxEngine.start(context, cfgJson, socksPort, onLog = onLog)) {
            SingBoxEngine.stop()
            return -1
        }
        synchronized(coreLock) {
            activeSocksPort = socksPort
            activeHttpPort = -1
        }

        onLog("⚖ بالانسر ${picked.size} سروره فعال شد؛ تست عبور داده...")
        try {
            if (isAborted) {
                stopAll()
                return -1
            }
            val probe = SingBoxEngine.measureRealSpeedThroughSocks(socksPort)
            if (!probe.ok) onLog("⚠ آزمون خروجی sing-box ناموفق بود: ${probe.failureReason ?: "TLS مقصدها پاسخ ندادند"}.")
            if (probe.ok && !isAborted) {
                synchronized(coreLock) {
                    lastMeasuredPingMs = probe.realPingMs.coerceAtLeast(1L)
                    activeServerCountry = "⚖ بالانسر ${picked.size} سروره"
                }
                saveWinnerToPool(prefs, poolPrefKey, picked.first())
                val speedText = if (probe.speedKbps > 0) " • ${probe.speedKbps} KB/s" else ""
                onLog("✓ بالانسر متصل شد (${probe.realPingMs}ms$speedText)")
                return socksPort
            }
        } catch (t: Throwable) {
            onLog("⚠ خطای سنجش بالانسر sing-box: ${rootCauseText(t)}")
        }

        stopAll()
        return -1
    }

    /** سرورهای تأییدشدهٔ ذخیره‌شده را با پینگ سریع بررسی می‌کند (بدون دریافت فید). */
    private fun aliveCached(
        prefs: SharedPreferences,
        poolPrefKey: String
    ): List<AutoConfigHarvester.ServerCandidate> {
        val saved = loadSavedPool(prefs, poolPrefKey)
            .mapNotNull { AutoConfigHarvester.parseCandidateOnly(it) }
            .filter { !isAborted && SingBoxConfigBuilder.isSupportedUri(it.rawUri) }
        if (saved.isEmpty()) return emptyList()
        val executor = Executors.newFixedThreadPool(saved.size.coerceAtMost(8))
        val futures = saved.map { candidate ->
            executor.submit<AutoConfigHarvester.ServerCandidate?> {
                AutoConfigHarvester.pingCandidate(candidate, null, 900)
            }
        }
        executor.shutdown()
        val alive = ArrayList<AutoConfigHarvester.ServerCandidate>()
        for (future in futures) {
            try {
                future.get(1400, TimeUnit.MILLISECONDS)?.let { alive.add(it) }
            } catch (_: Throwable) {
            }
        }
        try {
            executor.shutdownNow()
        } catch (_: Throwable) {
        }
        return alive.sortedBy { it.pingMs }
    }

    /**
     * حالت اضطراری (اینترنت ملی)
     */
    fun startDnsttEngine(
        context: Context,
        vpnService: VpnService,
        onLog: (String) -> Unit
    ): Int {
        isAborted = false
        stopAll()

        val cfg = getDnsttConfig(context)
        if (cfg.domain.isBlank() || cfg.publicKey.isBlank()) {
            onLog("⚠ مشخصات سرور اضطراری (دامنه و Public Key) تنظیم نشده است.")
            onLog("از منوی تنظیمات ← «تنظیمات حالت اضطراری» دامنه و کلید عمومی را وارد کنید.")
            return -1
        }

        val nativeDir = context.applicationInfo.nativeLibraryDir
        val dnsttBin = File(nativeDir, "libdnstt.so")
        if (!dnsttBin.exists()) {
            onLog("✕ هسته حالت اضطراری در این نسخه یافت نشد (${dnsttBin.absolutePath}).")
            return -1
        }
        if (!dnsttBin.canExecute()) {
            onLog("✕ فایل هسته DNSTT قابلیت اجرا ندارد (${dnsttBin.absolutePath}).")
            return -1
        }

        val resolversToTry = if (cfg.resolver.equals("AUTO", ignoreCase = true)) {
            listOf(
                "178.22.122.100",
                "185.51.200.2",
                "10.202.10.202",
                "217.218.155.155",
                "8.8.8.8",
                "1.1.1.1"
            )
        } else {
            listOf(cfg.resolver)
        }

        for (resolver in resolversToTry) {
            if (isAborted) return -1
            val socksPort = findFreeLocalPort()
            val cmd = mutableListOf(dnsttBin.absolutePath)
            when {
                resolver.startsWith("https://", ignoreCase = true) -> {
                    cmd.add("-doh"); cmd.add(resolver)
                }
                resolver.startsWith("tls://", ignoreCase = true) -> {
                    cmd.add("-dot"); cmd.add(resolver.substringAfter("://"))
                }
                else -> {
                    val hostPort = if (resolver.contains(":")) resolver else "$resolver:53"
                    cmd.add("-udp"); cmd.add(hostPort)
                }
            }
            cmd.add("-pubkey"); cmd.add(cfg.publicKey)
            cmd.add(cfg.domain)
            cmd.add("127.0.0.1:$socksPort")

            onLog("📡 راه‌اندازی حالت اضطراری روی Resolver: $resolver ...")
            try {
                val proc = ProcessBuilder(cmd)
                    .redirectErrorStream(true)
                    .start()
                val lastDiagnostic = AtomicReference<String?>(null)
                val loggedErrors = AtomicInteger(0)
                Thread({
                    runCatching {
                        proc.inputStream.bufferedReader().useLines { lines ->
                            lines.forEach { line ->
                                if (line.isBlank()) return@forEach
                                if (line.contains("error", ignoreCase = true) ||
                                    line.contains("failed", ignoreCase = true) ||
                                    line.contains("refused", ignoreCase = true)
                                ) {
                                    val detail = line.take(180)
                                    lastDiagnostic.set(detail)
                                    if (loggedErrors.incrementAndGet() <= 5) onLog("⚠ DNSTT: $detail")
                                }
                            }
                        }
                    }
                }, "mh-dnstt-log").apply { isDaemon = true }.start()

                var portReady = false
                for (i in 0 until 20) {
                    if (isAborted || !proc.isAlive) break
                    Thread.sleep(150)
                    portReady = try {
                        Socket().use { s ->
                            s.connect(InetSocketAddress("127.0.0.1", socksPort), 300)
                            true
                        }
                    } catch (_: Throwable) {
                        false
                    }
                    if (portReady) break
                }

                if (portReady && proc.isAlive && !isAborted) {
                    synchronized(coreLock) {
                        activeDnsttProcess = proc
                        activeSocksPort = socksPort
                        activeHttpPort = -1
                        activeServerCountry = "📡 حالت اضطراری"
                    }
                    onLog("✓ حالت اضطراری برقرار شد (پورت محلی: $socksPort)")
                    return socksPort
                } else {
                    if (!isAborted) {
                        val exitCode = runCatching { proc.exitValue() }.getOrNull()
                        val exitText = exitCode?.let { " (کد خروج $it)" }.orEmpty()
                        val detail = lastDiagnostic.get()?.let { " • $it" }.orEmpty()
                        onLog("✕ DNSTT روی Resolver $resolver طی ۳ ثانیه پورت SOCKS را آماده نکرد$exitText$detail")
                    }
                    try { proc.destroyForcibly() } catch (_: Throwable) { }
                }
            } catch (e: Throwable) {
                onLog("✕ خطا در اجرای DNSTT روی $resolver: ${rootCauseText(e)}")
            }
        }

        onLog("✕ اتصال اضطراری برقرار نشد. از صحت دامنه، کلید عمومی و Resolver مطمئن شوید.")
        return -1
    }

    /**
     * پایپ‌لاین سریع با حذف معطلی سرورهای مرده و رد کردن سرورهای خیلی کند
     */
    private fun runStableSingleCorePipeline(
        context: Context,
        vpnService: VpnService,
        preferredRegion: String,
        filterMode: String,
        fragmentMode: Int,
        forceRefresh: Boolean,
        engineTitle: String,
        onLog: (String) -> Unit
    ): Int {
        isAborted = false
        stopAll()
        ensureXrayEnv(context, onLog)

        val regionKey = preferredRegion.ifBlank { "ALL" }
        val prefs = context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
        val poolPrefKey = "pool_${filterMode}_${regionKey}_${NetworkSmartAnalyzer.networkKey(context)}"
        val adBlock = AdBlock.isEnabled(context)

        val attempted = HashSet<String>()

        // سرور دستی فقط تا وقتی سالم است و کاربر «سرور بعدی» نخواسته، اولویت دارد.
        if (!forceRefresh) {
            AutoConfigHarvester.pinnedServer?.let { pinned ->
                if (!isAborted && !AutoConfigHarvester.isDead(pinned, context) &&
                    pinned.protocolType != "hysteria2" && pinned.protocolType != "tuic") {
                    attempted.add("${pinned.host}:${pinned.port}")
                    onLog("تست مستقیم سرور انتخابی: ${pinned.country}...")
                    val reachable = AutoConfigHarvester.pingCandidate(pinned, context)
                    if (reachable != null) {
                        val port = trySingleCandidateStable(context, reachable, vpnService, fragmentMode, prefs, poolPrefKey, strictSpeed = false, onLog = onLog, adBlock = adBlock)
                        if (port > 0) {
                            AutoConfigHarvester.markAlive(reachable, context)
                            return port
                        }
                    }
                    AutoConfigHarvester.markDead(pinned, context)
                    onLog("سرور انتخابی پاسخ نداد؛ جستجوی سرورهای تازه...")
                }
            }
        }

        if (isAborted) return -1

        // مسیر سریع: سرورهای تأییدشدهٔ ذخیره‌شده بدون دریافت دوبارهٔ فیدها (~۲ ثانیه).
        for ((idx, cand) in aliveCached(prefs, poolPrefKey).take(2).withIndex()) {
            if (isAborted) return -1
            if (!attempted.add("${cand.host}:${cand.port}") || AutoConfigHarvester.isDead(cand, context)) continue
            onLog("⚡ تلاش سریع با سرور ذخیره‌شده #${idx + 1} (${candidateLatency(cand)})...")
            val port = trySingleCandidateStable(context, cand, vpnService, fragmentMode, prefs, poolPrefKey, strictSpeed = false, onLog = onLog, adBlock = adBlock)
            if (port > 0) {
                AutoConfigHarvester.markAlive(cand, context)
                return port
            }
            AutoConfigHarvester.markDead(cand, context)
        }

        if (isAborted) return -1

        // هر اتصال ابتدا فیدهای عمومی را دوباره دریافت و پینگ می‌کند؛ pool قدیمی جلوتر از آن نیست.
        AutoConfigHarvester.clearDeadList(context)
        val candidates = AutoConfigHarvester.harvestAndRankServers(
            context = context,
            preferredCountry = regionKey,
            filterMode = filterMode,
            forceRefresh = true,
            onProgress = onLog
        )
        for ((idx, cand) in candidates.take(18).withIndex()) {
            if (isAborted) return -1
            if (!attempted.add("${cand.host}:${cand.port}") || AutoConfigHarvester.isDead(cand)) continue
            onLog("تست سرور تازه #${idx + 1}: ${cand.country} • ${candidateLatency(cand)}...")
            val port = trySingleCandidateStable(context, cand, vpnService, fragmentMode, prefs, poolPrefKey, strictSpeed = (idx < 4), onLog = onLog, adBlock = adBlock)
            if (port > 0) {
                AutoConfigHarvester.markAlive(cand, context)
                return port
            }
            AutoConfigHarvester.markDead(cand, context)
        }

        // اگر موج اول جواب نداد، منبع‌ها و کانال‌های چرخشی را یک بار دیگر تازه می‌خوانیم.
        if (!isAborted) {
            onLog("دریافت دوبارهٔ فهرست تازه از منابع دیگر...")
            val fresh = AutoConfigHarvester.harvestAndRankServers(
                context = context,
                preferredCountry = regionKey,
                filterMode = filterMode,
                forceRefresh = true,
                onProgress = onLog
            )
            for ((idx, cand) in fresh.take(14).withIndex()) {
                if (isAborted) return -1
                if (!attempted.add("${cand.host}:${cand.port}") || AutoConfigHarvester.isDead(cand)) continue
                onLog("تست سرور جایگزین #${idx + 1}: ${cand.country}...")
                val port = trySingleCandidateStable(context, cand, vpnService, fragmentMode, prefs, poolPrefKey, strictSpeed = false, onLog = onLog, adBlock = adBlock)
                if (port > 0) {
                    AutoConfigHarvester.markAlive(cand, context)
                    return port
                }
                AutoConfigHarvester.markDead(cand, context)
            }
        }

        // سرورهای برندهٔ قبلی فقط fallback هستند و تنها بعد از شکست منابع تازه امتحان می‌شوند.
        if (!isAborted) {
            for ((idx, uri) in loadSavedPool(prefs, poolPrefKey).withIndex()) {
                if (isAborted) return -1
                val saved = AutoConfigHarvester.parseCandidateOnly(uri, 900 + idx) ?: continue
                if (!attempted.add("${saved.host}:${saved.port}") || AutoConfigHarvester.isDead(saved, context)) continue
                val cand = AutoConfigHarvester.pingCandidate(saved, context) ?: continue
                onLog("تست نهایی سرور ذخیره‌شده #${idx + 1} (${cand.country})...")
                val port = trySingleCandidateStable(context, cand, vpnService, fragmentMode, prefs, poolPrefKey, strictSpeed = false, onLog = onLog, adBlock = adBlock)
                if (port > 0) {
                    AutoConfigHarvester.markAlive(cand, context)
                    return port
                }
                AutoConfigHarvester.markDead(cand, context)
            }
        }

        onLog("✕ هیچ سرور سالمی در $engineTitle پاسخ نداد.")
        return -1
    }

    private fun trySingleCandidateStable(
        context: Context,
        candidate: AutoConfigHarvester.ServerCandidate,
        vpnService: VpnService,
        fragmentMode: Int,
        prefs: SharedPreferences,
        poolPrefKey: String,
        strictSpeed: Boolean,
        onLog: (String) -> Unit,
        adBlock: Boolean = false
    ): Int {
        if (isAborted) return -1
        stopAll()

        val socksPort = findFreeLocalPort()
        var httpPort = findFreeLocalPort()
        if (httpPort == socksPort) httpPort = socksPort + 1

        val json = AutoConfigHarvester.buildXrayJson(
            candidate = candidate,
            socksPort = socksPort,
            fragmentMode = fragmentMode,
            httpPort = httpPort,
            adBlock = adBlock
        ) ?: run {
            onLog("⚠ ساخت کانفیگ Xray برای ${candidate.country} ناموفق بود؛ تلاش با sing-box.")
            return trySingleSingBoxCandidate(
                context, candidate, prefs, poolPrefKey, strictSpeed = strictSpeed, onLog = onLog, adBlock = adBlock
            )
        }

        val controller = startXrayController(json, vpnService, onLog) ?: return trySingleSingBoxCandidate(
            context, candidate, prefs, poolPrefKey, strictSpeed = strictSpeed, onLog = onLog, adBlock = adBlock
        )
        synchronized(coreLock) {
            activeController = controller
            activeSocksPort = socksPort
            activeHttpPort = httpPort
        }

        try {
            Thread.sleep(160)
            if (isAborted) {
                stopAll()
                return -1
            }

            // دروازهٔ سریع: سرور مرده زود کنار می‌رود و معطل تست کامل نمی‌شود.
            val gstaticTls = SingBoxEngine.tlsHandshakeThroughSocks(socksPort, "www.gstatic.com", 3500)
            val tlsReady = gstaticTls >= 0L ||
                SingBoxEngine.tlsHandshakeThroughSocks(socksPort, "www.cloudflare.com", 3000) >= 0L
            if (!tlsReady) {
                onLog("⚠ آزمون TLS روی Xray به gstatic/cloudflare شکست خورد؛ آزمون همین سرور با sing-box.")
                stopAll()
                if (candidate.pingMs <= 0L) return -1
                return trySingleSingBoxCandidate(
                    context, candidate, prefs, poolPrefKey, strictSpeed = strictSpeed, onLog = onLog, adBlock = adBlock
                )
            }
            // تست واقعی سرعت و پینگ از داخل SOCKS5
            val realProbe = SingBoxEngine.measureRealSpeedThroughSocks(socksPort)
            if (!realProbe.ok) {
                onLog("⚠ پاسخ TLS واقعی از مسیر Xray دریافت نشد: ${realProbe.failureReason ?: "مقصد پاسخ نداد"}.")
            }
            if (realProbe.ok && !isAborted) {
                if (strictSpeed && realProbe.speedKbps in 1..45 && realProbe.realPingMs > 2000L) {
                    onLog("⏭ سرور کند بود (${realProbe.realPingMs}ms • ${realProbe.speedKbps} KB/s)؛ جستجوی سرور سریع‌تر...")
                    stopAll()
                    return -1
                }
                synchronized(coreLock) {
                    lastMeasuredPingMs = realProbe.realPingMs.coerceAtLeast(1L)
                    activeServerCountry = candidate.country
                }
                saveWinnerToPool(prefs, poolPrefKey, candidate.rawUri)
                val speedText = if (realProbe.speedKbps > 0) " • ${realProbe.speedKbps} KB/s" else ""
                onLog("✓ متصل و تایید شد: ${candidate.country} (${realProbe.realPingMs}ms$speedText)")
                return socksPort
            }

            // فقط ۱ تست پشتیبان سریع (حداکثر ۲.۲ ثانیه) تا روی سرورهای مرده معطل نماند
            val fallbackPing = verifyRealBypassFast(httpPort, 2200L)
            if (fallbackPing > 0L && !isAborted) {
                synchronized(coreLock) {
                    lastMeasuredPingMs = fallbackPing
                    activeServerCountry = candidate.country
                }
                saveWinnerToPool(prefs, poolPrefKey, candidate.rawUri)
                onLog("✓ متصل و تایید شد: ${candidate.country} (${fallbackPing}ms)")
                return socksPort
            }
        } catch (t: Throwable) {
            onLog("⚠ خطای آزمون Xray برای ${candidate.country}: ${rootCauseText(t)}")
        }

        stopAll()
        if (candidate.pingMs <= 0L) return -1
        return trySingleSingBoxCandidate(
            context, candidate, prefs, poolPrefKey, strictSpeed = strictSpeed, onLog = onLog, adBlock = adBlock
        )
    }

    private fun verifyRealBypassFast(httpPort: Int, timeoutMs: Long): Long {
        if (httpPort <= 0 || isAborted) return -1L
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", httpPort))
        val client = OkHttpClient.Builder()
            .proxy(proxy)
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs + 400L, TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .build()
        val urls = listOf(
            "https://cp.cloudflare.com/generate_204",
            "https://connectivitycheck.gstatic.com/generate_204"
        )
        for (url in urls) {
            if (isAborted) return -1L
            try {
                val start = System.currentTimeMillis()
                client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (resp.code in 200..399) {
                        return (System.currentTimeMillis() - start).coerceAtLeast(1L)
                    }
                }
            } catch (_: Throwable) { }
        }
        return -1L
    }

    fun measureHttpProxyPing(httpPort: Int, timeoutMs: Long = 2600L): Long {
        if (httpPort <= 0) return -1L
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", httpPort))
        val client = OkHttpClient.Builder()
            .proxy(proxy)
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()

        val testUrls = listOf(
            "https://connectivitycheck.gstatic.com/generate_204",
            "https://cp.cloudflare.com/generate_204"
        )
        for (url in testUrls) {
            if (isAborted) return -1L
            try {
                val start = System.currentTimeMillis()
                client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (resp.code == 204 || resp.isSuccessful) {
                        val ms = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                        lastMeasuredPingMs = ms
                        return ms
                    }
                }
            } catch (_: Throwable) { }
        }
        return -1L
    }

    /**
     * سرورهای برندهٔ ذخیره‌شده، فقط اگر تازه باشند.
     *
     * قبلاً این لیست هیچ عمری نداشت و یک سرور قدیمی (حتی مرده) برای همیشه اول امتحان می‌شد؛
     * همین باعث می‌شد برنامه هر بار سراغ همان چند سرور قبلی برود.
     */
    private fun loadSavedPool(prefs: SharedPreferences, key: String): List<String> {
        val raw = prefs.getString(key, null).orEmpty()
        val now = System.currentTimeMillis()
        return raw.lines()
            .map { it.trim() }
            .filter { it.contains("://") }
            .mapNotNull { line ->
                val sep = line.lastIndexOf('|')
                if (sep <= 0) return@mapNotNull null
                val uri = line.substring(0, sep)
                val ts = line.substring(sep + 1).toLongOrNull() ?: return@mapNotNull null
                if (now - ts > SAVED_POOL_TTL_MS) null else uri
            }
            .distinct()
            .take(MAX_SAVED_POOL)
    }

    private fun saveWinnerToPool(prefs: SharedPreferences, key: String, winnerUri: String) {
        val now = System.currentTimeMillis()
        val current = loadSavedPool(prefs, key).toMutableList()
        current.remove(winnerUri)
        current.add(0, winnerUri)
        val encoded = current.take(MAX_SAVED_POOL).joinToString("\n") { "$it|$now" }
        prefs.edit().putString(key, encoded).apply()
    }

    fun stopAll() {
        synchronized(coreLock) {
            stopControllerQuietly(activeController)
            activeController = null
            try {
                SingBoxEngine.stop()
            } catch (_: Throwable) { }
            try {
                activeDnsttProcess?.destroyForcibly()
            } catch (_: Throwable) { }
            activeDnsttProcess = null
            activeSocksPort = -1
            activeHttpPort = -1
            lastMeasuredPingMs = 0L
        }
    }

    private fun rootCauseText(t: Throwable): String = generateSequence(t) { it.cause }
        .mapNotNull { it.message?.takeIf(String::isNotBlank) }
        .distinct()
        .take(3)
        .joinToString(" ← ")
        .ifBlank { t.javaClass.simpleName }

    private fun ensureXrayEnv(context: Context, onLog: (String) -> Unit) {
        if (envInitialized) return
        synchronized(coreLock) {
            if (envInitialized) return
            try {
                val assetDir = File(context.filesDir, "xray_assets")
                if (!assetDir.exists()) assetDir.mkdirs()
                for (name in listOf("geoip.dat", "geosite.dat")) {
                    val out = File(assetDir, name)
                    if (!out.exists() || out.length() == 0L) {
                        try {
                            context.assets.open(name).use { inp ->
                                out.outputStream().use { o -> inp.copyTo(o) }
                            }
                        } catch (_: Throwable) { }
                    }
                }
                val libClass = Class.forName("libv2ray.Libv2ray")
                val initMethod = libClass.methods.firstOrNull { it.name == "initCoreEnv" }
                if (initMethod != null) {
                    when (initMethod.parameterTypes.size) {
                        2 -> initMethod.invoke(null, assetDir.absolutePath, "")
                        1 -> initMethod.invoke(null, assetDir.absolutePath)
                    }
                }
                envInitialized = true
            } catch (t: Throwable) {
                val root = generateSequence(t) { it.cause }.last()
                onLog("⚠ آماده‌سازی Xray ناموفق بود: ${root.message?.take(180) ?: root.javaClass.simpleName}")
            }
        }
    }

    private fun startXrayController(configJson: String, vpnService: VpnService, onLog: (String) -> Unit): Any? {
        return try {
            val libClass = Class.forName("libv2ray.Libv2ray")
            val newCtrlMethod = libClass.methods.firstOrNull { it.name == "newCoreController" }
            if (newCtrlMethod != null) {
                val cbInterface = newCtrlMethod.parameterTypes[0]
                val cbProxy = ReflectProxy.newProxyInstance(
                    cbInterface.classLoader,
                    arrayOf(cbInterface)
                ) { _, method, args ->
                    if (method.name == "protect") {
                        val fd = (args?.firstOrNull() as? Number)?.toInt() ?: -1
                        if (fd >= 0) try { vpnService.protect(fd) } catch (_: Throwable) { }
                        true
                    } else {
                        // gomobile callbacks do not all return the same primitive type.
                        // Return exactly what the declared method expects.
                        when (method.returnType) {
                            java.lang.Long.TYPE -> 0L
                            java.lang.Integer.TYPE -> 0
                            java.lang.Boolean.TYPE -> true
                            else -> null
                        }
                    }
                }
                val ctrl = newCtrlMethod.invoke(null, cbProxy)
                if (ctrl == null) {
                    onLog("⚠ Xray کنترلر نساخت؛ آزمون با sing-box.")
                    return null
                }
                val startMethod = ctrl.javaClass.methods.firstOrNull { it.name == "startLoop" }
                if (startMethod == null) {
                    onLog("⚠ Xray متد startLoop را ندارد؛ آزمون با sing-box.")
                    return null
                }
                when (startMethod.parameterTypes.size) {
                    1 -> startMethod.invoke(ctrl, configJson)
                    2 -> startMethod.invoke(ctrl, configJson, 0)
                    else -> {
                        onLog("⚠ Xray امضای startLoop پشتیبانی‌نشده دارد؛ آزمون با sing-box.")
                        return null
                    }
                }
                ctrl
            } else {
                val legacyMethod = libClass.methods.firstOrNull { it.name == "newV2RayPoint" }
                if (legacyMethod == null) {
                    onLog("⚠ کتابخانه Xray در این ساخت پیدا نشد؛ آزمون با sing-box.")
                    return null
                }
                val cbInterface = legacyMethod.parameterTypes[0]
                val cbProxy = ReflectProxy.newProxyInstance(
                    cbInterface.classLoader,
                    arrayOf(cbInterface)
                ) { _, method, _ ->
                    when (method.returnType) {
                        java.lang.Long.TYPE -> 0L
                        java.lang.Integer.TYPE -> 0
                        java.lang.Boolean.TYPE -> true
                        else -> null
                    }
                }
                val point = if (legacyMethod.parameterTypes.size == 2) {
                    legacyMethod.invoke(null, cbProxy, false)
                } else {
                    legacyMethod.invoke(null, cbProxy)
                }
                if (point == null) {
                    onLog("⚠ Xray نقطهٔ اتصال نساخت؛ آزمون با sing-box.")
                    return null
                }
                point.javaClass.methods.firstOrNull { it.name == "setConfigureFileContent" }?.invoke(point, configJson)
                point.javaClass.methods.firstOrNull { it.name == "runLoop" }?.invoke(point, false)
                point
            }
        } catch (t: Throwable) {
            val root = generateSequence(t) { it.cause }.last()
            onLog("⚠ Xray راه‌اندازی نشد: ${root.message?.take(180) ?: root.javaClass.simpleName}؛ آزمون با sing-box.")
            null
        }
    }

    private fun stopControllerQuietly(ctrl: Any?) {
        if (ctrl == null) return
        try {
            val stopMethod = ctrl.javaClass.methods.firstOrNull { it.name == "stopLoop" }
            stopMethod?.invoke(ctrl)
        } catch (_: Throwable) { }
    }
}
