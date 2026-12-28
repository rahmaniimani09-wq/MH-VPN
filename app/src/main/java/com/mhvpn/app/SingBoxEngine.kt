package com.mhvpn.app

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

object SingBoxEngine {

    private const val TAG = "MH-SingBox"
    const val DEFAULT_SOCKS_PORT = 10809

    @Volatile private var proc: Process? = null
    @Volatile private var stopping = false

    val isAlive: Boolean
        get() = proc?.let { p -> runCatching { p.exitValue(); false }.getOrDefault(true) } ?: false

    fun binaryFile(context: Context): File =
        File(context.applicationInfo.nativeLibraryDir, "libsingbox.so")

    fun isAvailable(context: Context): Boolean = binaryFile(context).let { it.exists() && it.canExecute() }

    @Synchronized
    fun start(
        context: Context,
        configJson: String,
        socksPort: Int = DEFAULT_SOCKS_PORT,
        sensitiveConfig: Boolean = false,
        onLog: (String) -> Unit = {}
    ): Boolean {
        stop()
        val bin = binaryFile(context)
        if (!bin.exists() || !bin.canExecute()) {
            val reason = if (!bin.exists()) "فایل libsingbox.so در این دستگاه موجود نیست." else "فایل libsingbox.so قابلیت اجرا ندارد."
            Log.e(TAG, "$reason (${bin.absolutePath})")
            onLog("✕ $reason")
            return false
        }

        return try {
            val workDir = File(context.filesDir, "singbox").apply { mkdirs() }
            val tmpDir = File(context.cacheDir, "singbox-tmp").apply { mkdirs() }
            val configSource = if (sensitiveConfig) "stdin" else {
                File(workDir, "config.json").apply { writeText(configJson) }.absolutePath
            }
            stopping = false
            val pb = ProcessBuilder(bin.absolutePath, "run", "-c", configSource)
                .directory(workDir)
                .redirectErrorStream(true)
            pb.environment().apply {
                put("TMPDIR", tmpDir.absolutePath)
                put("HOME", workDir.absolutePath)
            }
            val p = pb.start()
            proc = p

            val loggedErrors = AtomicInteger(0)
            Thread({
                runCatching {
                    p.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            if (line.isBlank()) return@forEach
                            if (!sensitiveConfig) Log.d(TAG, safeCoreLog(line).take(250))
                            val isError = line.contains("error", ignoreCase = true) ||
                                line.contains("fatal", ignoreCase = true) ||
                                line.contains("panic", ignoreCase = true)
                            if (isError && loggedErrors.incrementAndGet() <= 12) {
                                onLog("⚠ sing-box: ${safeCoreLog(line)}")
                            }
                        }
                    }
                }
            }, "mh-singbox-log").apply { isDaemon = true }.start()

