package com.mhvpn.app

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * موتور OpenVPN برای حساب TunnelBear.
 *
 * حساب کاربر (ایمیل و رمز) همان چیزی است که سرور TunnelBear با `auth-user-pass`
 * بررسی می‌کند؛ بنابراین ورود به سایت لازم نیست و احراز هویت هنگام برقراری تونل
 * انجام می‌شود. هستهٔ `libtunnelbear.so` بسته‌های IP خام را روی یک سوکت محلی
 * با قالب «دو بایت طول + بسته» رد و بدل می‌کند و [MhVpnService] همان بسته‌ها را
 * مستقیم با رابط TUN اندروید جابه‌جا می‌کند.
 */
object TunnelBearEngine {

    const val MODE = 8

    private const val TAG = "MH-TunnelBear"
    private const val READY_PREFIX = "[ready]"
    private const val CA_ASSET = "tunnelbear-ca.crt"
    private const val DEFAULT_DNS = "8.8.8.8"

    /** کشورهایی که نام میزبان سرورشان بررسی شده است. */
    data class Country(val code: String, val label: String, val host: String)

    val COUNTRIES = listOf(
        Country("DE", "🇩🇪 آلمان", "de.lazerpenguin.com"),
        Country("NL", "🇳🇱 هلند", "nl.lazerpenguin.com"),
        Country("FR", "🇫🇷 فرانسه", "fr.lazerpenguin.com"),
        Country("GB", "🇬🇧 بریتانیا", "uk.lazerpenguin.com"),
        Country("US_E", "🇺🇸 آمریکا (شرق)", "us-east.lazerpenguin.com"),
        Country("US_W", "🇺🇸 آمریکا (غرب)", "us-west.lazerpenguin.com"),
        Country("CA", "🇨🇦 کانادا", "ca.lazerpenguin.com"),
        Country("SE", "🇸🇪 سوئد", "se.lazerpenguin.com"),
        Country("CH", "🇨🇭 سوئیس", "ch.lazerpenguin.com"),
        Country("ES", "🇪🇸 اسپانیا", "es.lazerpenguin.com"),
        Country("JP", "🇯🇵 ژاپن", "jp.lazerpenguin.com"),
        Country("SG", "🇸🇬 سنگاپور", "sg.lazerpenguin.com")
    )

    private const val PREFS = "mh_vpn_tunnelbear_v1"
    private const val KEY_EMAIL = "email"
    private const val KEY_PASSWORD = "password"
    private const val KEY_COUNTRY = "country"

    @Volatile private var proc: Process? = null
    @Volatile private var stopping = false

    val isAlive: Boolean
        get() = proc?.let { p -> runCatching { p.exitValue(); false }.getOrDefault(true) } ?: false

    fun binaryFile(context: Context): File =
        File(context.applicationInfo.nativeLibraryDir, "libtunnelbear.so")

    fun isAvailable(context: Context): Boolean = binaryFile(context).let { it.exists() && it.canExecute() }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getEmail(context: Context): String = prefs(context).getString(KEY_EMAIL, "").orEmpty()

    fun isLoggedIn(context: Context): Boolean =
        getEmail(context).isNotBlank() && prefs(context).getString(KEY_PASSWORD, "").orEmpty().isNotBlank()

    fun saveAccount(context: Context, email: String, password: String) {
        prefs(context).edit()
            .putString(KEY_EMAIL, email.trim())
            .putString(KEY_PASSWORD, password)
            .apply()
    }

    fun clearAccount(context: Context) {
        prefs(context).edit().remove(KEY_EMAIL).remove(KEY_PASSWORD).apply()
    }

    fun getCountry(context: Context): Country {
        val code = prefs(context).getString(KEY_COUNTRY, "DE").orEmpty()
        return COUNTRIES.firstOrNull { it.code == code } ?: COUNTRIES.first()
    }

    fun setCountry(context: Context, code: String) {
        if (COUNTRIES.any { it.code == code }) {
            prefs(context).edit().putString(KEY_COUNTRY, code).apply()
        }
    }

    /** دامنهٔ DNS اعلام‌شده از سوی سرور برای تونل. */
    val dns: String get() = DEFAULT_DNS

