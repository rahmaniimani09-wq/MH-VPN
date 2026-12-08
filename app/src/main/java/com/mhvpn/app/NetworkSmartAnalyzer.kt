package com.mhvpn.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.InetSocketAddress
import java.net.Socket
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

    data class DiagnosticsReport(
        val summaryText: String,
        val recommendedEngine: Int,
        val recommendedFragment: Int,
        val recommendedDns: String
    )

    fun getSavedEngineMode(context: Context): Int {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return p.getInt(KEY_ENGINE_MODE, 0).coerceIn(0, 6)
    }

    fun setSavedEngineMode(context: Context, mode: Int) {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        p.edit().putInt(KEY_ENGINE_MODE, mode.coerceIn(0, 6)).apply()
    }

    fun getEngineShortName(mode: Int): String = when (mode) {
        0 -> "Psiphon"
        1 -> "Argo"
        2 -> "Lantern"
        3 -> "DNSTT"
        4 -> "WARP"
        5 -> "Firefox VPN"
        6 -> "Aether (WARP)"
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

    fun runFullDiagnostics(context: Context): DiagnosticsReport {
        val netLabel = detectNetworkType(context)

        val domesticPings = listOf(
            tcpPing("aparat.com", 443, 2500),
            tcpPing("digikala.com", 443, 2500),
            tcpPing("aparat.com", 443, 2500)
        ).filter { it > 0 }

        val domesticAvg = if (domesticPings.isNotEmpty()) domesticPings.average().toLong() else -1L
        val jitter = if (domesticPings.size >= 2) {
            domesticPings.zipWithNext { a, b -> abs(a - b) }.average().toLong()
        } else 0L

        val cfTcp = tcpPing("1.1.1.1", 443, 2500)
        val cfTls = tlsPing("cloudflare.com", 443, 3000)
        val googleTls = tlsPing("www.gstatic.com", 443, 3000)

        val dnsCandidates = listOf("1.1.1.1", "8.8.8.8", "9.9.9.9", "94.140.14.14")
        val dnsResults = dnsCandidates.map { dns ->
            dns to tcpPing(dns, 53, 2000)
        }
        val bestDns = dnsResults
            .filter { it.second > 0 }
            .minByOrNull { it.second }
            ?.first ?: "1.1.1.1"

        val hasDomestic = domesticAvg > 0
        val hasIntl = cfTcp > 0 || cfTls > 0 || googleTls > 0
        val dpiHeavy = (cfTcp > 0 && cfTls <= 0) || jitter > 80

        val recEngine: Int
        val recFrag: Int
        val reason: String

        when {
            !hasDomestic && !hasIntl -> {
                recEngine = 0
                recFrag = 0
                reason = "اتصال اینترنت فعال شناسایی نشد؛ ابتدا اینترنت گوشی را بررسی کنید."
            }
            hasDomestic && !hasIntl -> {
                recEngine = 3
                recFrag = 2
                reason = "اینترنت بین‌الملل محدود یا قطع است؛ حالت اضطراری DNSTT پیشنهاد می‌شود."
            }
            cfTls > 0 && !dpiHeavy -> {
                recEngine = 6
                recFrag = 0
                reason = "دسترسی مستقیم به کلودفلر پایدار است؛ موتور مستقل Aether (WARP) بهترین سرعت را می‌دهد."
            }
            dpiHeavy -> {
                recEngine = 1
                recFrag = 2
                reason = "اختلال یا ریست TLS روی شبکه دیده شد؛ موتور Argo با ضد‌اختلال شدید پیشنهاد می‌شود."
            }
            else -> {
                recEngine = 0
                recFrag = 1
                reason = "وضعیت شبکه معمولی است؛ موتور Psiphon با ضد‌اختلال استاندارد پایداری بالایی دارد."
            }
        }

        val dnsSummary = dnsResults.joinToString("\n") { (ip, ms) ->
            "• $ip: ${if (ms > 0) "${ms}ms" else "بدون پاسخ"}"
        }

        val summary = buildString {
            appendLine("📶 نوع شبکه: $netLabel")
            appendLine("🇮🇷 شبکه داخلی: ${if (domesticAvg > 0) "${domesticAvg}ms (نوسان ${jitter}ms)" else "ناموفق"}")
            appendLine("🌍 کلودفلر (TLS): ${if (cfTls > 0) "${cfTls}ms" else "مسدود / بدون پاسخ"}")
            appendLine("🌐 گوگل (TLS): ${if (googleTls > 0) "${googleTls}ms" else "مسدود / بدون پاسخ"}")
            appendLine()
            appendLine("🔎 مقایسه DNSها:")
            appendLine(dnsSummary)
            appendLine()
            appendLine("✅ پیشنهاد هوشمند:")
            appendLine("• موتور: ${getEngineShortName(recEngine)}")
            appendLine("• DNS برتر: $bestDns")
            appendLine("• ضد‌اختلال: ${when (recFrag) { 0 -> "خاموش"; 1 -> "استاندارد"; else -> "شدید" }}")
            append("💡 $reason")
        }

        return DiagnosticsReport(
            summaryText = summary,
            recommendedEngine = recEngine,
            recommendedFragment = recFrag,
            recommendedDns = bestDns
        )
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

    private fun tcpPing(host: String, port: Int, timeoutMs: Int): Long {
        return try {
            val start = System.currentTimeMillis()
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
            }
            (System.currentTimeMillis() - start).coerceAtLeast(1L)
        } catch (_: Throwable) {
            -1L
        }
    }

    private fun tlsPing(host: String, port: Int, timeoutMs: Int): Long {
        return try {
            val start = System.currentTimeMillis()
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            (factory.createSocket() as SSLSocket).use { ssl ->
                ssl.soTimeout = timeoutMs
                ssl.connect(InetSocketAddress(host, port), timeoutMs)
                ssl.startHandshake()
            }
            (System.currentTimeMillis() - start).coerceAtLeast(1L)
        } catch (_: Throwable) {
            -1L
        }
    }
}
