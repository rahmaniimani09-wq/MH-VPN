package com.mhvpn.app

import android.content.Context
import android.os.SystemClock
import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

object FirefoxVpnEngine {

    private const val TAG = "MH-FirefoxVPN"
    private const val PREFS_NAME = "mh_vpn_firefox_prefs"
    private const val KEY_EMAIL = "fxa_email"

    private const val DASHBOARD_HOST = "localhost"
    private const val DASHBOARD_PORT = 10820
    private const val DASHBOARD_BASE = "http://$DASHBOARD_HOST:$DASHBOARD_PORT"
    const val DEFAULT_SOCKS_PORT = 10810

    const val BROWSER_USER_AGENT = "Mozilla/5.0 (Android 14; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0"

    const val WEBCHANNEL_HOOK_JS = """
(function () {
  if (window.__armanHooked) return;
  window.__armanHooked = true;
  var send = function (o) { try { MhFxaBridge.postMessage(JSON.stringify(o)); } catch (e) {} };
  var onChannel = function (e) {
    var d = e.detail;
    if (typeof d === 'string') { try { d = JSON.parse(d); } catch (e) { return; } }
    if (d && d.message) send({ kind: 'webchannel', detail: d });
  };
  window.addEventListener('WebChannelMessageToChrome', onChannel);
  document.addEventListener('WebChannelMessageToChrome', onChannel);
  window.__armanReply = function (id, messageId, command, data) {
    var detail = { id: id, message: { messageId: messageId, command: command, data: data } };
    window.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: detail }));
    document.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: detail }));
  };
})();
"""

    data class CoreSignInState(
        val id: String,
        val step: String,
        val email: String,
        val message: String,
        val error: String,
        val errorCode: String,
        val captcha: String
    ) {
        private val s get() = step.lowercase()
        val isDone: Boolean get() = s == "done"
        val isFailed: Boolean get() = s == "failed" || s == "cancelled" || s == "canceled"
        val isFinished: Boolean get() = isDone || isFailed
        val needsCaptcha: Boolean get() = s.contains("captcha")
        val needsTotp: Boolean get() = s.contains("totp")
        val needsUnblock: Boolean get() = s.contains("unblock")
        val needsEmailCode: Boolean
            get() = s.contains("email_code") || s.contains("emailcode") ||
                (s.contains("code") && !needsUnblock && !needsTotp)
        val needsAnswer: Boolean get() = needsCaptcha || needsTotp || needsUnblock || needsEmailCode
    }

    @Volatile private var proc: Process? = null
    @Volatile private var stopping = false
    @Volatile private var cachedToken: String = ""
    @Volatile private var activeDaemonUpstreamPort: Int = -1
    @Volatile private var ownsWarp = false

    private val localHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val slowHttp: OkHttpClient by lazy {
        localHttp.newBuilder()
            .readTimeout(150, TimeUnit.SECONDS)
            .build()
    }

    val isAlive: Boolean
        get() = proc?.let { p -> runCatching { p.exitValue(); false }.getOrDefault(true) } ?: false

    fun binaryFile(context: Context): File =
        File(context.applicationInfo.nativeLibraryDir, "libarmanvpn.so")

    private fun workDir(context: Context): File =
        File(context.filesDir, "firefox_vpn").apply { mkdirs() }

    private fun tmpDir(context: Context): File =
        File(context.cacheDir, "firefox_vpn_tmp").apply { mkdirs() }

    // ── گواهی‌های ریشه برای هسته‌ی Go ─────────────────────────────────────────
    // هسته با GOOS=linux ساخته می‌شود و Go در این حالت پوشه‌ی گواهی‌های اندروید را
    // نمی‌خواند؛ نتیجه: x509: certificate signed by unknown authority.
    // همان روش هسته‌ی Arman: پوشه‌ی گواهی‌های اندروید با SSL_CERT_DIR و دو ریشه‌ی
    // GlobalSign R46/E46 (که اندرویدهای قدیمی ندارند) با SSL_CERT_FILE معرفی می‌شود.
    private const val APEX_CERTS = "/apex/com.android.conscrypt/cacerts"
    private const val SYSTEM_CERTS = "/system/etc/security/cacerts"
    private const val USER_CERTS = "/data/misc/keychain/certs-added"