    private fun workDir(context: Context) = File(context.noBackupFilesDir, "tunnelbear").apply { mkdirs() }

    /**
     * فایل کانفیگ OpenVPN و فایل اعتبارنامه را می‌سازد.
     *
     * فایل اعتبارنامه فقط در حافظهٔ خصوصی برنامه نوشته می‌شود و پس از تأیید
     * احراز هویت توسط هسته حذف می‌شود.
     */
    private fun writeConfig(context: Context, port: Int, cipher: String): File {
        val dir = workDir(context)
        val ca = runCatching {
            context.assets.open(CA_ASSET).bufferedReader().use { it.readText() }.trim()
        }.getOrNull()
        require(!ca.isNullOrBlank()) { "گواهی CA تونل‌بیر در بستهٔ برنامه نیست." }

        val creds = File(dir, "credentials.txt")
        AtomicFile(creds).let { af ->
            val out = af.startWrite()
            try {
                out.write("${getEmail(context)}\n".toByteArray(Charsets.UTF_8))
                out.write(getSavedPassword(context).toByteArray(Charsets.UTF_8))
                out.write("\n".toByteArray(Charsets.UTF_8))
                af.finishWrite(out)
            } catch (e: Exception) {
                af.failWrite(out)
                throw e
            }
        }

        val country = getCountry(context)
        val config = File(dir, "tunnelbear.ovpn")
        config.writeText(
            buildString {
                appendLine("client")
                appendLine("dev tun0")
                appendLine("proto udp")
                appendLine("remote ${country.host} $port")
                appendLine("nobind")
                appendLine("persist-key")
                appendLine("persist-tun")
                appendLine("remote-cert-tls server")
                appendLine("reneg-sec 0")
                appendLine("auth-user-pass credentials.txt")
                appendLine("cipher $cipher")
                appendLine("auth SHA256")
                appendLine("verb 3")
                appendLine("<ca>")
                appendLine(ca)
                appendLine("</ca>")
            }
        )
        return config
    }

    private fun getSavedPassword(context: Context): String =
        prefs(context).getString(KEY_PASSWORD, "").orEmpty()

    /** آخرین خطای هسته برای نمایش در گزارش برنامه. */
    @Volatile var lastError: String = ""
        private set

    /**
     * هسته را بالا می‌آورد و منتظر آماده شدن سوکت محلی می‌ماند.
     * مقدار برگشتی شمارهٔ پورت سوکت است یا -۱ در خطا.
     */    @Synchronized
    fun start(context: Context, socksPort: Int, onLog: (String) -> Unit): Int {
        stop()
        val bin = binaryFile(context)
        if (!bin.exists()) {
            onLog("✕ هستهٔ OpenVPN (libtunnelbear.so) در این بیلد نیست.")
            return -1
        }
        if (!isLoggedIn(context)) {
            onLog("✕ ابتدا ایمیل و رمز حساب TunnelBear را وارد کنید.")
            return -1
        }

        val attempts = listOf(
            443 to "AES-256-GCM",
            7011 to "AES-256-GCM",
            443 to "AES-256-CBC",
            7011 to "AES-256-CBC"
        )
        return try {
            for ((port, cipher) in attempts) {
                if (FreeOfficialCores.isAborted) return -1
                stop()
                val dir = workDir(context)
                activeWorkDir = dir
                val config = writeConfig(context, port, cipher)
                stopping = false
                lastError = ""
                onLog("🔌 تلاش TunnelBear روی UDP/$port با $cipher...")
                val pb = ProcessBuilder(
                    bin.absolutePath,
                    "-config", config.absolutePath,
                    "-listen", "127.0.0.1:$socksPort",
                    "-timeout", "25"
                ).directory(dir).redirectErrorStream(true)
                pb.environment()["HOME"] = dir.absolutePath
                val p = pb.start()
                proc = p

                if (awaitReady(p, socksPort, onLog)) {
                    val credentials = File(dir, "credentials.txt")
                    if (credentials.exists() && !credentials.delete()) {
                        onLog("⚠ حذف فایل موقت اعتبارنامهٔ TunnelBear ناموفق بود.")
                    }
                    onLog("✓ تونل TunnelBear آماده شد (${getCountry(context).label} • UDP/$port • $cipher)")
                    return socksPort
                }
                stop()
            }
            onLog("✕ اتصال TunnelBear روی پورت‌های 443 و 7011 با رمزنگاری‌های سازگار ناموفق بود.")
            -1
        } catch (e: Throwable) {
            Log.e(TAG, "start failed: ${e.message}")
            onLog("✕ خطای TunnelBear: ${e.message}")
            stop()
            -1
        }
    }

