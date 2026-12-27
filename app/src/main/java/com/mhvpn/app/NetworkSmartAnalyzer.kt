package com.mhvpn.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.math.abs

object NetworkSmartAnalyzer {

    private const val PREFS_NAME = "mh_vpn_prefs"
    private const val KEY_ENGINE_MODE = "engine_mode"
    private const val KEY_REGION_FILTER = "region_filter"
    private const val KEY_CUSTOM_DNS = "custom_dns"
    private const val KEY_XRAY_FRAG = "xray_fragment_mode"
    private const val KEY_LANTERN_FRAG = "lantern_fragment_mode"
    private const val KEY_BALANCER = "balancer_enabled"
    private const val KEY_AUTO_REFRESH = "auto_refresh_servers"
    /** حالت حذف‌شدهٔ موتور اختصاصی؛ کاربران قدیمی به موتور پیش‌فرض منتقل می‌شوند. */
    private const val RETIRED_PROPRIETARY_MODE = 8

    enum class Level { GOOD, WARN, BAD, INFO }

    /** یک شاخص اندازه‌گیری‌شده با گروه، مقدار نمایشی، سطح کیفیت و توضیح کوتاه. */
    data class Metric(
        val group: String,
        val title: String,
        val value: String,
        val level: Level,
        val hint: String = ""
    )

    data class DiagnosticsReport(
        val metrics: List<Metric>,
        val verdictTitle: String,
        val verdictLevel: Level,
        val reason: String,
        val recommendedEngine: Int,
        val recommendedFragment: Int,
        val recommendedDns: String
    )