    private const val EXTRA_ROOTS_PEM = """-----BEGIN CERTIFICATE-----
MIIFWjCCA0KgAwIBAgISEdK7udcjGJ5AXwqdLdDfJWfRMA0GCSqGSIb3DQEBDAUAMEYxCzAJBgNV
BAYTAkJFMRkwFwYDVQQKExBHbG9iYWxTaWduIG52LXNhMRwwGgYDVQQDExNHbG9iYWxTaWduIFJv
b3QgUjQ2MB4XDTE5MDMyMDAwMDAwMFoXDTQ2MDMyMDAwMDAwMFowRjELMAkGA1UEBhMCQkUxGTAX
BgNVBAoTEEdsb2JhbFNpZ24gbnYtc2ExHDAaBgNVBAMTE0dsb2JhbFNpZ24gUm9vdCBSNDYwggIi
MA0GCSqGSIb3DQEBAQUAA4ICDwAwggIKAoICAQCsrHQy6LNl5brtQyYdpokNRbopiLKkHWPd08Es
CVeJOaFV6Wc0dwxu5FUdUiXSE2te4R2pt32JMl8Nnp8semNgQB+msLZ4j5lUlghYruQGvGIFAha/
r6gjA7aUD7xubMLL1aa7DOn2wQL7Id5m3RerdELv8HQvJfTqa1VbkNud316HCkD7rRlr+/fKYIje
2sGP1q7Vf9Q8g+7XFkyDRTNrJ9CG0Bwta/OrffGFqfUo0q3v84RLHIf8E6M6cqJaESvWJ3En7YEt
bWaBkoe0G1h6zD8K+kZPTXhc+CtI4wSEy132tGqzZfxCnlEmIyDLPRT5ge1lFgBPGmSXZgjPjHvj
K8Cd+RTyG/FWaha/LIWFzXg4mutCagI0GIMXTpRW+LaCtfOW3T3zvn8gdz57GSNrLNRyc0NXfeD4
12lPFzYE+cCQYDdF3uYM2HSNrpyibXRdQr4G9dlkbgIQrImwTDsHTUB+JMWKmIJ5jqSngiCNI/on
ccnfxkF0oE32kRbcRoxfKWMxWXEM2G/CtjJ9++ZdU6Z+Ffy7dXxd7Pj2Fxzsx2sZy/N78CsHpdls
eVR2bJ0cpm4O6XkMqCNqo98bMDGfsVR7/mrLZqrcZdCinkqaByFrgY/bxFn63iLABJzjqls2k+g9
vXqhnQt2sQvHnf3PmKgGwvgqo6GDoLclcqUC4wIDAQABo0IwQDAOBgNVHQ8BAf8EBAMCAYYwDwYD
VR0TAQH/BAUwAwEB/zAdBgNVHQ4EFgQUA1yrc4GHqMywptWU4jaWSf8FmSwwDQYJKoZIhvcNAQEM
BQADggIBAHx47PYCLLtbfpIrXTncvtgdokIzTfnvpCo7RGkerNlFo048p9gkUbJUHJNOxO97k4Vg
JuoJSOD1u8fpaNK7ajFxzHmuEajwmf3lH7wvqMxX63bEIaZHU1VNaL8FpO7XJqti2kM3S+LGteWy
gxk6x9PbTZ4IevPuzz5i+6zoYMzRx6Fcg0XERczzF2sUyQQCPtIkpnnpHs6i58FZFZ8d4kuaPp92
CC1r2LpXFNqD6v6MVenQTqnMdzGxRBF6XLE+0xRFFRhiJBPSy03OXIPBNvIQtQ6IbbjhVp+J3pZm
OUdkLG5NrmJ7v2B0GbhWrJKsFjLtrWhV/pi60zTe9Mlhww6G9kuEYO4Ne7UyWHmRVSyBQ7N0H3qq
JZ4d16GLuc1CLgSkZoNNiTW2bKg2SnkheCLQQrzRQDGQob4Ez8pn7fXwgNNgyYMqIgXQBztSvwye
qiv5u+YfjyW6hY0XHgL+XVAEV8/+LbzvXMAaq7afJMbfc2hIkCwU9D9SGuTSyxTDYWnP4vkYxboz
nxSjBF25cfe1lNj2M8FawTSLfJvdkzrnE6JwYZ+vj+vYxXX4M2bUdGc6N3ec592kD3ZDZopD8p/7
DEJ4Y9HiD2971KE9dJeFt0g5QdYg/NA6s/rob8SKunE3vouXsXgxT7PntgMTzlSdriVZzH81Xwj3
QEUxeCp6
-----END CERTIFICATE-----
-----BEGIN CERTIFICATE-----
MIICCzCCAZGgAwIBAgISEdK7ujNu1LzmJGjFDYQdmOhDMAoGCCqGSM49BAMDMEYxCzAJBgNVBAYT
AkJFMRkwFwYDVQQKExBHbG9iYWxTaWduIG52LXNhMRwwGgYDVQQDExNHbG9iYWxTaWduIFJvb3Qg
RTQ2MB4XDTE5MDMyMDAwMDAwMFoXDTQ2MDMyMDAwMDAwMFowRjELMAkGA1UEBhMCQkUxGTAXBgNV
BAoTEEdsb2JhbFNpZ24gbnYtc2ExHDAaBgNVBAMTE0dsb2JhbFNpZ24gUm9vdCBFNDYwdjAQBgcq
hkjOPQIBBgUrgQQAIgNiAAScDrHPt+ieUnd1NPqlRqetMhkytAepJ8qUuwzSChDH2omwlwxwEwkB
jtjqR+q+soArzfwoDdusvKSGN+1wCAB16pMLey5SnCNoIwZD7JIvU4Tb+0cUB+hflGddyXqBPCCj
QjBAMA4GA1UdDwEB/wQEAwIBhjAPBgNVHRMBAf8EBTADAQH/MB0GA1UdDgQWBBQxCpCPtsad0kRL
gLWi5h+xEk8blTAKBggqhkjOPQQDAwNoADBlAjEA31SQ7Zvvi5QCkxeCmb6zniz2C5GMn0oUsfZk
vLtoURMMA/cVi4RguYv/Uo7njLwcAjA8+RHUjE7AwWHCFUyqqx0LMV87HOIAl0Qx5v5zli/altP+
CAezNIm8BZ/3Hobui3A=
-----END CERTIFICATE-----
"""

