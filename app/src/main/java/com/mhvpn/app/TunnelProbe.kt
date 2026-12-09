package com.mhvpn.app

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket

/**
 * اندازه‌گیری زمان برقراری اتصال TCP از داخل SOCKS تونل.
 * TLS و زمان پاسخ HTTP وارد عدد نمی‌شوند؛ از چند نمونهٔ موفق میانه گرفته می‌شود.
 */
object TunnelProbe {

    private val TARGETS = listOf("1.1.1.1", "8.8.8.8", "9.9.9.9")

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