            if (sensitiveConfig) {
                p.outputStream.use { it.write(configJson.toByteArray(Charsets.UTF_8)) }
            } else {
                p.outputStream.close()
            }
            val ready = awaitPortOpen(socksPort, 4000L)
            if (!ready) {
                val exitCode = runCatching { p.exitValue() }.getOrNull()
                onLog(if (exitCode != null) "✕ sing-box پیش از باز شدن SOCKS خارج شد (کد $exitCode)."
                    else "✕ sing-box روی پورت SOCKS $socksPort طی ۴ ثانیه آماده نشد.")
                stop()
            }
            ready
        } catch (e: Exception) {
            val reason = e.message?.take(180) ?: e.javaClass.simpleName
            Log.e(TAG, "Failed to start sing-box: $reason")
            onLog("✕ اجرای sing-box ناموفق بود: $reason")
            stop()
            false
        }
    }

    @Synchronized
    fun stop() {
        val p = proc ?: return
        stopping = true
        proc = null
        runCatching {
            p.destroy()
            if (!p.waitFor(1000, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
                p.waitFor(500, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun awaitPortOpen(port: Int, timeoutMs: Long): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline && !stopping && isAlive) {
            try {
                Socket(Proxy.NO_PROXY).use { s ->
                    s.connect(InetSocketAddress("127.0.0.1", port), 300)
                    return true
                }
            } catch (_: Exception) {
                try { Thread.sleep(120) } catch (_: InterruptedException) { return false }
            }
        }
        return false
    }

    // ── تست واقعی ۲ سایته TLS و سرعت دانلود از داخل SOCKS5 ────────────────────────────

    data class RealProbeResult(
        val ok: Boolean,
        val realPingMs: Long,
        val speedKbps: Long,
        val failureReason: String? = null
    )

    private val trustAll = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
    }

    private val tlsFactory by lazy {
        SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(trustAll), SecureRandom())
        }.socketFactory
    }

    /**
     * A real TLS handshake through SOCKS5; the caller can try an independent target on failure.
     */
    fun tlsHandshakeThroughSocks(port: Int, host: String, timeoutMs: Int = 5000): Long {
        val t0 = SystemClock.elapsedRealtime()
        return try {
            Socket(Proxy.NO_PROXY).use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), 2000)
                s.soTimeout = timeoutMs
                val o = s.getOutputStream()
                val i = s.getInputStream()
                o.write(byteArrayOf(5, 1, 0))
                o.flush()
                if (i.read() != 5 || i.read() != 0) return -1L
                val h = host.toByteArray(Charsets.US_ASCII)
                o.write(byteArrayOf(5, 1, 0, 3, h.size.toByte()) + h + byteArrayOf(0x01, 0xBB.toByte()))
                o.flush()
                if (i.read() != 5 || i.read() != 0) return -1L
                i.read()
                val skip = when (i.read()) {
                    1 -> 4
                    4 -> 16
                    3 -> i.read()
                    else -> return -1L
                }
                repeat(skip + 2) { if (i.read() < 0) return -1L }
                (tlsFactory.createSocket(s, host, 443, true) as SSLSocket).use { tls ->
                    tls.sslParameters = tls.sslParameters.apply {
                        serverNames = listOf(SNIHostName(host))
                    }
                    tls.startHandshake()
                }
                SystemClock.elapsedRealtime() - t0
            }
        } catch (_: Exception) {
            -1L
        }
    }

    /** Tests a neutral TLS destination (with fallback) and downloads 256 KiB through SOCKS5. */
    fun measureRealSpeedThroughSocks(port: Int): RealProbeResult {
        // One successful independent destination is enough; social-media sites may be blocked.
        val targets = listOf("www.gstatic.com", "www.cloudflare.com")
        var successfulHost: String? = null
        var successfulPing = -1L
        val probePool = java.util.concurrent.Executors.newFixedThreadPool(targets.size)
        try {
            val futures = targets.map { host ->
                probePool.submit<Pair<String, Long>> {
                    host to tlsHandshakeThroughSocks(port, host, 2800)
                }
            }
            for (future in futures) {
                val result = runCatching { future.get(3200, TimeUnit.MILLISECONDS) }.getOrNull() ?: continue
                if (result.second > 0L) {
                    successfulHost = result.first
                    successfulPing = result.second
                    break
                }
            }
        } finally {
            probePool.shutdownNow()
        }
        if (successfulHost == null) {
            return RealProbeResult(false, -1L, 0L, "TLS probe failed for ${targets.joinToString(", ")}")
        }
        val avgPing = successfulPing

        // تست دانلود واقعی ۲۵۶ کیلوبایت برای تشخیص سرورهای شلوغِ بی‌سرعت
        var speedKbps = 0L
        runCatching {
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))
            val conn = (URL("https://speed.cloudflare.com/__down?bytes=262144").openConnection(proxy) as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 6000
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            val start = SystemClock.elapsedRealtime()
            var totalBytes = 0L
            conn.inputStream.use { input ->
                val buf = ByteArray(16384)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    totalBytes += n
                }
            }
            conn.disconnect()
            val elapsedMs = (SystemClock.elapsedRealtime() - start).coerceAtLeast(1L)
            if (totalBytes > 0) {
                speedKbps = (totalBytes * 1000L) / (elapsedMs * 1024L)
            }
        }
        return RealProbeResult(true, avgPing, speedKbps)
    }

    private fun safeCoreLog(line: String): String {
        val redacted = line.take(220).replace(
            Regex("""(?i)(["']?(?:private[_ -]?key|pre_shared_key|password|uuid|token|secret)["']?\s*[:=]\s*["']?)[^,\s}"']+""")
        ) { match -> "${match.groupValues[1]}<redacted>" }
        return redacted
    }
}
