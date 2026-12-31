package com.mhvpn.app

import android.content.Context
import android.os.Process as AndroidProcess
import android.os.SystemClock
import android.system.Os
import com.mhvpn.app.tor.OnionHopTProxyService as TProxyService
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Runs Tor Browser's verified Android bundle with OnionHop's bridge and tunnel safeguards. */
object TorVpnEngine {

    const val MODE = 11

    private const val TOR_BINARY = "libTor.so"
    private const val LYREBIRD_BINARY = "libLyrebird.so"
    private const val SOCKS_HOST = "127.0.0.1"
    const val DNS_ADDRESS = "198.18.0.2"
    const val TUN_ADDRESS = "198.18.0.1"
    private const val FIRST_EPOCH = 241
    private const val LAST_EPOCH = 254
    private const val BOOTSTRAP_TIMEOUT_MS = 180_000L
    private val bootstrapPattern = Regex("Bootstrapped\\s+(\\d+)%")
    private val torWarningPattern = Regex("\\[(warn|err|error)\\]", RegexOption.IGNORE_CASE)

    @Volatile private var torProcess: Process? = null
    @Volatile private var outputThread: Thread? = null
    @Volatile private var bootstrappedPercent = 0

    @Synchronized
    fun start(
        context: Context,
        socksPort: Int,
        shouldAbort: () -> Boolean,
        onLog: (String) -> Unit,
        forceNextServer: Boolean = false
    ): Int {
        stopInternal()
        if (socksPort !in 1..65535) return -1

        return try {
            TProxyService.TProxyAnswerNames(false)
            val binary = File(context.applicationInfo.nativeLibraryDir, TOR_BINARY)
            val lyrebird = File(context.applicationInfo.nativeLibraryDir, LYREBIRD_BINARY)
            if (!binary.isFile || !lyrebird.isFile) {
                throw IOException("Tor or lyrebird binary is missing")
            }
            val home = File(context.noBackupFilesDir, "tor").apply { mkdirs() }
            val data = File(home, "data").apply { mkdirs() }
            val geoIp = File(home, "geoip")
            if (!geoIp.isFile || geoIp.length() == 0L) {
                context.assets.open("tor/geoip").use { input -> geoIp.outputStream().use(input::copyTo) }
            }
            runCatching { Os.chmod(home.path, 448) }
            runCatching { Os.chmod(data.path, 448) }
            binary.setExecutable(true, false)
            lyrebird.setExecutable(true, false)

            val bridgeLines = context.assets.open("tor/bridges/obfs4-tested.txt")
                .bufferedReader(Charsets.UTF_8)
                .useLines { lines ->
                    lines.map { it.trim() }
                        .filter { it.startsWith("obfs4 ") && it.none { ch -> ch == '\n' || ch == '\r' || ch == '#' } }
                        .distinct()
                        .toList()
                }
            if (bridgeLines.isEmpty()) throw IOException("No tested bundled Tor bridges are available")
            onLog("🧅 بارگذاری ${bridgeLines.size} پل obfs4 آزمایش‌شده.")
            val prefs = context.getSharedPreferences("mh_vpn_tor", Context.MODE_PRIVATE)
            val previousRotation = prefs.getInt("bridge_rotation", 0).coerceAtLeast(0)
            val rotation = if (forceNextServer && bridgeLines.size > 1) {
                (previousRotation + 1) % bridgeLines.size
            } else {
                previousRotation % bridgeLines.size
            }
            if (forceNextServer) prefs.edit().putInt("bridge_rotation", rotation).apply()
            val orderedBridges = bridgeLines.indices.map { bridgeLines[(rotation + it) % bridgeLines.size] }

            val torrc = File(home, "torrc")
            torrc.writeText(buildTorConfig(data, geoIp, lyrebird, socksPort, orderedBridges))
            val checker = ProcessBuilder(binary.absolutePath, "-f", torrc.absolutePath, "--verify-config")
                .directory(home)
                .redirectErrorStream(true)
                .apply {
                    environment()["HOME"] = home.absolutePath
                    environment()["TMPDIR"] = context.cacheDir.absolutePath
                }
                .start()
            val verifyReader = Thread({
                runCatching {
                    checker.inputStream.bufferedReader().use { reader ->
                        while (reader.readLine() != null) Unit
                    }
                }
            }, "mh-tor-verify-output").apply { isDaemon = true; start() }
            if (!checker.waitFor(10, TimeUnit.SECONDS)) {
                checker.destroy()
                runCatching { checker.waitFor(500, TimeUnit.MILLISECONDS) }
                throw IOException("Tor configuration check timed out")
            }
            verifyReader.join(500)
            if (checker.exitValue() != 0) throw IOException("Tor rejected its configuration")

            bootstrappedPercent = 0
            val reachedBootstrap = CountDownLatch(1)
            val process = ProcessBuilder(binary.absolutePath, "-f", torrc.absolutePath)
                .directory(home)
                .redirectErrorStream(true)
                .apply {
                    environment()["HOME"] = home.absolutePath
                    environment()["TMPDIR"] = context.cacheDir.absolutePath
                }
                .start()
            torProcess = process
            outputThread = Thread({
                try {
                    process.inputStream.bufferedReader().useLines { lines ->
                        var warningCount = 0
                        lines.forEach { line ->
                            val percent = bootstrapPattern.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()
                            if (percent != null) {
                                if (percent > bootstrappedPercent) {
                                    bootstrappedPercent = percent.coerceIn(0, 100)
                                    onLog("🧅 آمادگی Tor: $bootstrappedPercent٪")
                                }
                                if (percent >= 100) reachedBootstrap.countDown()
                            } else if (warningCount < 12 && torWarningPattern.containsMatchIn(line)) {
                                warningCount++
                                onLog("Tor: ${line.take(240)}")
                            }
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    reachedBootstrap.countDown()
                }
            }, "mh-tor-output").apply { isDaemon = true; start() }

            val deadline = SystemClock.elapsedRealtime() + BOOTSTRAP_TIMEOUT_MS
            while (SystemClock.elapsedRealtime() < deadline) {
                if (shouldAbort()) throw IOException("Tor startup cancelled")
                if (bootstrappedPercent >= 100 && process.isAlive) {
                    onLog("✓ Tor آماده شد؛ پاسخ DNS پس از راه‌اندازی تونل فعال می‌شود.")
                    return socksPort
                }
                if (!process.isAlive) {
                    val exitCode = runCatching { process.exitValue() }.getOrDefault(-1)
                    throw IOException("Tor exited with code $exitCode before bootstrap completed")
                }
                reachedBootstrap.await(500, TimeUnit.MILLISECONDS)
            }
            throw IOException("Tor bootstrap timed out")
        } catch (t: Throwable) {
            runCatching { TProxyService.TProxyAnswerNames(false) }
            stopInternal()
            if (t.message != "Tor startup cancelled") {
                onLog("✕ اتصال Tor آماده نشد: ${throwableText(t)}")
            }
            -1
        }
    }

    @Synchronized
    fun stop() {
        runCatching { TProxyService.TProxyAnswerNames(false) }
        stopInternal()
    }

    fun buildTunConfig(socksPort: Int, epoch: Int): String = """
        tunnel:
          mtu: 1280
          ipv4: $TUN_ADDRESS
          icmp: 'off'
        socks5:
          address: $SOCKS_HOST
          port: $socksPort
          udp: 'reject'
        mapdns:
          address: $DNS_ADDRESS
          port: 53
          network: $epoch.0.0.0
          netmask: 255.0.0.0
          cache-size: 10000
        misc:
          connect-timeout: 5000
          tcp-read-write-timeout: 3600000
          max-session-count: 1024
          log-level: error
        """.trimIndent() + "\n"

    fun nextEpoch(context: Context): Int {
        val prefs = context.getSharedPreferences("mh_vpn_tor", Context.MODE_PRIVATE)
        val previous = prefs.getInt("tunnel_epoch", 0)
        val next = if (previous in FIRST_EPOCH until LAST_EPOCH) previous + 1 else FIRST_EPOCH
        prefs.edit().putInt("tunnel_epoch", next).apply()
        return next
    }

    private fun buildTorConfig(
        data: File,
        geoIp: File,
        lyrebird: File,
        socksPort: Int,
        bridges: List<String>
    ): String = buildString {
        appendLine("DataDirectory ${safePath(data)}")
        appendLine("GeoIPFile ${safePath(geoIp)}")
        appendLine("Log notice stdout")
        appendLine("SocksPort $SOCKS_HOST:$socksPort PreferSOCKSNoAuth")
        appendLine("__OwningControllerProcess ${AndroidProcess.myPid()}")
        appendLine("ClientOnly 1")
        appendLine("AvoidDiskWrites 1")
        appendLine("DormantCanceledByStartup 1")
        appendLine("ConnectionPadding auto")
        appendLine("UseBridges 1")
        appendLine("ClientTransportPlugin obfs4 exec ${safePath(lyrebird)}")
        bridges.forEach { appendLine("Bridge $it") }
    }

    private fun safePath(file: File): String {
        val path = file.absolutePath
        // Allow common Android native library path segments like arm64-v8a, armeabi-v7a
        require(path.matches(Regex("/[A-Za-z0-9/._~\\-]+"))) { "Tor file path contains unsupported characters" }
        return path
    }

    private fun throwableText(t: Throwable): String {
        val messages = generateSequence(t) { it.cause }
            .mapNotNull { it.message?.takeIf(String::isNotBlank) }
            .distinct()
            .take(3)
            .toList()
        return messages.joinToString(" ← ").ifBlank { t.javaClass.simpleName }
    }

    private fun stopInternal() {
        val process = torProcess
        torProcess = null
        if (process != null) {
            runCatching { process.destroy() }
            val stopped = runCatching { process.waitFor(2, TimeUnit.SECONDS) }.getOrDefault(true)
            if (!stopped && process.isAlive) {
                runCatching { process.destroyForcibly() }
                runCatching { process.waitFor(1, TimeUnit.SECONDS) }
            }
        }
        outputThread?.let { runCatching { it.join(300) } }
        outputThread = null
        bootstrappedPercent = 0
    }
}