    /** کلید شبکهٔ زیرین برای حافظهٔ جدا: «W» برای وای‌فای و «C» + کد اپراتور برای همراه. */
    @Suppress("DEPRECATION")
    fun networkKey(context: Context): String {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return "X"
            var key = "X"
            for (network in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(network) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "W"
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && key == "X") {
                    val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                    val op = (tm?.networkOperator ?: "").filter { it.isDigit() }
                    key = "C$op"
                }
            }
            key
        } catch (_: Throwable) {
            "X"
        }
    }

    fun getSavedEngineMode(context: Context): Int {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val mode = p.getInt(KEY_ENGINE_MODE, 0).coerceIn(0, TorVpnEngine.MODE)
        if (mode == WireGuardProfile.MODE || mode == WireGuardProfile.PUBLIC_MODE ||
            mode == RETIRED_PROPRIETARY_MODE
        ) {
            p.edit().putInt(KEY_ENGINE_MODE, 0).apply()
            return 0
        }
        return mode
    }

    fun setSavedEngineMode(context: Context, mode: Int) {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        p.edit().putInt(KEY_ENGINE_MODE, mode.coerceIn(0, TorVpnEngine.MODE)).apply()
    }

    fun getEngineShortName(mode: Int): String = when (mode) {
        0 -> "Psiphon"
        1 -> "Argo"
        2 -> "Lantern"
        3 -> "DNSTT"
        4 -> "WARP"
        5 -> "Firefox VPN"
        6 -> "Aether (WARP)"
        WireGuardProfile.MODE -> "WireGuard"
        WarpWireGuardEngine.MODE -> "WARP WireGuard"
        PublicWireGuardEngine.MODE -> "Public WireGuard"
        TorVpnEngine.MODE -> "Tor (OnionHop)"
        else -> "Psiphon"
    }

    fun getSavedRegionFilter(context: Context): String {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return p.getString(KEY_REGION_FILTER, "ALL")?.ifBlank { "ALL" } ?: "ALL"
    }

    fun setSavedRegionFilter(context: Context, region: String) {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        p.edit().putString(KEY_REGION_FILTER, region.ifBlank { "ALL" }).apply()
    }

    fun getCustomDns(context: Context): String {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return p.getString(KEY_CUSTOM_DNS, "1.1.1.1")?.ifBlank { "1.1.1.1" } ?: "1.1.1.1"
    }

    fun setCustomDns(context: Context, dns: String) {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        p.edit().putString(KEY_CUSTOM_DNS, dns.ifBlank { "1.1.1.1" }).apply()
    }

    fun getXrayFragmentMode(context: Context): Int {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return p.getInt(KEY_XRAY_FRAG, 0).coerceIn(0, 2)
    }

    fun setXrayFragmentMode(context: Context, mode: Int) {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        p.edit().putInt(KEY_XRAY_FRAG, mode.coerceIn(0, 2)).apply()
    }

    fun getLanternFragmentMode(context: Context): Int {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return p.getInt(KEY_LANTERN_FRAG, 1).coerceIn(0, 2)
    }

    fun setLanternFragmentMode(context: Context, mode: Int) {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        p.edit().putInt(KEY_LANTERN_FRAG, mode.coerceIn(0, 2)).apply()
    }

    /** بالانسر چندسروره برای موتور WARP (Sing-box). */
    fun isBalancerEnabled(context: Context): Boolean {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return p.getBoolean(KEY_BALANCER, true)
    }

    fun setBalancerEnabled(context: Context, enabled: Boolean) {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        p.edit().putBoolean(KEY_BALANCER, enabled).apply()
    }

    /** تازه‌سازی خودکار لیست سرورها در پس‌زمینه تا اتصال بعدی سریع باشد. */
    fun isAutoRefreshEnabled(context: Context): Boolean {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return p.getBoolean(KEY_AUTO_REFRESH, true)
    }

    fun setAutoRefreshEnabled(context: Context, enabled: Boolean) {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        p.edit().putBoolean(KEY_AUTO_REFRESH, enabled).apply()
    }

    /** میانهٔ نمونه‌ها، نوسان (میانگین تفاوت پشت‌سرهم) و تعداد نمونه‌های ناموفق. */
    private data class Series(val ok: Int, val attempted: Int, val medianMs: Long, val jitterMs: Long) {
        val failurePct: Int get() = if (attempted == 0) 100 else (attempted - ok) * 100 / attempted
    }

    /** نمونه‌گیری؛ بعد از دو شکست پشت‌سرهم، بقیهٔ نمونه‌ها رها می‌شود تا تست بی‌دلیل طولانی نشود. */
    private fun series(total: Int, probe: () -> Long): Series {
        val values = ArrayList<Long>()
        var attempted = 0
        var failStreak = 0
        while (attempted < total) {
            val v = probe()
            attempted++
            if (v > 0) {
                values.add(v)
                failStreak = 0
            } else {
                failStreak++
                if (failStreak >= 2) break
            }
        }
        if (values.isEmpty()) return Series(0, attempted, -1L, 0L)
        val jitter = if (values.size >= 2) values.zipWithNext { a, b -> abs(a - b) }.average().toLong() else 0L
        return Series(values.size, attempted, medianLong(values), jitter)
    }

    private fun medianLong(values: List<Long>): Long {
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            ((sorted[middle - 1].toDouble() + sorted[middle].toDouble()) / 2.0).toLong()
        } else sorted[middle]
    }

    private fun medianDouble(values: List<Double>): Double {
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[middle - 1] + sorted[middle]) / 2.0
        } else sorted[middle]
    }

    private fun resolveAddresses(host: String, timeoutMs: Int): Array<InetAddress> {
        val pool = Executors.newSingleThreadExecutor()
        return try {
            pool.submit(Callable { InetAddress.getAllByName(host) }).get(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
            emptyArray()
        } finally {
            pool.shutdownNow()
        }
    }

    private fun tcpSeries(hosts: List<String>, port: Int, total: Int, timeoutMs: Int): Series {
        var last = Series(0, 0, -1L, 0L)
        for (host in hosts) {
            val addresses = resolveAddresses(host, timeoutMs)
            for (address in addresses) {
                last = series(total) { tcpPing(address, port, timeoutMs) }
                if (last.ok > 0) return last
            }
        }
        return last
    }

    private fun tlsSeries(hosts: List<String>, total: Int, timeoutMs: Int): Series {
        var last = Series(0, 0, -1L, 0L)
        for (host in hosts) {
            val addresses = resolveAddresses(host, timeoutMs)
            for (address in addresses) {
                last = series(total) { tlsPing(host, address, 443, timeoutMs) }
                if (last.ok > 0) return last
            }
        }
        return last
    }

    /**
     * تست کامل شبکه. هر شاخص چند بار اندازه‌گیری می‌شود و میانه، نوسان و افت ثبت می‌شود،
     * نه یک نمونهٔ تصادفی. onStep متن مرحله و درصد پیشرفت را برای نمایش زنده می‌فرستد.
     */
    fun runFullDiagnostics(context: Context, onStep: (String, Int) -> Unit = { _, _ -> }): DiagnosticsReport {
        val metrics = ArrayList<Metric>()

        onStep("بررسی شبکه...", 5)
        val netLabel = detectNetworkType(context)
        metrics.add(
            Metric(
                "اتصال", "نوع شبکه", netLabel,
                if (netLabel == "بدون اتصال") Level.BAD else Level.INFO,
                if (isValidated(context)) "تأیید اندروید" else "تأیید نشده"
            )
        )

        onStep("بررسی DNS...", 15)
        val dnsDomestic = resolveMs("aparat.com")
        val dnsIntl = resolveMs("www.gstatic.com")
        val systemDnsHint = "از resolver فعال گوشی؛ ممکن است از حافظهٔ نهان باشد"
        metrics.add(Metric("DNS", "DNS دامنه داخلی", msText(dnsDomestic), levelLow(dnsDomestic, 80L, 250L), systemDnsHint))
        metrics.add(Metric("DNS", "DNS دامنه خارجی", msText(dnsIntl), levelLow(dnsIntl, 120L, 300L), systemDnsHint))

        onStep("اندازه‌گیری تأخیر داخلی...", 30)
        val domestic = tcpSeries(listOf("aparat.com", "digikala.com"), 443, 8, 1800)
        metrics.add(latencyMetric("تأخیر", "تأخیر داخلی", domestic, 150L, 400L))
        metrics.add(jitterMetric("تأخیر", "نوسان داخلی", domestic))

        onStep("اندازه‌گیری مسیر بین‌الملل...", 45)
        val intl = tcpSeries(listOf("1.1.1.1", "www.gstatic.com"), 443, 8, 2200)
        metrics.add(latencyMetric("تأخیر", "تأخیر بین‌الملل", intl, 200L, 500L))
        metrics.add(jitterMetric("تأخیر", "نوسان بین‌الملل", intl))
        metrics.add(failureMetric("تأخیر", "عدم پاسخ نمونه‌های بین‌الملل", intl))

        onStep("بررسی TLS و گواهی...", 60)
        val tls = tlsSeries(listOf("www.cloudflare.com", "www.gstatic.com", "www.youtube.com"), 5, 3000)
        metrics.add(
            Metric(
                "کیفیت", "TCP + هندشیک TLS", msText(tls.medianMs), levelLow(tls.medianMs, 400L, 1000L),
                "${tls.ok} از ${tls.attempted} اتصال؛ DNS از زمان‌گیری جداست"
            )
        )

        val downloadSamples = ArrayList<Double>(3)
        repeat(3) { index ->
            onStep("اندازه‌گیری سرعت دانلود (${index + 1} از ۳)...", 70 + index * 5)
            val sample = downloadMbps(
                "https://speed.cloudflare.com/__down?bytes=1048576&probe=${System.nanoTime()}",
                8000
            )
            if (sample > 0.0) downloadSamples.add(sample)
        }
        val mbps = if (downloadSamples.size >= 2) medianDouble(downloadSamples) else -1.0
        metrics.add(
            Metric(
                "کیفیت", "سرعت دانلود",
                if (mbps < 0) "دادهٔ کافی نیست" else String.format(Locale.US, "%.1f Mbps", mbps),
                when {
                    mbps < 0 -> Level.INFO
                    mbps >= 10.0 -> Level.GOOD
                    mbps >= 2.0 -> Level.WARN
                    else -> Level.BAD
                },
                "میانهٔ ${downloadSamples.size} از ۳ نمونهٔ ۱ مگابایتی"
            )
        )

        onStep("مقایسه DNSها...", 88)
        val dnsResults = listOf("1.1.1.1", "8.8.8.8", "9.9.9.9", "94.140.14.14").map { dns ->
            dns to series(5) { dnsQueryMs(dns, "www.cloudflare.com", 1200) }
        }
        for ((dns, result) in dnsResults) {
            metrics.add(
                Metric(
                    "DNS", dns, msText(result.medianMs), levelLow(result.medianMs, 80L, 250L),
                    "${result.ok} از ${result.attempted} پاسخ UDP"
                )
            )
        }
        val measuredBestDns = dnsResults
            .filter { it.second.ok >= 2 }
            .minByOrNull { it.second.medianMs }
            ?: dnsResults.filter { it.second.ok > 0 }.minByOrNull { it.second.medianMs }
        val bestDns = measuredBestDns?.first ?: getCustomDns(context)
        metrics.add(
            Metric(
                "DNS", "بهترین DNS", measuredBestDns?.first ?: "نامشخص", Level.INFO,
                if (measuredBestDns == null) "پاسخ مستقیم دریافت نشد؛ DNS فعلی حفظ می‌شود: $bestDns"
                else "کمترین میانهٔ پاسخ معتبر DNS"
            )
        )

        onStep("تحلیل نتایج...", 95)
        val domesticOk = domestic.ok > 0
        val intlOk = intl.ok > 0 || tls.ok > 0
        val dpiHeavy = (intl.ok > 0 && tls.ok == 0) ||
            (intl.ok > 0 && (intl.failurePct >= 40 || (intl.ok >= 2 && intl.jitterMs > 80L)))
        val intlCore = tls.ok > 0 && !dpiHeavy

        val recEngine: Int
        val recFrag: Int
        val verdictTitle: String
        val verdictLevel: Level
        val reason: String
        when {
            !domesticOk && !intlOk -> {
                recEngine = 0
                recFrag = 0
                verdictTitle = "اینترنت برقرار نیست"
                verdictLevel = Level.BAD
                reason = "هیچ‌کدام از مقصدها پاسخ ندادند؛ اتصال گوشی را بررسی کنید."
            }
            domesticOk && !intlOk -> {
                recEngine = 3
                recFrag = 2
                verdictTitle = "اینترنت بین‌الملل مسدود یا قطع است"
                verdictLevel = Level.BAD
                reason = "حالت اضطراری DNSTT پیشنهاد می‌شود."
            }
            dpiHeavy -> {
                recEngine = 1
                recFrag = 2
                verdictTitle = "اختلال یا ریست روی مسیر دیده شد"
                verdictLevel = Level.WARN
                reason = "موتور Argo با ضدِاختلال شدید پیشنهاد می‌شود."
            }
            intlCore && mbps >= 5.0 -> {
                recEngine = 6
                recFrag = 0
                verdictTitle = "شبکه سالم و پرسرعت است"
                verdictLevel = Level.GOOD
                reason = "موتور Aether (WARP) برای این شبکه بهترین سرعت را می‌دهد."
            }
            else -> {
                recEngine = 0
                recFrag = 1
                verdictTitle = "کیفیت متوسط"
                verdictLevel = Level.WARN
                reason = "موتور Psiphon با ضدِاختلال استاندارد پایداری بهتری دارد."
            }
        }

        onStep("تمام شد", 100)
        return DiagnosticsReport(
            metrics = metrics,
            verdictTitle = verdictTitle,
            verdictLevel = verdictLevel,
            reason = reason,
            recommendedEngine = recEngine,
            recommendedFragment = recFrag,
            recommendedDns = bestDns
        )
    }

    private fun latencyMetric(group: String, title: String, s: Series, good: Long, warn: Long): Metric =
        Metric(group, title, msText(s.medianMs), levelLow(s.medianMs, good, warn), "${s.ok} از ${s.attempted} اتصال TCP")

    private fun jitterMetric(group: String, title: String, s: Series): Metric = Metric(
        group,
        title,
        if (s.ok < 2) "دادهٔ کافی نیست" else msText(s.jitterMs),
        when {
            s.ok == 0 -> Level.BAD
            s.ok < 2 -> Level.INFO
            s.jitterMs <= 20L -> Level.GOOD
            s.jitterMs <= 80L -> Level.WARN
            else -> Level.BAD
        },
        if (s.ok < 2) "برای محاسبه حداقل دو پاسخ لازم است" else "میانگین اختلاف نمونه‌های پیاپی"
    )

    private fun failureMetric(group: String, title: String, s: Series): Metric = Metric(
        group,
        title,
        "${s.failurePct}%",
        when {
            s.failurePct == 0 -> Level.GOOD
            s.failurePct <= 20 -> Level.WARN
            else -> Level.BAD
        },
        "${s.attempted} تلاش TCP"
    )

    private fun levelLow(valueMs: Long, good: Long, warn: Long): Level = when {
        valueMs < 0 -> Level.BAD
        valueMs <= good -> Level.GOOD
        valueMs <= warn -> Level.WARN
        else -> Level.BAD
    }

    private fun msText(v: Long): String = if (v < 0) "ناموفق" else "$v ms"

    private fun isValidated(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val net = cm.activeNetwork ?: return false
            cm.getNetworkCapabilities(net)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        } catch (_: Throwable) {
            false
        }
    }

    private fun resolveMs(host: String): Long {
        val pool = Executors.newSingleThreadExecutor()
        return try {
            val start = System.nanoTime()
            pool.submit(Callable { InetAddress.getByName(host) }).get(3000, TimeUnit.MILLISECONDS)
            ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
        } catch (_: Throwable) {
            -1L
        } finally {
            pool.shutdownNow()
        }
    }

    /** پاسخ واقعی UDP DNS از resolver انتخاب‌شده؛ -1 یعنی پاسخ معتبر دریافت نشد. */
    private fun dnsQueryMs(server: String, host: String, timeoutMs: Int): Long {
        return try {
            val id = System.nanoTime().toInt() and 0xffff
            val queryOut = ByteArrayOutputStream()
            queryOut.write((id ushr 8) and 0xff)
            queryOut.write(id and 0xff)
            queryOut.write(byteArrayOf(1, 0, 0, 1, 0, 0, 0, 0, 0, 0))
            for (label in host.split('.')) {
                val bytes = label.toByteArray(Charsets.US_ASCII)
                if (bytes.isEmpty() || bytes.size > 63) return -1L
                queryOut.write(bytes.size)
                queryOut.write(bytes)
            }
            queryOut.write(0)
            queryOut.write(byteArrayOf(0, 1, 0, 1))
            val query = queryOut.toByteArray()
            val address = InetAddress.getByName(server)
            DatagramSocket().use { socket ->
                socket.soTimeout = timeoutMs
                socket.connect(address, 53)
                val responseData = ByteArray(512)
                val response = DatagramPacket(responseData, responseData.size)
                val start = System.nanoTime()
                socket.send(DatagramPacket(query, query.size, address, 53))
                socket.receive(response)
                if (response.length < 12) return -1L
                val responseId = ((response.data[0].toInt() and 0xff) shl 8) or
                    (response.data[1].toInt() and 0xff)
                val flags = response.data[2].toInt() and 0xff
                val answerCount = ((response.data[6].toInt() and 0xff) shl 8) or
                    (response.data[7].toInt() and 0xff)
                if (responseId != id || (flags and 0x80) == 0 ||
                    (response.data[3].toInt() and 0x0f) != 0 || answerCount == 0
                ) return -1L
                ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
            }
        } catch (_: Throwable) {
            -1L
        }
    }

    /** سرعت دانلود بر حسب مگابیت بر ثانیه؛ -1 یعنی ناموفق. */
    private fun downloadMbps(url: String, timeoutMs: Int): Double {
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            conn.setRequestProperty("Cache-Control", "no-cache")
            val start = System.nanoTime()
            var total = 0L
            try {
                conn.inputStream.use { input ->
                    val buf = ByteArray(16384)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                    }
                }
            } finally {
                conn.disconnect()
            }
            val seconds = (System.nanoTime() - start) / 1_000_000_000.0
            if (total <= 0L || seconds <= 0.0) -1.0 else (total * 8.0 / 1_000_000.0) / seconds
        } catch (_: Throwable) {
            -1.0
        }
    }

    private fun detectNetworkType(context: Context): String {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return "نامشخص"
            val net = cm.activeNetwork ?: return "بدون اتصال"
            val caps = cm.getNetworkCapabilities(net) ?: return "نامشخص"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "دیتای موبایل"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "اترنت"
                else -> "سایر"
            }
        } catch (_: Throwable) {
            "نامشخص"
        }
    }

    private fun tcpPing(address: InetAddress, port: Int, timeoutMs: Int): Long {
        return try {
            val start = System.nanoTime()
            Socket().use { socket ->
                socket.connect(InetSocketAddress(address, port), timeoutMs)
            }
            ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
        } catch (_: Throwable) {
            -1L
        }
    }

    private fun tlsPing(host: String, address: InetAddress, port: Int, timeoutMs: Int): Long {
        return try {
            val start = System.nanoTime()
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            Socket().use { tcp ->
                tcp.connect(InetSocketAddress(address, port), timeoutMs)
                (factory.createSocket(tcp, host, port, true) as SSLSocket).use { ssl ->
                    ssl.soTimeout = timeoutMs
                    ssl.sslParameters = ssl.sslParameters.apply {
                        endpointIdentificationAlgorithm = "HTTPS"
                    }
                    ssl.startHandshake()
                }
            }
            ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
        } catch (_: Throwable) {
            -1L
        }
    }
}
