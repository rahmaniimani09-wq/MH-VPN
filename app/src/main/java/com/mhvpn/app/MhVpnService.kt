package com.mhvpn.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.TrafficStats
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.mhvpn.app.tor.OnionHopTProxyService
import hev.htproxy.TProxyService
import java.io.File
import java.time.LocalTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class MhVpnService : VpnService() {

    companion object {
        const val ACTION_CONNECT = "com.mhvpn.app.ACTION_CONNECT"
        const val ACTION_DISCONNECT = "com.mhvpn.app.ACTION_DISCONNECT"
        const val ACTION_SWITCH_SERVER = "com.mhvpn.app.ACTION_SWITCH_SERVER"

        private const val CHANNEL_ID = "mh_vpn_channel"
        private const val NOTIF_ID = 2026
        private const val TUN_MTU = 1280
        private const val TUN_IPV4 = "10.10.14.1"
        private const val TUN_IPV4_PREFIX = 30
        private const val TUN_IPV6 = "fd00:1::1"
        private const val TUN_IPV6_PREFIX = 126
        /** تغییر شبکه فقط وقتی پذیرفته می‌شود که حداقل این مدت پایدار بماند. */
        private const val NET_CHANGE_DEBOUNCE_MS = 6000L

        const val STATE_DISCONNECTED = 0
        const val STATE_CONNECTING = 1
        const val STATE_CONNECTED = 2

        @Volatile var currentState: Int = STATE_DISCONNECTED
        @Volatile var connectedSinceMs: Long = 0L
        @Volatile var activeEngineLabel: String = "Psiphon"
        @Volatile var activeServerLabel: String = "—"
        @Volatile var livePingMs: Long = 0L
        @Volatile var exitInfo: String? = null
        @Volatile var rxSpeedBps: Long = 0L
        @Volatile var txSpeedBps: Long = 0L
        @Volatile var activeSocksPort: Int = -1
        @Volatile var activeEngineModePublic: Int = -1

        val logLines = CopyOnWriteArrayList<String>()
        @Volatile var stateListener: (() -> Unit)? = null
        @Volatile var logListener: ((String) -> Unit)? = null

        fun engineShortName(mode: Int): String =
            if (mode == 6) "Aether (WARP)"
            else NetworkSmartAnalyzer.getEngineShortName(mode)

        fun appendLog(msg: String) {
            val clean = msg.trim()
            if (clean.isEmpty()) return
            val line = "[${LocalTime.now().withNano(0)}] ${clean.replace("\n", " • ")}"
            logLines.add(line)
            while (logLines.size > 600) {
                logLines.removeAt(0)
            }
            logListener?.invoke(line)
        }

        fun clearLogs() {
            logLines.clear()
        }
    }

    private val workerExecutor = Executors.newSingleThreadExecutor()
    private val statsScheduler = Executors.newSingleThreadScheduledExecutor()
    private var statsTask: ScheduledFuture<*>? = null
    private var tunInterface: ParcelFileDescriptor? = null
    private val tproxyRunning = AtomicBoolean(false)
    private val torTproxyRunning = AtomicBoolean(false)

    private var lastRxBytes: Long = 0L
    private var lastTxBytes: Long = 0L
    @Volatile private var secondsSinceLastProbe = 0
    @Volatile private var consecutiveProbeFailures = 0
    @Volatile private var watchdogChecking = false
    @Volatile private var activeEngineMode = 0
    @Volatile private var currentSocksPort = -1
    @Volatile private var activeWarpEndpoint: String? = null
    @Volatile private var activeWireGuardEndpoint: String? = null

    private var netCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var lastUnderlyingNetType: String? = null
    @Volatile private var pendingNetChangeAtMs: Long = 0L
    private var notifTick = 0

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            // راه‌اندازی دوباره توسط سیستم بعد از مرگ پروسه: هیچ اتصالی بدون درخواست کاربر شروع نمی‌شود.
            stopSelf(startId)
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                FreeOfficialCores.isAborted = true
                workerExecutor.execute {
                    disconnectInternal(stopSelfAfter = true)
                }
            }
            ACTION_SWITCH_SERVER -> {
                FreeOfficialCores.isAborted = true
                workerExecutor.execute {
                    disconnectInternal(stopSelfAfter = false)
                    connectInternal(forceNextServer = true)
                }
            }
            ACTION_CONNECT -> {
                if (currentState == STATE_CONNECTING || currentState == STATE_CONNECTED) {
                    notifyUi()
                    return START_STICKY
                }
                workerExecutor.execute {
                    connectInternal(forceNextServer = false)
                }
            }
        }
        return START_STICKY
    }


    private fun connectInternal(forceNextServer: Boolean) {
        FreeOfficialCores.isAborted = false
        currentState = STATE_CONNECTING
        connectedSinceMs = 0L
        rxSpeedBps = 0L
        txSpeedBps = 0L
        livePingMs = 0L
        secondsSinceLastProbe = 0
        consecutiveProbeFailures = 0
        watchdogChecking = false
        currentSocksPort = -1
        activeSocksPort = -1
        activeWarpEndpoint = null
        activeWireGuardEndpoint = null
        exitInfo = null

        val engineMode = NetworkSmartAnalyzer.getSavedEngineMode(this)
        activeEngineMode = engineMode
        activeEngineModePublic = engineMode
        val preferredCountry = NetworkSmartAnalyzer.getSavedRegionFilter(this)
        val xrayFrag = NetworkSmartAnalyzer.getXrayFragmentMode(this)
        val lanternFrag = NetworkSmartAnalyzer.getLanternFragmentMode(this)

        activeEngineLabel = engineShortName(engineMode)
        activeServerLabel = "در حال جستجو..."
        startForeground(NOTIF_ID, buildNotification("در حال اتصال ($activeEngineLabel)..."))
        notifyUi()

        appendLog("▶ شروع اتصال با: $activeEngineLabel")
        appendLog("نسخه ${BuildConfig.VERSION_NAME} • Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) • معماری ${Build.SUPPORTED_ABIS.firstOrNull() ?: "نامشخص"}")
        appendLog("شبکه ${NetworkSmartAnalyzer.networkKey(this)} • کشور $preferredCountry")
        appendLog("تنظیمات: Xray=$xrayFrag • Lantern=$lanternFrag • بالانسر=${NetworkSmartAnalyzer.isBalancerEnabled(this)} • AdBlock=${AdBlock.isEnabled(this)}")

        val wireGuard = if (engineMode == WireGuardProfile.MODE || engineMode == PublicWireGuardEngine.MODE)
            WireGuardProfile.load(this, engineMode) else null
        val socksPort = when (engineMode) {
            WireGuardProfile.MODE, PublicWireGuardEngine.MODE -> {
                if (wireGuard == null) {
                    appendLog("✕ ابتدا فایل .conf مربوط به WireGuard را وارد کنید.")
                    -1
                } else {
                    val port = FreeOfficialCores.findFreeLocalPort()
                    FreeOfficialCores.stopAll()
                    FirefoxVpnEngine.stop()
                    AetherEngine.stop()
                    startWireGuardProfile(wireGuard, port)
                }
            }
            WarpWireGuardEngine.MODE -> {
                FreeOfficialCores.stopAll()
                FirefoxVpnEngine.stop()
                AetherEngine.stop()
                startWarpWireGuard(FreeOfficialCores.findFreeLocalPort())
            }
            1 -> FreeOfficialCores.startRealityEngine(
                this,
                this,
                preferredCountry,
                ::appendLog
            )
            2 -> FreeOfficialCores.startLanternCdnEngine(
                this,
                this,
                preferredCountry,
                lanternFrag,
                ::appendLog
            )
            3 -> FreeOfficialCores.startDnsttEngine(
                this,
                this,
                ::appendLog
            )
            4 -> FreeOfficialCores.startSingBoxEngine(
                this,
                this,
                preferredCountry,
                forceNextServer,
                ::appendLog
            )
            5 -> {
                FreeOfficialCores.stopAll()
                AetherEngine.stop()
                val port = FreeOfficialCores.findFreeLocalPort()
                FirefoxVpnEngine.start(
                    context = this,
                    socksPort = port,
                    onLog = ::appendLog
                )
            }
            6 -> {
                FreeOfficialCores.stopAll()
                FirefoxVpnEngine.stop()
                val port = FreeOfficialCores.findFreeLocalPort()
                AetherEngine.start(
                    context = this,
                    socksPort = port,
                    customDns = NetworkSmartAnalyzer.getCustomDns(this),
                    onLog = ::appendLog
                )
            }
            TorVpnEngine.MODE -> {
                FreeOfficialCores.stopAll()
                FirefoxVpnEngine.stop()
                AetherEngine.stop()
                val port = FreeOfficialCores.findFreeLocalPort()
                TorVpnEngine.start(
                    context = this,
                    socksPort = port,
                    shouldAbort = { FreeOfficialCores.isAborted },
                    onLog = ::appendLog,
                    forceNextServer = forceNextServer
                )
            }
            DxtunEngine.MODE -> {
                FreeOfficialCores.stopAll()
                FirefoxVpnEngine.stop()
                AetherEngine.stop()
                val port = FreeOfficialCores.findFreeLocalPort()
                val tunOk = startDxtunTun2Socks(port)
                if (!tunOk || FreeOfficialCores.isAborted) {
                    appendLog("✕ dxtun تونل را برقرار نکرد.")
                    -1
                } else {
                    appendLog("✓ dxtun تونل فعال شد (سوکت محلی $port)")
                    port
                }
            }
            else -> FreeOfficialCores.startXraySmartAuto(
                this,
                this,
                preferredCountry,
                forceNextServer,
                xrayFrag,
                ::appendLog
            )
        }

        if (socksPort <= 0 || FreeOfficialCores.isAborted) {
            appendLog("✕ موتور $activeEngineLabel پیش از ساخت تونل SOCKS آماده نشد؛ مرحله‌های ناموفق بالاتر در گزارش آمده‌اند.")
            appendLog("✕ اتصال برقرار نشد یا لغو شد.")
            disconnectInternal(stopSelfAfter = true)
            return
        }

        currentSocksPort = socksPort
        activeSocksPort = socksPort

        val tunnelDns = when {
            engineMode == WarpWireGuardEngine.MODE -> "1.1.1.1"
            else -> wireGuard?.dns
        }
        val tunnelMtu = when {
            engineMode == WarpWireGuardEngine.MODE -> WarpWireGuardEngine.MTU
            engineMode == WireGuardProfile.MODE || engineMode == PublicWireGuardEngine.MODE -> wireGuard?.mtu ?: TUN_MTU
            else -> TUN_MTU
        }
        val tunOk = if (engineMode == TorVpnEngine.MODE) {
            startTorTun2Socks(socksPort)
        } else {
            startTun2Socks(socksPort, tunnelDns, tunnelMtu)
        }
        if (!tunOk || FreeOfficialCores.isAborted) {
            appendLog("✕ خطا در راه‌اندازی تونل سیستم.")
            disconnectInternal(stopSelfAfter = true)
            return
        }

        currentState = STATE_CONNECTED
        connectedSinceMs = System.currentTimeMillis()

        when (engineMode) {
            TorVpnEngine.MODE -> {
                activeServerLabel = "🧅 Tor • پل‌های obfs4"
                livePingMs = 0L
                FreeOfficialCores.lastMeasuredPingMs = 0L
                FreeOfficialCores.activeServerCountry = activeServerLabel
            }
            5 -> {
                val email = FirefoxVpnEngine.getSavedEmail(this)
                activeServerLabel = if (email.isNotBlank()) "🦊 Firefox ($email)" else "🦊 Firefox VPN"
                val measured = TunnelProbe.measureRtt(socksPort, samples = 5, timeoutMs = 1800L)
                livePingMs = if (measured > 0) measured else 0L
                FreeOfficialCores.lastMeasuredPingMs = livePingMs
                FreeOfficialCores.activeServerCountry = activeServerLabel
            }
            6 -> {
                activeServerLabel = "⚡ Aether (Cloudflare WARP)"
                val measured = TunnelProbe.measureRtt(socksPort, samples = 5, timeoutMs = 1800L)
                livePingMs = if (measured > 0) measured else 0L
                FreeOfficialCores.lastMeasuredPingMs = livePingMs
                FreeOfficialCores.activeServerCountry = activeServerLabel
            }
            WarpWireGuardEngine.MODE -> {
                val endpoint = activeWarpEndpoint ?: WarpWireGuardEngine.endpoint(this)
                activeServerLabel = "🌐 WARP/WireGuard ($endpoint)"
                val measured = TunnelProbe.measureRtt(socksPort, samples = 5, timeoutMs = 1800L)
                livePingMs = if (measured > 0) measured else 0L
                FreeOfficialCores.lastMeasuredPingMs = livePingMs
                FreeOfficialCores.activeServerCountry = activeServerLabel
            }
            WireGuardProfile.MODE, PublicWireGuardEngine.MODE -> {
                val label = if (engineMode == PublicWireGuardEngine.MODE) "Public WireGuard" else "WireGuard"
                activeServerLabel = "🧱 $label (${activeWireGuardEndpoint ?: wireGuard?.let { it.formatEndpoint(it.endpoint) } ?: "پروفایل"})"
                val measured = TunnelProbe.measureRtt(socksPort, samples = 5, timeoutMs = 1800L)
                livePingMs = if (measured > 0) measured else 0L
                FreeOfficialCores.lastMeasuredPingMs = livePingMs
                FreeOfficialCores.activeServerCountry = activeServerLabel
            }
            else -> {
                activeServerLabel = FreeOfficialCores.activeServerCountry
                val measured = TunnelProbe.measureRtt(socksPort, samples = 5, timeoutMs = 1800L)
                livePingMs = if (measured > 0) measured else 0L
                FreeOfficialCores.lastMeasuredPingMs = livePingMs
            }
        }

        startForeground(NOTIF_ID, buildNotification("متصل به $activeServerLabel"))
        registerUnderlyingNetworkWatcher()
        startStatsMonitor()
        appendLog("🟢 تونل فعال شد ($activeEngineLabel • MTU $tunnelMtu • $activeServerLabel)")
        Thread({
            TunnelProbe.fetchExitInfo(socksPort)?.let {
                exitInfo = it
                appendLog("🌍 IP خروجی: $it")
                notifyUi()
            }
        }, "mh-exit-ip").apply { isDaemon = true }.start()
        notifyUi()
    }

    private fun startWarpWireGuard(socksPort: Int): Int {
        if (socksPort <= 0) return -1
        if (!WarpWireGuardEngine.isRegistered(this) && !WarpWireGuardEngine.register(this, ::appendLog)) return -1

        val attempts: List<String?> = WarpWireGuardEngine.cleanIpCandidates(this).take(3) + listOf<String?>(null)
        val labels = attempts.map { it ?: WarpWireGuardEngine.endpoint(this) }
        val probePorts = findProbePorts(attempts.size)
        val fastestIndex = if (probePorts.size == attempts.size && attempts.size > 1) {
            WarpWireGuardEngine.buildProbeConfig(this, probePorts, attempts)?.let { config ->
                chooseFastestWireGuardEndpoint(config, probePorts, labels, "WARP", ::appendLog)
            }
        } else null
        val order = (listOfNotNull(fastestIndex) + attempts.indices).distinct()

        for (index in order) {
            val endpointOverride = attempts[index]
            val endpoint = labels[index]
            for (port in WarpWireGuardEngine.endpointPorts(this)) {
                if (FreeOfficialCores.isAborted) return -1
                val config = WarpWireGuardEngine.buildConfig(
                    this,
                    socksPort,
                    endpointOverride,
                    endpointPortOverride = port
                )
                if (config == null) {
                    appendLog("✕ پروفایل WARP WireGuard ناقص است؛ ثبت دستگاه را دوباره انجام دهید.")
                    return -1
                }
                appendLog(if (endpointOverride != null) "🔎 اتصال WARP روی IP برتر $endpoint • UDP/$port..."
                    else "🌐 آزمون endpoint اصلی WARP • UDP/$port...")
                if (SingBoxEngine.start(this, config, socksPort, sensitiveConfig = true, onLog = ::appendLog)) {
                    val warpStatus = TunnelProbe.fetchCloudflareWarpStatus(socksPort, timeoutMs = 4000)
                    if (warpStatus in setOf("on", "plus") && !FreeOfficialCores.isAborted) {
                        activeWarpEndpoint = "$endpoint:$port"
                        appendLog("✓ خروجی Cloudflare WARP تأیید شد (warp=$warpStatus • UDP/$port)")
                        return socksPort
                    }
                    if (warpStatus == null) {
                        appendLog("⚠ Cloudflare Trace پاسخ معتبر نداد؛ این IP/پورت تأیید نشد.")
                    } else {
                        appendLog("⚠ Cloudflare Trace وضعیت warp=$warpStatus را گزارش کرد؛ این IP/پورت WARP فعال نیست.")
                    }
                }
                SingBoxEngine.stop()
                appendLog("⚠ این IP/پورت تأیید نشد؛ گزینهٔ بعدی آزمایش می‌شود.")
            }
        }
        appendLog("✕ تونل WARP WireGuard برقرار نشد؛ دسترسی UDP شبکه را بررسی کنید.")
        return -1
    }

    private fun startWireGuardProfile(profile: WireGuardProfile.Profile, socksPort: Int): Int {
        if (socksPort <= 0) return -1
        val networkKey = NetworkSmartAnalyzer.networkKey(this)
        val candidates = WireGuardEndpointResolver.candidates(this, profile.endpoint, profile.endpointPort, networkKey)
        val resolvedIps = candidates.filter { WireGuardEndpointResolver.isIpLiteral(it) }.distinct().take(3)
        val probePorts = findProbePorts(resolvedIps.size)
        val fastestIndex = if (resolvedIps.size > 1 && probePorts.size == resolvedIps.size) {
            profile.buildProbeConfig(probePorts, resolvedIps)?.let { config ->
                chooseFastestWireGuardEndpoint(config, probePorts, resolvedIps, "WireGuard", ::appendLog)
            }
        } else null
        val orderedCandidates = (listOfNotNull(fastestIndex?.let { resolvedIps[it] }) + candidates).distinct()

        for (endpointHost in orderedCandidates) {
            if (FreeOfficialCores.isAborted) return -1
            val override = endpointHost.takeIf { it != profile.endpoint }
            val config = profile.buildConfig(socksPort, override)
            appendLog("🔌 آزمون تونل WireGuard روی ${profile.formatEndpoint(endpointHost)}...")
            if (SingBoxEngine.start(this, config, socksPort, sensitiveConfig = true, onLog = ::appendLog)) {
                val ping = TunnelProbe.measureVerifiedRtt(socksPort, samples = 1, timeoutMs = 1800L)
                if (ping > 0 && !FreeOfficialCores.isAborted) {
                    WireGuardEndpointResolver.remember(this, profile.endpoint, profile.endpointPort, networkKey, endpointHost)
                    activeWireGuardEndpoint = profile.formatEndpoint(endpointHost)
                    appendLog("✓ تونل WireGuard تأیید شد (${ping}ms)")
                    return socksPort
                }
            }
            SingBoxEngine.stop()
        }
        appendLog("✕ هیچ endpoint پروفایل WireGuard پاسخ نداد؛ DNS، کلیدها و اجازهٔ UDP سرور را بررسی کنید.")
        return -1
    }

    private fun findProbePorts(count: Int): List<Int> {
        val ports = LinkedHashSet<Int>()
        repeat(count * 4) {
            if (ports.size < count) ports.add(FreeOfficialCores.findFreeLocalPort())
        }
        return ports.toList()
    }

    private fun chooseFastestWireGuardEndpoint(
        config: String,
        socksPorts: List<Int>,
        endpointLabels: List<String>,
        engineLabel: String,
        onLog: (String) -> Unit
    ): Int? {
        if (socksPorts.size < 2 || socksPorts.size != endpointLabels.size) return null
        if (!SingBoxEngine.start(this, config, socksPorts.first(), sensitiveConfig = true, onLog = onLog)) return null

        val executor = Executors.newFixedThreadPool(socksPorts.size)
        try {
            val futures = socksPorts.indices.map { index ->
                executor.submit<Pair<Int, Long>> {
                    index to TunnelProbe.measureVerifiedRtt(socksPorts[index], samples = 2, timeoutMs = 1300L)
                }
            }
            val results = ArrayList<Pair<Int, Long>>()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6)
            futures.forEachIndexed { index, future ->
                if (FreeOfficialCores.isAborted) return@forEachIndexed
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0L) return@forEachIndexed
                runCatching { future.get(remaining, TimeUnit.NANOSECONDS) }.getOrNull()
                    ?.takeIf { it.second > 0L }
                    ?.let { result ->
                        results.add(result)
                        appendLog("• آزمون واقعی $engineLabel روی ${endpointLabels[index]}: ${result.second}ms")
                    }
            }
            if (results.isEmpty() && !FreeOfficialCores.isAborted) {
                onLog("⚠ هیچ پاسخ واقعی از endpointهای آزمایشی $engineLabel دریافت نشد؛ ترتیب پیش‌فرض آزمایش می‌شود.")
            }
            return if (FreeOfficialCores.isAborted) null else results.minByOrNull { it.second }?.first
        } finally {
            executor.shutdownNow()
            SingBoxEngine.stop()
        }
    }

    private fun startTorTun2Socks(socksPort: Int): Boolean {
        return try {
            stopTun2Socks()
            val builder = Builder()
                .setSession("MH VPN • Tor")
                .setMtu(TUN_MTU)
                .addAddress(TorVpnEngine.TUN_ADDRESS, 32)
                .addDnsServer(TorVpnEngine.DNS_ADDRESS)
                .addRoute("0.0.0.0", 0)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)
            SplitTunnel.apply(builder, this, packageName)

            val pfd = builder.establish() ?: run {
                appendLog("✕ Android نتوانست رابط VPN مخصوص Tor را بسازد؛ مجوز VPN، اتصال فعال دیگر یا محدودیت سیستم را بررسی کنید.")
                return false
            }
            tunInterface = pfd
            appendLog("✓ رابط VPN مخصوص Tor ساخته شد؛ راه‌اندازی مبدل بسته‌ها روی SOCKS $socksPort...")
            val confFile = File(cacheDir, "tor-tproxy.conf")
            confFile.writeText(TorVpnEngine.buildTunConfig(socksPort, TorVpnEngine.nextEpoch(this)))

            OnionHopTProxyService.TProxyAnswerNames(false)
            if (!OnionHopTProxyService.TProxyStartService(confFile.absolutePath, pfd.fd)) {
                appendLog("✕ تونل IPv4 مخصوص Tor شروع نشد.")
                runCatching { OnionHopTProxyService.TProxyStopService() }
                stopTun2Socks()
                return false
            }

            val readyDeadline = SystemClock.elapsedRealtime() + 5000L
            var readyChecks = 0
            while (SystemClock.elapsedRealtime() < readyDeadline && readyChecks < 2) {
                try {
                    Thread.sleep(100L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
                val running = runCatching { OnionHopTProxyService.TProxyIsRunning() }.getOrDefault(false)
                readyChecks = if (running) readyChecks + 1 else 0
            }
            if (readyChecks < 2) {
                appendLog("✕ تونل Tor پس از شروع آماده نشد.")
                runCatching { OnionHopTProxyService.TProxyAnswerNames(false) }
                runCatching { OnionHopTProxyService.TProxyStopService() }
                stopTun2Socks()
                false
            } else {
                OnionHopTProxyService.TProxyAnswerNames(true)
                torTproxyRunning.set(true)
                tproxyRunning.set(true)
                true
            }
        } catch (e: Throwable) {
            appendLog("خطای تونل Tor: ${throwableText(e)}")
            runCatching { OnionHopTProxyService.TProxyAnswerNames(false) }
            runCatching { OnionHopTProxyService.TProxyStopService() }
            stopTun2Socks()
            false
        }
    }

    private fun startDxtunTun2Socks(socksPort: Int): Boolean {
        return try {
            stopTun2Socks()
            val builder = Builder()
                .setSession("MH VPN • dxtun")
                .setMtu(TUN_MTU)
                .addAddress(TUN_IPV4, TUN_IPV4_PREFIX)
                .addAddress(TUN_IPV6, TUN_IPV6_PREFIX)
                .addRoute("0.0.0.0", 0)
                .addRoute("::", 0)
                .addDnsServer("1.1.1.1")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)
            SplitTunnel.apply(builder, this, packageName)
            val pfd = builder.establish() ?: run {
                appendLog("✕ Android نتوانست رابط VPN مخصوص dxtun را بسازد.")
                return false
            }
            tunInterface = pfd
            appendLog("✓ رابط VPN مخصوص dxtun ساخته شد؛ راه‌اندازی dxtun روی SOCKS $socksPort...")
            val ok = DxtunEngine.start(pfd.fd, TUN_MTU, socksPort, "1.1.1.1")
            if (ok) {
                tproxyRunning.set(true)
                true
            } else {
                appendLog("✕ dxtun نتوانست تونل را شروع کند.")
                runCatching { pfd.close() }
                tunInterface = null
                false
            }
        } catch (e: Throwable) {
            appendLog("خطای تونل dxtun: ${throwableText(e)}")
            runCatching { tunInterface?.close() }
            tunInterface = null
            false
        }
    }

    private fun throwableText(t: Throwable): String {
        val messages = generateSequence(t) { it.cause }
            .mapNotNull { it.message?.takeIf(String::isNotBlank) }
            .distinct()
            .take(3)
            .toList()
        return messages.joinToString(" ← ").ifBlank { t.javaClass.simpleName }
    }

    private fun startTun2Socks(socksPort: Int, profileDns: String?, requestedMtu: Int = TUN_MTU): Boolean {
        return try {
            stopTun2Socks()

            val mtu = requestedMtu.coerceIn(1280, 1500)
            val customDns = profileDns ?: NetworkSmartAnalyzer.getCustomDns(this)
            val builder = Builder()
                .setSession("MH VPN")
                .setMtu(mtu)
                .addAddress(TUN_IPV4, TUN_IPV4_PREFIX)
                .addAddress(TUN_IPV6, TUN_IPV6_PREFIX)
                .addRoute("0.0.0.0", 0)
                .addRoute("::", 0)
                .addDnsServer(customDns)
            if (profileDns == null && customDns != "8.8.8.8") builder.addDnsServer("8.8.8.8")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }

            SplitTunnel.apply(builder, this, packageName)

            val pfd = builder.establish() ?: run {
                appendLog("✕ Android نتوانست رابط VPN را برای $activeEngineLabel بسازد؛ مجوز VPN، اتصال فعال دیگر یا محدودیت سیستم را بررسی کنید.")
                return false
            }
            tunInterface = pfd
            appendLog("✓ رابط VPN اندروید ساخته شد (MTU $mtu • DNS $customDns)؛ راه‌اندازی مبدل بسته‌ها روی SOCKS $socksPort...")

            val confFile = File(cacheDir, "tproxy.conf")
            val yaml = """
                tunnel:
                  mtu: $mtu
                  ipv4: $TUN_IPV4
                  ipv6: '$TUN_IPV6'
                socks5:
                  port: $socksPort
                  address: 127.0.0.1
                  udp: 'udp'
                misc:
                  task-stack-size: 81920
                  connect-timeout: 5000
                  read-write-timeout: 30000
                  log-file: stderr
                  log-level: error
            """.trimIndent()
            confFile.writeText(yaml)

            if (!TProxyService.TProxyStartService(confFile.absolutePath, pfd.fd)) {
                appendLog("✕ هستهٔ TUN-to-SOCKS اجرا نشد.")
                runCatching { TProxyService.TProxyStopService() }
                stopTun2Socks()
                false
            } else {
                val readyDeadline = SystemClock.elapsedRealtime() + 5000L
                var running = false
                while (SystemClock.elapsedRealtime() < readyDeadline) {
                    running = runCatching { TProxyService.TProxyIsRunning() }.getOrDefault(false)
                    if (running) break
                    try {
                        Thread.sleep(50L)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
                if (!running) {
                    appendLog("✕ هستهٔ TUN-to-SOCKS شروع شد اما مسیر بسته‌ها فعال نشد.")
                    runCatching { TProxyService.TProxyStopService() }
                    stopTun2Socks()
                    false
                } else {
                    tproxyRunning.set(true)
                    true
                }
            }
        } catch (e: Throwable) {
            appendLog("خطای تونل: ${throwableText(e)}")
            runCatching { TProxyService.TProxyStopService() }
            stopTun2Socks()
            false
        }
    }

    private fun stopTun2Socks() {
        val wasTor = torTproxyRunning.compareAndSet(true, false)
        if (wasTor) {
            runCatching { OnionHopTProxyService.TProxyAnswerNames(false) }
            runCatching { OnionHopTProxyService.TProxyStopService() }
        }
        if (tproxyRunning.compareAndSet(true, false) && !wasTor) {
            if (DxtunEngine.isAlive()) {
                DxtunEngine.stop()
            } else {
                try {
                    TProxyService.TProxyStopService()
                } catch (_: Throwable) { }
            }
        }
        try {
            tunInterface?.close()
        } catch (_: Throwable) { }
        tunInterface = null
    }

    private fun readTunnelBytes(): Pair<Long, Long> {
        if (tproxyRunning.get()) {
            val stats = runCatching {
                if (torTproxyRunning.get()) OnionHopTProxyService.TProxyGetStats()
                else TProxyService.TProxyGetStats()
            }.getOrNull()
            if (stats != null && stats.size >= 4) {
                val upBytes = stats[1].coerceAtLeast(0L)
                val downBytes = stats[3].coerceAtLeast(0L)
                return downBytes to upBytes
            }
        }
        val rx = TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
        val tx = TrafficStats.getTotalTxBytes().coerceAtLeast(0L)
        return rx to tx
    }


    private fun disconnectInternal(stopSelfAfter: Boolean) {
        unregisterUnderlyingNetworkWatcher()
        stopStatsMonitor()
        stopTun2Socks()
        TorVpnEngine.stop()
        LanShare.stop()
        AetherEngine.stop()
        FirefoxVpnEngine.stop()
        FreeOfficialCores.stopAll()

        currentState = STATE_DISCONNECTED
        connectedSinceMs = 0L
        rxSpeedBps = 0L
        txSpeedBps = 0L
        livePingMs = 0L
        activeServerLabel = "—"
        activeWarpEndpoint = null
        activeWireGuardEndpoint = null
        secondsSinceLastProbe = 0
        consecutiveProbeFailures = 0
        watchdogChecking = false
        currentSocksPort = -1
        activeSocksPort = -1
        activeEngineModePublic = -1
        exitInfo = null
        notifyUi()

        if (stopSelfAfter) {
            FreeOfficialCores.isAborted = false
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
            } catch (_: Throwable) { }
            stopSelf()
        }
    }

    private fun startStatsMonitor() {
        stopStatsMonitor()
        val initial = readTunnelBytes()
        lastRxBytes = initial.first
        lastTxBytes = initial.second
        secondsSinceLastProbe = 0
        consecutiveProbeFailures = 0
        notifTick = 0

        statsTask = statsScheduler.scheduleAtFixedRate({
            try {
                if (currentState != STATE_CONNECTED) return@scheduleAtFixedRate
                val (nowRx, nowTx) = readTunnelBytes()
                rxSpeedBps = (nowRx - lastRxBytes).coerceAtLeast(0L)
                txSpeedBps = (nowTx - lastTxBytes).coerceAtLeast(0L)
                lastRxBytes = nowRx
                lastTxBytes = nowTx
                notifyUi()

                // متن نوتیفیکیشن هر ۳ ثانیه تازه می‌شود؛ سنجش تونل دوره‌ای انجام می‌گیرد.
                notifTick++
                if (notifTick % 3 == 0) {
                    runCatching {
                        getSystemService(NotificationManager::class.java)
                            ?.notify(NOTIF_ID, buildNotification(notifStatusText()))
                    }
                }

                val netTs = pendingNetChangeAtMs
                if (netTs > 0L && System.currentTimeMillis() - netTs >= NET_CHANGE_DEBOUNCE_MS) {
                    pendingNetChangeAtMs = 0L
                    val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    val nowType = cm?.let { computeUnderlyingNetworkType(it) }
                    // فقط اگر شبکهٔ زیرین واقعاً و پایدار عوض شده باشد، اتصال تازه می‌شود.
                    if (nowType != null && nowType != lastUnderlyingNetType) {
                        lastUnderlyingNetType = nowType
                        appendLog("🔄 تغییر شبکه تشخیص داده شد؛ تازه‌سازی اتصال...")
                        workerExecutor.execute { reconnectCurrent() }
                    }
                    return@scheduleAtFixedRate
                }

                val wireGuardRecovery = activeEngineMode == WireGuardProfile.MODE ||
                    activeEngineMode == PublicWireGuardEngine.MODE || activeEngineMode == WarpWireGuardEngine.MODE
                val autoFailoverSupported = activeEngineMode != 3 && activeEngineMode != 5 &&
                    activeEngineMode != 6 && !wireGuardRecovery
                val autoRecoverySupported = autoFailoverSupported || wireGuardRecovery
                secondsSinceLastProbe++
                val probeInterval = when {
                    autoRecoverySupported && consecutiveProbeFailures > 0 -> 10
                    wireGuardRecovery -> 20
                    else -> 15
                }
                if (secondsSinceLastProbe >= probeInterval && !watchdogChecking &&
                    System.currentTimeMillis() - connectedSinceMs > 18_000L
                ) {
                    secondsSinceLastProbe = 0
                    watchdogChecking = true
                    val port = currentSocksPort
                    Thread({
                        try {
                            if (currentState == STATE_CONNECTED && port > 0) {
                                val probeMs = if (wireGuardRecovery) {
                                    TunnelProbe.measureVerifiedRtt(port, samples = 1, timeoutMs = 1500L)
                                } else TunnelProbe.measureRtt(port, samples = 5, timeoutMs = 1800L)
                                if (probeMs > 0) {
                                    consecutiveProbeFailures = 0
                                    FreeOfficialCores.lastMeasuredPingMs = probeMs
                                    livePingMs = probeMs
                                } else {
                                    livePingMs = 0L
                                    FreeOfficialCores.lastMeasuredPingMs = 0L
                                    if (autoRecoverySupported) {
                                        consecutiveProbeFailures++
                                        if (consecutiveProbeFailures >= 3 && currentState == STATE_CONNECTED) {
                                            consecutiveProbeFailures = 0
                                            appendLog(if (wireGuardRecovery) "⚠ تونل WireGuard پاسخ نمی‌دهد؛ اتصال هوشمند دوباره برقرار می‌شود..."
                                                else "⚠ توقف عبور دیتا تشخیص داده شد؛ سوئیچ خودکار به سرور سریع بعدی...")
                                            workerExecutor.execute {
                                                if (currentState == STATE_CONNECTED) {
                                                    disconnectInternal(stopSelfAfter = false)
                                                    connectInternal(forceNextServer = autoFailoverSupported)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } finally {
                            watchdogChecking = false
                        }
                    }, "mh-active-liveness").apply { isDaemon = true }.start()
                }
            } catch (_: Throwable) { }
        }, 1, 1, TimeUnit.SECONDS)
    }

    private fun stopStatsMonitor() {
        try {
            statsTask?.cancel(true)
        } catch (_: Throwable) { }
        statsTask = null
    }

    private fun registerUnderlyingNetworkWatcher() {
        unregisterUnderlyingNetworkWatcher()
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            lastUnderlyingNetType = computeUnderlyingNetworkType(cm)
            pendingNetChangeAtMs = 0L
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { checkNetChange(cm) }
                override fun onLost(network: Network) { checkNetChange(cm) }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { checkNetChange(cm) }
            }
            cm.registerNetworkCallback(req, cb)
            netCallback = cb
        } catch (_: Throwable) { }
    }

    private fun unregisterUnderlyingNetworkWatcher() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            netCallback?.let { cm?.unregisterNetworkCallback(it) }
        } catch (_: Throwable) { }
        netCallback = null
        lastUnderlyingNetType = null
        pendingNetChangeAtMs = 0L
    }

    private fun checkNetChange(cm: ConnectivityManager) {
        if (currentState != STATE_CONNECTED) return
        val netType = computeUnderlyingNetworkType(cm) ?: return
        if (lastUnderlyingNetType != null && netType != lastUnderlyingNetType && pendingNetChangeAtMs == 0L) {
            pendingNetChangeAtMs = System.currentTimeMillis()
        }
    }

    /** تازه‌سازی اتصال فعلی روی همان موتور. */
    private fun reconnectCurrent() {
        if (currentState != STATE_CONNECTED) return
        disconnectInternal(stopSelfAfter = false)
        connectInternal(forceNextServer = false)
    }

    private fun computeUnderlyingNetworkType(cm: ConnectivityManager): String? {
        return try {
            @Suppress("DEPRECATION")
            val nets = cm.allNetworks
            var hasCell = false
            for (n in nets) {
                val caps = cm.getNetworkCapabilities(n) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "W"
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) hasCell = true
            }
            if (hasCell) "C" else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun notifyUi() {
        stateListener?.invoke()
    }

    private fun notifStatusText(): String {
        val down = formatNotifSpeed(rxSpeedBps)
        val up = formatNotifSpeed(txSpeedBps)
        val tcpDelay = if (livePingMs > 0) " • TCP ${livePingMs}ms" else ""
        return "↓ $down • ↑ $up$tcpDelay"
    }

    private fun formatNotifSpeed(bps: Long): String = when {
        bps >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB/s", bps / 1048576.0)
        bps >= 1024L -> String.format(java.util.Locale.US, "%.0f KB/s", bps / 1024.0)
        else -> "$bps B/s"
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                CHANNEL_ID,
                "وضعیت اتصال MH VPN",
                NotificationManager.IMPORTANCE_LOW
            )
            nm?.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val discIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, MhVpnService::class.java).apply { action = ACTION_DISCONNECT },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("MH VPN")
            .setContentText(statusText)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "قطع اتصال", discIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    override fun onRevoke() {
        FreeOfficialCores.isAborted = true
        disconnectInternal(stopSelfAfter = true)
        super.onRevoke()
    }

    override fun onDestroy() {
        FreeOfficialCores.isAborted = true
        disconnectInternal(stopSelfAfter = false)
        try { workerExecutor.shutdownNow() } catch (_: Throwable) { }
        try { statsScheduler.shutdownNow() } catch (_: Throwable) { }
        super.onDestroy()
    }
}