    /** خروجی هسته را پیوسته تخلیه می‌کند تا خطای پل بعد از آماده‌شدن هم ثبت شود. */
    @Suppress("UNUSED_PARAMETER")
    private fun awaitReady(p: Process, port: Int, onLog: (String) -> Unit): Boolean {
        val ready = AtomicBoolean(false)
        val result = AtomicReference<Boolean?>(null)
        val completed = CountDownLatch(1)
        Thread({
            try {
                p.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        val trimmed = line.trim()
                        when {
                            trimmed.startsWith(READY_PREFIX) -> {
                                if (ready.compareAndSet(false, true)) {
                                    result.set(true)
                                    completed.countDown()
                                }
                            }
                            trimmed.startsWith("[error]") -> {
                                val message = trimmed.removePrefix("[error]").trim()
                                lastError = message
                                onLog("✕ $message")
                                if (result.compareAndSet(null, false)) completed.countDown()
                            }
                            trimmed.startsWith("[status]") ->
                                onLog("⏳ ${trimmed.removePrefix("[status]").trim()}")
                        }
                    }
                }
            } catch (e: Throwable) {
                if (!ready.get() && result.compareAndSet(null, false)) {
                    val message = "خواندن گزارش هسته ناموفق بود: ${e.message ?: e.javaClass.simpleName}"
                    lastError = message
                    onLog("✕ $message")
                    completed.countDown()
                }
            } finally {
                if (!ready.get() && result.get() == null) {
                    val exitCode = runCatching { p.exitValue() }.getOrNull()
                    val message = if (exitCode != null) {
                        "هستهٔ TunnelBear پیش از آماده‌شدن متوقف شد (کد $exitCode)."
                    } else {
                        "هستهٔ TunnelBear پیش از آماده‌شدن متوقف شد."
                    }
                    lastError = message
                    onLog("✕ $message")
                    result.compareAndSet(null, false)
                    completed.countDown()
                } else if (ready.get() && !stopping && proc === p) {
                    val exitCode = runCatching { p.exitValue() }.getOrNull()
                    if (exitCode != null) {
                        val message = "هستهٔ TunnelBear پس از آماده‌شدن متوقف شد (کد $exitCode)."
                        lastError = message
                        onLog("✕ $message")
                    }
                }
            }
        }, "mh-tunnelbear-output").apply {
            isDaemon = true
            start()
        }

        val signalled = try {
            completed.await(28, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!signalled) {
            val message = "مهلت انتظار برای آماده‌شدن هستهٔ TunnelBear تمام شد."
            lastError = message
            onLog("✕ $message")
            result.set(false)
            return false
        }
        if (result.get() != true) return false
        if (!p.isAlive) {
            val message = "هستهٔ TunnelBear بلافاصله پس از آماده‌شدن متوقف شد."
            lastError = message
            onLog("✕ $message")
            return false
        }
        return true
    }

    @Volatile private var activeWorkDir: File? = null

    @Synchronized
    fun stop() {
        stopping = true
        activeWorkDir?.let { dir ->
            // فایل اعتبارنامه پس از پایان کار هسته پاک می‌شود.
            runCatching { File(dir, "credentials.txt").delete() }
            activeWorkDir = null
        }
        val p = proc ?: return
        proc = null
        runCatching {
            p.destroy()
            if (!p.waitFor(800, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
                p.waitFor(400, TimeUnit.MILLISECONDS)
            }
        }
    }

    /** سوکت محلی برای انتقال بسته‌ها. */
    fun connectBridge(port: Int, timeoutMs: Int = 4000): Socket {
        return Socket().apply {
            tcpNoDelay = true
            connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
        }
    }
}
