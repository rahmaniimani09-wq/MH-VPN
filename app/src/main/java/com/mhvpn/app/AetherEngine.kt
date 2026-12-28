package com.mhvpn.app

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

object AetherEngine {

    private const val TAG = "MH-Aether"
    private const val SERVING_MARKER = "socks5 server listening on"

    @Volatile private var proc: Process? = null
    @Volatile private var stopping = false

    val isAlive: Boolean
        get() = proc?.let { p -> runCatching { p.exitValue(); false }.getOrDefault(true) } ?: false

    fun binaryFile(context: Context): File =
        File(context.applicationInfo.nativeLibraryDir, "libaether.so")

    @Synchronized
    fun start(
        context: Context,
        socksPort: Int,
        customDns: String,
        onLog: (String) -> Unit
    ): Int {
        stop()
        val bin = binaryFile(context)
        if (!bin.exists()) {
            onLog("✕ هسته Aether (libaether.so) در این بیلد یافت نشد.")
            return -1
        }
        if (!bin.canExecute()) {
            onLog("✕ فایل هسته Aether قابلیت اجرا ندارد (${bin.absolutePath}).")
            return -1
        }

        val workDir = File(context.filesDir, "aether_core").apply { mkdirs() }
        val tmpDir = File(context.cacheDir, "aether_tmp").apply { mkdirs() }
        val dnsArg = if (customDns.isNotBlank() && customDns != "1.1.1.1") "$customDns,1.1.1.1" else "1.1.1.1,1.0.0.1"

        val attempts = listOf(
            "MASQUE (HTTP/2 + Noize)" to listOf(
                bin.absolutePath,
                "--bind", "127.0.0.1:$socksPort",
                "--masque",
                "--balanced",
                "-4",
                "--quick-reconnect",
                "--noize", "balanced",
                "--dns", dnsArg
            ),
            "WireGuard (WARP + Noize)" to listOf(
                bin.absolutePath,
                "--bind", "127.0.0.1:$socksPort",
                "--wg",
                "--balanced",
                "-4",
                "--quick-reconnect",
                "--noize", "balanced",
                "--dns", dnsArg
            )
        )

        for ((label, args) in attempts) {
            if (FreeOfficialCores.isAborted) return -1
            onLog("⚡ راه‌اندازی Aether روی حالت $label (پورت $socksPort)...")
            val ok = launchAndAwaitServing(
                context = context,
                workDir = workDir,
                tmpDir = tmpDir,
                args = args,
                useMasqueH2 = label.startsWith("MASQUE"),
                timeoutMs = 38_000L,
                onLog = onLog
            )
            if (ok) {
                onLog("✓ هسته واقعی Aether آماده شد ($label)")
                return socksPort
            }
            stop()
            if (FreeOfficialCores.isAborted) return -1
            onLog("⚠ حالت $label پاسخ نداد؛ تلاش با پروتکل جایگزین...")
        }

        onLog("✕ هسته Aether نتوانست تونل برقرار کند.")
        return -1
    }

    private fun launchAndAwaitServing(
        context: Context,
        workDir: File,
        tmpDir: File,
        args: List<String>,
        useMasqueH2: Boolean,
        timeoutMs: Long,
        onLog: (String) -> Unit
    ): Boolean {
        return try {
            stopping = false
            val serving = AtomicBoolean(false)
            val lastDiagnostic = AtomicReference<String?>(null)
            val pb = ProcessBuilder(args)
                .directory(workDir)
                .redirectErrorStream(true)
            val nativeDir = context.applicationInfo.nativeLibraryDir
            pb.environment().apply {
                put("HOME", workDir.absolutePath)
                put("TMPDIR", tmpDir.absolutePath)
                put("AETHER_MASQUE_HTTP2", if (useMasqueH2) "1" else "0")
                put("AETHER_LOG_LEVEL", "info")
                val existingLd = get("LD_LIBRARY_PATH")
                put("LD_LIBRARY_PATH", if (existingLd.isNullOrBlank()) nativeDir else "$nativeDir:$existingLd")
            }

            val process = pb.start()
            proc = process

            Thread({
                runCatching {
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            if (line.isBlank()) return@forEach
                            Log.d(TAG, line.take(240))
                            if (line.contains(SERVING_MARKER, ignoreCase = true)) {
                                serving.set(true)
                            }
                            if (line.contains("error", ignoreCase = true) ||
                                line.contains("failed", ignoreCase = true) ||
                                line.contains("connected", ignoreCase = true) ||
                                line.contains("endpoint", ignoreCase = true)
                            ) {
                                val detail = line.take(160)
                                lastDiagnostic.set(detail)
                                onLog("⚡ $detail")
                            }
                        }
                    }
                }
            }, "mh-aether-log").apply { isDaemon = true }.start()

            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (SystemClock.elapsedRealtime() < deadline && !stopping && !FreeOfficialCores.isAborted && isAlive) {
                if (serving.get()) return true
                try { Thread.sleep(200) } catch (_: InterruptedException) { return false }
            }
            val ready = serving.get()
            if (!ready && !FreeOfficialCores.isAborted) {
                val exitCode = runCatching { process.exitValue() }.getOrNull()
                val detail = lastDiagnostic.get()?.let { " • $it" }.orEmpty()
                onLog(if (exitCode != null) "✕ هسته Aether پیش از آماده‌شدن SOCKS خارج شد (کد $exitCode)$detail"
                    else "✕ SOCKS در مهلت ${timeoutMs / 1000} ثانیه‌ای Aether آماده نشد$detail")
            }
            ready
        } catch (e: Exception) {
            onLog("✕ خطا در اجرای Aether: ${e.message ?: e.javaClass.simpleName}")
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
            if (!p.waitFor(400, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
                p.waitFor(400, TimeUnit.MILLISECONDS)
            }
        }
    }
}
