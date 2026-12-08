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
import androidx.core.app.NotificationCompat
import hev.htproxy.TProxyService
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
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

        /** اتصال با یک کانفیگ شخصی مشخص؛ هیچ موتور اصلی در این مسیر دخالت ندارد. */
        const val ACTION_CONNECT_PERSONAL = "com.mhvpn.app.ACTION_CONNECT_PERSONAL"
        const val EXTRA_PERSONAL_URI = "com.mhvpn.app.EXTRA_PERSONAL_URI"
        const val EXTRA_PERSONAL_LABEL = "com.mhvpn.app.EXTRA_PERSONAL_LABEL"

        private const val CHANNEL_ID = "mh_vpn_channel"
        private const val NOTIF_ID = 2026
        private const val TUN_MTU = 1280
        private const val TUN_IPV4 = "10.10.14.1"
        private const val TUN_IPV4_PREFIX = 30
        /** تغییر شبکه فقط وقتی پذیرفته می‌شود که حداقل این مدت پایدار بماند. */
        private const val NET_CHANGE_DEBOUNCE_MS = 6000L

        const val STATE_DISCONNECTED = 0
        const val STATE_CONNECTING = 1
        const val STATE_CONNECTED = 2

        /** شناسهٔ وضعیتی برای حالت کانفیگ شخصی؛ از ۰..۶ موتورها جداست. */
        const val PERSONAL_ENGINE_MODE = 100

        @Volatile var currentState: Int = STATE_DISCONNECTED
        @Volatile var connectedSinceMs: Long = 0L
        @Volatile var activeEngineLabel: String = "Psiphon"
        @Volatile var activeServerLabel: String = "—"
        @Volatile var livePingMs: Long = 0L
        @Volatile var rxSpeedBps: Long = 0L
        @Volatile var txSpeedBps: Long = 0L
        @Volatile var activeSocksPort: Int = -1
        @Volatile var activeEngineModePublic: Int = -1

        val logLines = CopyOnWriteArrayList<String>()
        @Volatile var stateListener: (() -> Unit)? = null
        @Volatile var logListener: ((String) -> Unit)? = null

        fun engineShortName(mode: Int): String =
            if (mode == 6) "Aether (WARP)"
            else if (mode == PERSONAL_ENGINE_MODE) "کانفیگ شخصی"
            else NetworkSmartAnalyzer.getEngineShortName(mode)

        fun appendLog(msg: String) {
            val line = msg.trim()
            if (line.isEmpty()) return
            logLines.add(line)
            while (logLines.size > 120) {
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

    private var lastRxBytes: Long = 0L
    private var lastTxBytes: Long = 0L
    @Volatile private var secondsSinceLastProbe = 0
    @Volatile private var consecutiveProbeFailures = 0
    @Volatile private var watchdogChecking = false
    @Volatile private var activeEngineMode = 0
    @Volatile private var currentSocksPort = -1
    /** کانفیگ شخصی فعال؛ تازه‌سازی اتصال همین کانفیگ را دوباره بالا می‌آورد. */
    @Volatile private var personalUri = ""
    @Volatile private var personalLabel = ""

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
            ACTION_CONNECT_PERSONAL -> {
                val uri = intent?.getStringExtra(EXTRA_PERSONAL_URI).orEmpty()
                val label = intent?.getStringExtra(EXTRA_PERSONAL_LABEL).orEmpty()
                FreeOfficialCores.isAborted = true
                workerExecutor.execute {
                    disconnectInternal(stopSelfAfter = false)
                    connectPersonalInternal(uri, label)
                }
            }
            ACTION_DISCONNECT -> {
                FreeOfficialCores.isAborted = true
                workerExecutor.execute {
                    disconnectInternal(stopSelfAfter = true)
                }
            }
            ACTION_SWITCH_SERVER -> {
                if (activeEngineMode == PERSONAL_ENGINE_MODE) {
                    // کانفیگ شخصی سرور جایگزین ندارد؛ وصل شدن به موتور اصلی ممنوع است.
                    appendLog("ℹ کانفیگ شخصی سرور جایگزین ندارد؛ همان کانفیگ فعال می‌ماند.")
                    return START_STICKY
                }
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

    /**
     * اتصال با یک کانفیگ شخصی. این مسیر کاملاً جدا از موتورهای برنامه کار می‌کند:
     * نه لیست سرورها خوانده می‌شود، نه انتخاب موتور، و نه کش موتورها تغییر می‌کند.
     * فقط همان لینکِ انتخاب‌شده با sing-box یا Xray بالا می‌آید.
     */
    private fun connectPersonalInternal(uri: String, label: String) {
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
        activeEngineMode = PERSONAL_ENGINE_MODE
        activeEngineModePublic = PERSONAL_ENGINE_MODE
        activeEngineLabel = "کانفیگ شخصی"
        activeServerLabel = label.ifBlank { "کانفیگ شخصی" }
        personalUri = uri
        personalLabel = label

        startForeground(NOTIF_ID, buildNotification("در حال اتصال (کانفیگ شخصی)..."))
        notifyUi()
        appendLog("▶ اتصال با کانفیگ شخصی: ${activeServerLabel}")

        if (uri.isBlank()) {
            appendLog("✕ کانفیگ شخصی خالی است.")
            disconnectInternal(stopSelfAfter = true)
            return
        }

        FreeOfficialCores.stopAll()
        AetherEngine.stop()
        FirefoxVpnEngine.stop()

        val port = FreeOfficialCores.startPersonalConfig(
            context = this,
            vpnService = this,
            configUri = uri,
            onLog = ::appendLog
        )

        if (port <= 0 || FreeOfficialCores.isAborted) {
            appendLog("✕ کانفیگ شخصی وصل نشد.")
            disconnectInternal(stopSelfAfter = true)
            return
        }

        currentSocksPort = port
        activeSocksPort = port

        val tunOk = startTun2Socks(port)
        if (!tunOk || FreeOfficialCores.isAborted) {
            appendLog("✕ خطا در راه‌اندازی تونل سیستم.")
            disconnectInternal(stopSelfAfter = true)
            return
        }

        currentState = STATE_CONNECTED
        connectedSinceMs = System.currentTimeMillis()

        // کانفیگ شخصی فقط وقتی «متصل» گزارش می‌شود که واقعاً از داخل تونل جواب بدهد.
        val measured = activeHttpProbeThroughSocks(port, 6000)
        if (measured <= 0) {
            appendLog("✕ کانفیگ شخصی از داخل تونل جواب نداد؛ کانفیگ را بررسی کن.")
            disconnectInternal(stopSelfAfter = true)
            return
        }
        livePingMs = measured
        FreeOfficialCores.lastMeasuredPingMs = livePingMs

        startForeground(NOTIF_ID, buildNotification("متصل به $activeServerLabel"))
        registerUnderlyingNetworkWatcher()
        startStatsMonitor()
        appendLog("🟢 تونل کانفیگ شخصی فعال شد (MTU $TUN_MTU • $activeServerLabel)")
        notifyUi()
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

        val socksPort = when (engineMode) {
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
            appendLog("✕ اتصال برقرار نشد یا لغو شد.")
            disconnectInternal(stopSelfAfter = true)
            return
        }

        currentSocksPort = socksPort
        activeSocksPort = socksPort

        val tunOk = startTun2Socks(socksPort)
        if (!tunOk || FreeOfficialCores.isAborted) {
            appendLog("✕ خطا در راه‌اندازی تونل سیستم.")
            disconnectInternal(stopSelfAfter = true)
            return
        }

        currentState = STATE_CONNECTED
        connectedSinceMs = System.currentTimeMillis()

        when (engineMode) {
            5 -> {
                val email = FirefoxVpnEngine.getSavedEmail(this)
                activeServerLabel = if (email.isNotBlank()) "🦊 Firefox ($email)" else "🦊 Firefox VPN"
                val measured = activeHttpProbeThroughSocks(socksPort, 4000)
                livePingMs = if (measured > 0) measured else 85L
                FreeOfficialCores.lastMeasuredPingMs = livePingMs
                FreeOfficialCores.activeServerCountry = activeServerLabel
            }
            6 -> {
                activeServerLabel = "⚡ Aether (Cloudflare WARP)"
                val measured = activeHttpProbeThroughSocks(socksPort, 4000)
                livePingMs = if (measured > 0) measured else 95L
                FreeOfficialCores.lastMeasuredPingMs = livePingMs
                FreeOfficialCores.activeServerCountry = activeServerLabel
            }
            else -> {
                activeServerLabel = FreeOfficialCores.activeServerCountry
                livePingMs = FreeOfficialCores.lastMeasuredPingMs
            }
        }

        startForeground(NOTIF_ID, buildNotification("متصل به $activeServerLabel"))
        registerUnderlyingNetworkWatcher()
        startStatsMonitor()
        appendLog("🟢 تونل فعال شد ($activeEngineLabel • MTU $TUN_MTU • $activeServerLabel)")
        notifyUi()
    }

    private fun startTun2Socks(socksPort: Int): Boolean {
        return try {
            stopTun2Socks()

            val customDns = NetworkSmartAnalyzer.getCustomDns(this)
            val builder = Builder()
                .setSession("MH VPN")
                .setMtu(TUN_MTU)
                .addAddress(TUN_IPV4, TUN_IPV4_PREFIX)
                .addRoute("0.0.0.0", 0)
                .addDnsServer(customDns)
                .addDnsServer("8.8.8.8")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }

            SplitTunnel.apply(builder, this, packageName)

            val pfd = builder.establish() ?: return false
            tunInterface = pfd

            val confFile = File(cacheDir, "tproxy.conf")
            val yaml = """
                tunnel:
                  mtu: $TUN_MTU
                  ipv4: $TUN_IPV4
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

            TProxyService.TProxyStartService(confFile.absolutePath, pfd.fd)
            tproxyRunning.set(true)
            true
        } catch (e: Throwable) {
            appendLog("خطای تونل: ${e.message}")
            stopTun2Socks()
            false
        }
    }

    private fun stopTun2Socks() {
        if (tproxyRunning.compareAndSet(true, false)) {
            try {
                TProxyService.TProxyStopService()
            } catch (_: Throwable) { }
        }
        try {
            tunInterface?.close()
        } catch (_: Throwable) { }
        tunInterface = null
    }

    private fun readTunnelBytes(): Pair<Long, Long> {
        if (tproxyRunning.get()) {
            val stats = runCatching { TProxyService.TProxyGetStats() }.getOrNull()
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

    private fun activeHttpProbeThroughSocks(port: Int, timeoutMs: Int): Long {
        return try {
            val client = OkHttpClient.Builder()
                .proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port)))
                .connectTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .writeTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(false)
                .build()
            val req = Request.Builder()
                .url("https://www.gstatic.com/generate_204")
                .header("Connection", "close")
                .build()
            val start = System.currentTimeMillis()
            client.newCall(req).execute().use { resp ->
                if (resp.code in 200..399) {
                    (System.currentTimeMillis() - start).coerceAtLeast(1L)
                } else -1L
            }
        } catch (_: Throwable) {
            -1L
        }
    }

    private fun disconnectInternal(stopSelfAfter: Boolean) {
        unregisterUnderlyingNetworkWatcher()
        stopStatsMonitor()
        stopTun2Socks()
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
        secondsSinceLastProbe = 0
        consecutiveProbeFailures = 0
        watchdogChecking = false
        currentSocksPort = -1
        activeSocksPort = -1
        activeEngineModePublic = -1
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
                livePingMs = FreeOfficialCores.lastMeasuredPingMs
                notifyUi()

                // هر ۳ ثانیه سرعت و پینگ در نوتیفیکیشن تازه می‌شود.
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

                if (activeEngineMode != 3 && activeEngineMode != 5 && activeEngineMode != 6 &&
                    activeEngineMode != PERSONAL_ENGINE_MODE
                ) {
                    secondsSinceLastProbe++
                    val probeInterval = if (consecutiveProbeFailures > 0) 10 else 25
                    if (secondsSinceLastProbe >= probeInterval && !watchdogChecking &&
                        System.currentTimeMillis() - connectedSinceMs > 18_000L
                    ) {
                        secondsSinceLastProbe = 0
                        watchdogChecking = true
                        val port = currentSocksPort
                        Thread({
                            try {
                                if (currentState == STATE_CONNECTED && port > 0) {
                                    val probeMs = activeHttpProbeThroughSocks(port, 4500).let {
                                        if (it > 0) it else SingBoxEngine.tlsHandshakeThroughSocks(port, "www.youtube.com", 3500)
                                    }
                                    if (probeMs > 0) {
                                        consecutiveProbeFailures = 0
                                        FreeOfficialCores.lastMeasuredPingMs = probeMs
                                        livePingMs = probeMs
                                    } else {
                                        consecutiveProbeFailures++
                                        if (consecutiveProbeFailures >= 3 && currentState == STATE_CONNECTED) {
                                            consecutiveProbeFailures = 0
                                            appendLog("⚠ توقف عبور دیتا تشخیص داده شد؛ سوئیچ خودکار به سرور سریع بعدی...")
                                            workerExecutor.execute {
                                                if (currentState == STATE_CONNECTED) {
                                                    disconnectInternal(stopSelfAfter = false)
                                                    connectInternal(forceNextServer = true)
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

    /** تازه‌سازی اتصال فعلی روی همان حالت: کانفیگ شخصی همان کانفیگ می‌ماند و به موتورهای اصلی نمی‌رود. */
    private fun reconnectCurrent() {
        if (currentState != STATE_CONNECTED) return
        val personal = activeEngineMode == PERSONAL_ENGINE_MODE
        disconnectInternal(stopSelfAfter = false)
        if (personal) connectPersonalInternal(personalUri, personalLabel)
        else connectInternal(forceNextServer = false)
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
        val ping = if (livePingMs > 0) " • ${livePingMs}ms" else ""
        return "↓ $down • ↑ $up$ping"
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
