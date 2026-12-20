package com.mhvpn.app

import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/**
 * اندازه‌گیری زمان برقراری اتصال TCP از داخل SOCKS تونل.
 * TLS و زمان پاسخ HTTP وارد عدد نمی‌شوند؛ از چند نمونهٔ موفق میانه گرفته می‌شود.
 */
object TunnelProbe {

    private val TARGETS = listOf("1.1.1.1", "8.8.8.8", "9.9.9.9")

    /** Verifies an actual request through SOCKS without relying on DNS or a TCP port-open scan. */
    fun measureHttpRtt(socksPort: Int, samples: Int = 2, timeoutMs: Long = 1500L): Long {
        if (socksPort <= 0 || samples <= 0) return -1L
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort))
        val values = ArrayList<Long>(samples)
        repeat(samples) {
            try {
                Socket(proxy).use { socket ->
                    val start = System.nanoTime()
                    socket.connect(InetSocketAddress("1.1.1.1", 80), timeoutMs.toInt().coerceAtLeast(1))
                    socket.soTimeout = timeoutMs.toInt().coerceAtLeast(1)
                    socket.getOutputStream().apply {
                        write(("GET /generate_204 HTTP/1.1\r\n" +
                            "Host: cp.cloudflare.com\r\n" +
                            "Connection: close\r\n\r\n").toByteArray(StandardCharsets.US_ASCII))
                        flush()
                    }
                    val status = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII)).readLine()
                    val code = status?.split(' ')?.getOrNull(1)?.toIntOrNull()
                    if (code != null && code in 200..399) {
                        values.add(((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L))
                    }
                }
            } catch (_: Throwable) { }
        }
        if (values.isEmpty()) return -1L
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            ((sorted[middle - 1].toDouble() + sorted[middle].toDouble()) / 2.0).toLong()
        } else sorted[middle]
    }

    /** Returns Cloudflare Trace's WARP state through the given SOCKS tunnel, or null if unavailable. */
    fun fetchCloudflareWarpStatus(socksPort: Int, timeoutMs: Int = 4000): String? {
        if (socksPort <= 0) return null
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort))
        val connection = try {
            (URL("https://www.cloudflare.com/cdn-cgi/trace").openConnection(proxy) as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                useCaches = false
            }
        } catch (_: Throwable) {
            return null
        }
        return try {
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.bufferedReader().use { reader ->
                reader.lineSequence()
                    .firstOrNull { it.startsWith("warp=") }
                    ?.substringAfter("warp=")
                    ?.trim()
                    ?.lowercase()
            }
        } catch (_: Throwable) {
            null
        } finally {
            connection.disconnect()
        }
    }

    /** Prefer a real HTTP probe; retain the TCP-through-SOCKS fallback for restricted probe hosts. */
    fun measureVerifiedRtt(socksPort: Int, samples: Int = 2, timeoutMs: Long = 1500L): Long =
        measureHttpRtt(socksPort, samples, timeoutMs).takeIf { it > 0L }
            ?: measureRtt(socksPort, samples = 1, timeoutMs = timeoutMs)

    fun measureRtt(socksPort: Int, samples: Int = 5, timeoutMs: Long = 1800L): Long {
        if (socksPort <= 0 || samples <= 0) return -1L
        val minimumSuccesses = minOf(samples, 3)
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort))
        for (target in TARGETS) {
            val values = ArrayList<Long>(samples)
            repeat(samples) {
                val measured = measureTcpConnect(proxy, target, timeoutMs)
                if (measured > 0L) values.add(measured)
            }
            if (values.size >= minimumSuccesses) {
                val sorted = values.sorted()
                val middle = sorted.size / 2
                return if (sorted.size % 2 == 0) {
                    ((sorted[middle - 1].toDouble() + sorted[middle].toDouble()) / 2.0).toLong()
                } else sorted[middle]
            }
        }
        return -1L
    }

    /** IP خروجی تونل و کشور آن را از یک سرویس نشانه‌گذاری می‌گیرد؛ در خطا null برمی‌گرداند. */
    fun fetchExitInfo(socksPort: Int, timeoutMs: Int = 4000): String? {
        if (socksPort <= 0) return null
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort))
        return try {
            val conn = URL("https://www.cloudflare.com/cdn-cgi/trace").openConnection(proxy) as HttpURLConnection
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.useCaches = false
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val ip = body.lineSequence().firstOrNull { it.startsWith("ip=") }?.substringAfter("=")
            val loc = body.lineSequence().firstOrNull { it.startsWith("loc=") }?.substringAfter("=")
            when {
                ip.isNullOrBlank() -> null
                loc.isNullOrBlank() -> ip
                else -> "$ip ($loc)"
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun measureTcpConnect(proxy: Proxy, target: String, timeoutMs: Long): Long {
        return try {
            val start = System.nanoTime()
            Socket(proxy).use { socket ->
                socket.connect(
                    InetSocketAddress(target, 443),
                    timeoutMs.toInt().coerceAtLeast(1)
                )
            }
            ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
        } catch (_: Throwable) {
            -1L
        }
    }
}