    private fun applyAndroidRoots(env: MutableMap<String, String>, dir: File) {
        runCatching {
            val rootsFile = File(dir, "extra-roots.pem")
            rootsFile.writeText(EXTRA_ROOTS_PEM)
            val store = if (File(APEX_CERTS).exists()) APEX_CERTS else SYSTEM_CERTS
            env["SSL_CERT_DIR"] = "$store:$USER_CERTS"
            env["SSL_CERT_FILE"] = rootsFile.absolutePath
        }.onFailure { Log.e(TAG, "Failed to prepare CA roots: ${it.message}") }
    }

    fun normalizeEmail(email: String): String {
        val sb = StringBuilder()
        for (ch in email) {
            if (!Character.isWhitespace(ch) && Character.getType(ch) != Character.FORMAT.toInt()) {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun normalizeCode(code: String): String {
        val sb = StringBuilder()
        for (ch in code) {
            when {
                ch in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
                ch in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
                Character.isWhitespace(ch) || Character.getType(ch) == Character.FORMAT.toInt() -> {}
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun buildBrowserLoginUrl(email: String = ""): String {
        val base = "https://accounts.firefox.com/?context=fx_desktop_v3&service=sync&action=email"
        val clean = normalizeEmail(email)
        return if (clean.isNotBlank()) "$base&email=${URLEncoder.encode(clean, "UTF-8")}" else base
    }

    fun isLoggedIn(context: Context): Boolean {
        val accountsDir = File(workDir(context), "accounts")
        return accountsDir.listFiles()?.any { dir ->
            dir.isDirectory && (File(dir, "credentials.json").exists() || File(dir, "account.json").exists())
        } == true
    }

    fun getSavedEmail(context: Context): String {
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_EMAIL, "").orEmpty()
        if (saved.isNotBlank()) return saved
        val accountsDir = File(workDir(context), "accounts")
        accountsDir.listFiles()?.forEach { dir ->
            val f = File(dir, "account.json")
            if (f.exists()) {
                val em = runCatching { JSONObject(f.readText()).optString("email", "") }.getOrDefault("")
                if (em.isNotBlank()) {
                    saveEmail(context, em)
                    return em
                }
            }
        }
        return ""
    }

    private fun saveEmail(context: Context, email: String) {
        if (email.isBlank()) return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_EMAIL, email)
            .apply()
    }

    fun logout(context: Context) {
        stop()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        workDir(context).deleteRecursively()
    }

    private fun currentSignInUpstreamPort(): Int {
        return if (MhVpnService.currentState == MhVpnService.STATE_CONNECTED &&
            MhVpnService.activeEngineModePublic != 5 &&
            MhVpnService.activeSocksPort > 0
        ) {
            MhVpnService.activeSocksPort
        } else {
            -1
        }
    }

    private fun ensureConfigWithDashboard(dir: File, socksPort: Int, upstreamSocksPort: Int) {
        val safeListenPort = if (upstreamSocksPort == socksPort) socksPort + 2 else socksPort
        val cfgFile = File(dir, "config.json")
        val root = if (cfgFile.exists()) {
            runCatching { JSONObject(cfgFile.readText()) }.getOrElse { JSONObject() }
        } else {
            JSONObject()
        }
        root.put("version", 2)

        val proxy = root.optJSONObject("proxy") ?: JSONObject()
        proxy.put("listen", "127.0.0.1:$safeListenPort")
        if (!proxy.has("transport")) proxy.put("transport", "h2")
        if (!proxy.has("ip_version")) proxy.put("ip_version", "auto")
        if (!proxy.has("upstream_connections")) proxy.put("upstream_connections", 1)
        if (!proxy.has("max_connections")) proxy.put("max_connections", 256)
        if (!proxy.has("idle_sleep")) proxy.put("idle_sleep", "0s")
        root.put("proxy", proxy)

        val dash = root.optJSONObject("dashboard") ?: JSONObject()
        dash.put("enabled", true)
        dash.put("listen", "$DASHBOARD_HOST:$DASHBOARD_PORT")
        root.put("dashboard", dash)

        val network = root.optJSONObject("network") ?: JSONObject()
        network.put("hello_split", "auto")
        network.put("shared_relay_enabled", true)
        network.put("warp_enabled", true)
        if (upstreamSocksPort > 0) {
            network.put("upstream_proxy_enabled", true)
            network.put("upstream_proxy_type", "socks5")
            network.put("upstream_proxy", "127.0.0.1:$upstreamSocksPort")
        } else {
            network.put("upstream_proxy_enabled", false)
            network.put("upstream_proxy", "")
            network.put("upstream_proxy_type", "")
        }
        root.put("network", network)

        val dns = root.optJSONObject("dns") ?: JSONObject()
        dns.put("servers", JSONArray().apply {
            put("1.1.1.1:53")
            put("8.8.8.8:53")
            put("4.2.2.4:53")
            put("https://1.1.1.1/dns-query")
            put("https://8.8.8.8/dns-query")
        })
        dns.put("fallback_to_system", true)
        root.put("dns", dns)

        cfgFile.writeText(root.toString(2))
    }

    @Synchronized
    fun ensureDaemonRunning(
        context: Context,
        socksPort: Int = DEFAULT_SOCKS_PORT,
        upstreamSocksPort: Int = -1,
        onLog: (String) -> Unit = {}
    ): Boolean {
        val dir = workDir(context)
        if (isAlive && cachedToken.isNotBlank() && activeDaemonUpstreamPort == upstreamSocksPort) {
            val statusCheck = runCatching { apiJson("GET", "/api/status", null, cachedToken) }.getOrNull()
            if (statusCheck != null && statusCheck.first == 200) return true
        }

        stopCore()
        val bin = binaryFile(context)
        if (!bin.exists()) {
            Log.e(TAG, "libarmanvpn.so not found")
            onLog("✕ هسته Firefox VPN در این نسخه یافت نشد (${bin.absolutePath}).")
            return false
        }
        if (!bin.canExecute()) {
            onLog("✕ فایل هسته Firefox VPN قابلیت اجرا ندارد (${bin.absolutePath}).")
            return false
        }

        ensureConfigWithDashboard(dir, socksPort, upstreamSocksPort)
        val tokenFile = File(dir, "local-api.token")
        runCatching { if (tokenFile.exists()) tokenFile.delete() }

        return try {
            stopping = false
            val pb = ProcessBuilder(
                bin.absolutePath,
                "-app",
                "-data-dir", dir.absolutePath
            )
                .directory(dir)
                .redirectErrorStream(true)
            pb.environment().apply {
                put("TMPDIR", tmpDir(context).absolutePath)
                put("HOME", dir.absolutePath)
                put("NO_COLOR", "1")
                applyAndroidRoots(this, dir)
            }
            val process = pb.start()
            proc = process
            val lastDiagnostic = AtomicReference<String?>(null)
            val loggedErrors = AtomicInteger(0)

            Thread({
                runCatching {
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            if (line.isBlank()) return@forEach
                            Log.d(TAG, line.take(240))
                            if (line.contains("error", ignoreCase = true) ||
                                line.contains("failed", ignoreCase = true) ||
                                line.contains("fatal", ignoreCase = true)
                            ) {
                                val detail = line.take(180)
                                lastDiagnostic.set(detail)
                                if (loggedErrors.incrementAndGet() <= 5) onLog("⚠ هسته Firefox VPN: $detail")
                            }
                        }
                    }
                }
            }, "mh-firefox-core-log").apply { isDaemon = true }.start()

            val deadline = SystemClock.elapsedRealtime() + 12_000L
            while (SystemClock.elapsedRealtime() < deadline && !stopping && isAlive) {
                if (tokenFile.exists()) {
                    val tok = runCatching { tokenFile.readText().trim() }.getOrDefault("")
                    if (tok.isNotBlank()) {
                        val ping = runCatching { apiJson("GET", "/api/status", null, tok) }.getOrNull()
                        if (ping != null && ping.first == 200) {
                            cachedToken = tok
                            activeDaemonUpstreamPort = upstreamSocksPort
                            return true
                        }
                    }
                }
                try { Thread.sleep(150) } catch (_: InterruptedException) { return false }
            }
            val exitCode = runCatching { proc?.exitValue() }.getOrNull()
            val detail = lastDiagnostic.get()?.let { " • $it" }.orEmpty()
            if (exitCode != null) onLog("✕ هسته Firefox VPN هنگام راه‌اندازی خارج شد (کد $exitCode)$detail")
            else if (!stopping) onLog("✕ API محلی Firefox VPN در ۱۲ ثانیه آماده نشد$detail")
            false
        } catch (e: Exception) {
            val reason = e.message ?: e.javaClass.simpleName
            Log.e(TAG, "Failed to start arman-vpn-core: $reason")
            onLog("✕ خطا در اجرای هسته Firefox VPN: $reason")
            stopCore()
            false
        }
    }

    fun openSignInProxy(context: Context): String? {
        if (!ensureDaemonRunning(context, upstreamSocksPort = currentSignInUpstreamPort())) return null
        val (code, body) = runCatching {
            apiJson("POST", "/api/signin/browser/proxy", JSONObject().put("port", 0), cachedToken)
        }.getOrNull() ?: return null
        if (code != 200) return null
        return runCatching { JSONObject(body).optString("address", "") }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun closeSignInProxy(context: Context) {
        if (!isAlive || cachedToken.isBlank()) return
        runCatching { apiJson("DELETE", "/api/signin/browser/proxy", JSONObject(), cachedToken) }
    }

    fun startBrowserSignIn(context: Context, email: String, sessionToken: String): Result<CoreSignInState> {
        if (!ensureDaemonRunning(context, upstreamSocksPort = currentSignInUpstreamPort())) {
            return Result.failure(IllegalStateException("هسته Firefox VPN راه‌اندازی نشد."))
        }
        val payload = JSONObject().apply {
            put("email", normalizeEmail(email))
            put("session_token", sessionToken)
        }
        return runCatching {
            val (code, body) = apiJson("POST", "/api/signin/browser", payload, cachedToken)
            parseSignInResponse(code, body)
        }
    }

    fun startFormSignIn(context: Context, email: String, password: String): Result<CoreSignInState> {
        if (!ensureDaemonRunning(context, upstreamSocksPort = currentSignInUpstreamPort())) {
            return Result.failure(IllegalStateException("هسته Firefox VPN راه‌اندازی نشد."))
        }
        val payload = JSONObject().apply {
            put("email", normalizeEmail(email))
            put("password", password)
        }
        return runCatching {
            val (code, body) = apiJson("POST", "/api/signin", payload, cachedToken)
            parseSignInResponse(code, body)
        }
    }

    fun getSignInState(context: Context, id: String): Result<CoreSignInState> {
        if (!ensureDaemonRunning(context, upstreamSocksPort = activeDaemonUpstreamPort)) {
            return Result.failure(IllegalStateException("ارتباط با هسته قطع شد."))
        }
        return runCatching {
            val (code, body) = apiJson("GET", "/api/signin/${URLEncoder.encode(id, "UTF-8")}", null, cachedToken)
            parseSignInResponse(code, body)
        }
    }

    fun answerSignIn(context: Context, id: String, answer: String): Result<CoreSignInState> {
        if (!ensureDaemonRunning(context, upstreamSocksPort = activeDaemonUpstreamPort)) {
            return Result.failure(IllegalStateException("ارتباط با هسته قطع شد."))
        }
        val payload = JSONObject().put("value", answer)
        return runCatching {
            val (code, body) = apiJson("POST", "/api/signin/${URLEncoder.encode(id, "UTF-8")}", payload, cachedToken)
            parseSignInResponse(code, body)
        }
    }

    fun cancelSignIn(context: Context, id: String) {
        if (!isAlive || cachedToken.isBlank() || id.isBlank()) return
        runCatching { apiJson("DELETE", "/api/signin/${URLEncoder.encode(id, "UTF-8")}", JSONObject(), cachedToken) }
    }

    fun syncAccountFromCore(context: Context, fallbackEmail: String = ""): String {
        if (isAlive && cachedToken.isNotBlank()) {
            val resp = runCatching { apiJson("GET", "/api/accounts", null, cachedToken) }.getOrNull()
            if (resp != null && resp.first == 200) {
                val arr = runCatching { JSONObject(resp.second).optJSONArray("accounts") }.getOrNull()
                if (arr != null && arr.length() > 0) {
                    val em = arr.optJSONObject(0)?.optString("email", "").orEmpty()
                    if (em.isNotBlank()) {
                        saveEmail(context, em)
                        return em
                    }
                }
            }
        }
        if (fallbackEmail.isNotBlank()) {
            saveEmail(context, fallbackEmail)
            return fallbackEmail
        }
        return getSavedEmail(context)
    }

    private fun failureText(code: String): String = when (code) {
        "no_network" -> "اینترنت در دسترس نیست."
        "unreachable" -> "سرورهای موزیلا از این شبکه در دسترس نیستند."
        "upstream_proxy" -> "مسیر میانی (پروکسی بالادستی) جواب نداد."
        "warp" -> "WARP هنوز آماده نیست یا مقصد را رد کرد."
        "inside_vpn" -> "اینترنت شما از قبل پشت یک VPN است که فقط پورت‌های وب را باز می‌گذارد."
        "refused" -> "سرور موزیلا اتصال را رد کرد."
        "location_refused" -> "موزیلا اجازه‌ی استفاده از این لوکیشن را نداد."
        "sign_in" -> "نشست حساب منقضی شده؛ دوباره وارد حساب موزیلا شوید."
        "quota" -> "سهمیه‌ی حساب تمام شده است."
        "not_entitled" -> "این حساب به Firefox VPN دسترسی ندارد."
        "region" -> "Firefox VPN برای منطقه‌ی شما فعال نیست."
        "server" -> "سرور موزیلا خطا داد."
        "no_account" -> "حسابی در هسته ثبت نشده است."
        "test_site" -> "سایت تست جواب نداد."
        else -> "خطای نامشخص."
    }

    private fun statusHint(): String {
        val resp = runCatching { apiJson("GET", "/api/status", null, cachedToken) }.getOrNull() ?: return ""
        if (resp.first != 200) return ""
        val j = runCatching { JSONObject(resp.second) }.getOrNull() ?: return ""
        val proxy = j.optJSONObject("proxy")
        val state = j.optJSONObject("state")
        val parts = listOf(
            proxy?.optString("wake_error_code").orEmpty(),
            proxy?.optString("wake_error").orEmpty(),
            state?.optString("message").orEmpty()
        )
        return parts.filter { it.isNotBlank() }.joinToString(" | ").take(220)
    }

    // تست واقعی اتصال: هسته از طریق پروکسی موزیلا یک درخواست می‌فرستد.
    private fun runConnectionTest(): Pair<Boolean, String> {
        val resp = runCatching {
            apiJson("POST", "/api/test", JSONObject(), cachedToken, slow = true)
        }.getOrNull() ?: return Pair(false, "پاسخی از هسته نیامد.")
        val j = runCatching { JSONObject(resp.second) }.getOrNull()
        if (resp.first != 200 || j == null) {
            val err = j?.optString("error").orEmpty()
            return Pair(false, "تست اتصال شکست خورد (کد ${resp.first}) $err".trim())
        }
        if (j.optBoolean("ok", false)) return Pair(true, "")
        val errCode = j.optString("error_code", "")
        val raw = j.optString("error", "")
        val tail = if (raw.isNotBlank()) " [${raw.take(140)}]" else ""
        return Pair(false, failureText(errCode) + tail)
    }

    private fun tryConnect(
        context: Context,
        socksPort: Int,
        upstreamPort: Int,
        onLog: (String) -> Unit
    ): Boolean {
        if (!ensureDaemonRunning(context, socksPort = socksPort, upstreamSocksPort = upstreamPort, onLog = onLog)) {
            onLog("✕ هسته Firefox VPN اجرا نشد.")
            return false
        }

        runCatching {
            val (sc, sb) = apiJson("GET", "/api/settings", null, cachedToken)
            if (sc == 200) {
                val cfg = JSONObject(sb).optJSONObject("config")
                if (cfg != null) {
                    val proxy = cfg.optJSONObject("proxy") ?: JSONObject()
                    if (proxy.optString("listen") != "127.0.0.1:$socksPort") {
                        proxy.put("listen", "127.0.0.1:$socksPort")
                        cfg.put("proxy", proxy)
                        apiJson("PUT", "/api/settings", JSONObject().put("config", cfg), cachedToken)
                    }
                }
            }
        }

        val powerResp = runCatching {
            apiJson("POST", "/api/power", JSONObject().put("on", true), cachedToken)
        }.getOrNull()

        if (powerResp == null || powerResp.first !in 200..299) {
            val err = powerResp?.second?.let {
                runCatching { JSONObject(it).optString("error") }.getOrNull()
            }.orEmpty().ifBlank { "روشن کردن پروکسی فایرفاکس ناموفق بود." }
            onLog("✕ $err")
            return false
        }

        if (!awaitPortOpen(socksPort, 15_000L)) {
            onLog("✕ پورت Firefox VPN باز نشد؛ وضعیت حساب یا اینترنت را بررسی کنید.")
            return false
        }

        onLog("🔎 آزمایش اتصال واقعی به موزیلا (ممکن است تا یک دقیقه طول بکشد)...")
        val (ok, why) = runConnectionTest()
        if (ok) return true

        onLog("✕ $why")
        val hint = statusHint()
        if (hint.isNotBlank()) onLog("ℹ $hint")
        return false
    }

    @Synchronized
    fun start(
        context: Context,
        socksPort: Int = DEFAULT_SOCKS_PORT,
        onLog: (String) -> Unit
    ): Int {
        if (!isLoggedIn(context)) {
            onLog("⚠ ابتدا از بخش تنظیمات وارد حساب موزیلا (فایرفاکس) شوید.")
            return -1
        }
        onLog("🦊 راه‌اندازی هسته Firefox VPN روی پورت $socksPort...")

        // تلاش اول: مسیر مستقیم به موزیلا
        if (tryConnect(context, socksPort, -1, onLog)) {
            onLog("✓ Firefox VPN وصل شد و اتصال واقعی تأیید شد (پورت $socksPort)")
            return socksPort
        }

        // تلاش دوم: رد شدن از WARP (هسته Aether خود برنامه) به‌عنوان پروکسی بالادستی
        if (FreeOfficialCores.isAborted) {
            stop()
            return -1
        }
        if (!AetherEngine.binaryFile(context).exists()) {
            onLog("✕ هسته Aether برای مسیر جایگزین (WARP) در این بیلد نیست.")
            stop()
            return -1
        }
        onLog("🌐 مسیر مستقیم جواب نداد؛ تلاش از طریق WARP...")
        val warpPort = FreeOfficialCores.findFreeLocalPort()
        val aetherPort = AetherEngine.start(
            context = context,
            socksPort = warpPort,
            customDns = NetworkSmartAnalyzer.getCustomDns(context),
            onLog = onLog
        )
        if (aetherPort <= 0) {
            stop()
            return -1
        }
        ownsWarp = true

        if (tryConnect(context, socksPort, warpPort, onLog)) {
            onLog("✓ Firefox VPN از طریق WARP وصل شد و اتصال واقعی تأیید شد (پورت $socksPort)")
            return socksPort
        }

        stop()
        return -1
    }

    @Synchronized
    fun stop() {
        stopCore()
        if (ownsWarp) {
            ownsWarp = false
            AetherEngine.stop()
        }
    }

    @Synchronized
    private fun stopCore() {
        if (isAlive && cachedToken.isNotBlank()) {
            runCatching { apiJson("POST", "/api/power", JSONObject().put("on", false), cachedToken) }
            runCatching { apiJson("POST", "/api/app/exit", JSONObject(), cachedToken) }
        }
        val p = proc ?: return
        stopping = true
        proc = null
        cachedToken = ""
        activeDaemonUpstreamPort = -1
        runCatching {
            p.destroy()
            if (!p.waitFor(800, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
                p.waitFor(400, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun parseSignInResponse(httpCode: Int, body: String): CoreSignInState {
        val j = runCatching { JSONObject(body) }.getOrNull()
        if (httpCode >= 400 || j == null) {
            val err = j?.optString("error").orEmpty().ifBlank { "خطای هسته (کد $httpCode)" }
            throw IllegalStateException(err)
        }
        return CoreSignInState(
            id = j.optString("id", ""),
            step = j.optString("step", "working"),
            email = j.optString("email", ""),
            message = j.optString("message", ""),
            error = j.optString("error", ""),
            errorCode = j.optString("error_code", ""),
            captcha = j.optString("captcha", "")
        )
    }

    private fun apiJson(
        method: String,
        path: String,
        body: JSONObject?,
        token: String,
        slow: Boolean = false
    ): Pair<Int, String> {
        val url = "$DASHBOARD_BASE$path"
        val builder = Request.Builder()
            .url(url)
            .header("X-Local-Token", token)
            .header("Accept", "application/json")

        val jsonMedia = "application/json; charset=utf-8".toMediaType()
        when (method.uppercase()) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete((body ?: JSONObject()).toString().toRequestBody(jsonMedia))
            "PUT" -> builder.put((body ?: JSONObject()).toString().toRequestBody(jsonMedia))
            else -> builder.post((body ?: JSONObject()).toString().toRequestBody(jsonMedia))
        }

        val client = if (slow) slowHttp else localHttp
        client.newCall(builder.build()).execute().use { resp ->
            return resp.code to resp.body?.string().orEmpty()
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
                try { Thread.sleep(180) } catch (_: InterruptedException) { return false }
            }
        }
        return false
    }
}
