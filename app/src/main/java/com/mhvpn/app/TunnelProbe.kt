package com.mhvpn.app

import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * اندازه‌گیری تأخیر واقعی (RTT) از داخل تونل.
 *
 * هر نمونه یک درخواست HEAD سبک است که روی همان اتصال keep-alive فرستاده می‌شود.
 * اولین درخواست فقط اتصال را می‌سازد و اندازه‌گیری نمی‌شود، پس عدد نهایی زمان
 * رفت‌وبرگشت است، نه زمان ساخت تونل. میانهٔ نمونه‌ها برگردانده می‌شود تا یک جهش
 * تصادفی عدد را خراب نکند. اگر تونل جواب ندهد، -1 برمی‌گردد.
 */
object TunnelProbe {

    private const val PROBE_URL = "https://www.gstatic.com/generate_204"

    fun measureRtt(socksPort: Int, samples: Int = 3, timeoutMs: Long = 3000L): Long {
        if (socksPort <= 0 || samples <= 0) return -1L
        val client = OkHttpClient.Builder()
            .proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort)))
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs * 2, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
        val request = Request.Builder().url(PROBE_URL).head().build()
        return try {
            // نمونهٔ اول فقط اتصال keep-alive را می‌سازد؛ اگر این هم شکست بخورد، تونل زنده نیست.
            client.newCall(request).execute().use { resp ->
                if (resp.code !in 200..399) return -1L
            }
            val values = ArrayList<Long>(samples)
            repeat(samples) {
                val start = System.nanoTime()
                try {
                    client.newCall(request).execute().use { resp ->
                        if (resp.code in 200..399) {
                            values.add(((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L))
                        }
                    }
                } catch (_: Throwable) {
                }
            }
            if (values.isEmpty()) -1L else values.sorted()[values.size / 2]
        } catch (_: Throwable) {
            -1L
        } finally {
            client.connectionPool.evictAll()
        }
    }
}
