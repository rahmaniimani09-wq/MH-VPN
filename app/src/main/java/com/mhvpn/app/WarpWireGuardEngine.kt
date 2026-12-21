package com.mhvpn.app

import android.content.Context
import android.util.Log
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * موتور WARP با پروتکل WireGuard و امکان استفاده از IP تمیز انتخاب‌شده.
 * دستگاه یک بار در API کلودفلر ثبت می‌شود و پروفایل در حافظهٔ خصوصی برنامه می‌ماند.
 */
object WarpWireGuardEngine {

    const val MODE = 9

    private const val TAG = "MH-WarpWG"
    private const val PREFS = "mh_vpn_warp_wg_v1"
    private const val KEY_PRIVATE = "private_key"
    private const val KEY_PUBLIC = "peer_public"
    private const val KEY_CLIENT_V4 = "client_v4"
    private const val KEY_CLIENT_V6 = "client_v6"
    private const val KEY_ENDPOINT = "endpoint"
    private const val KEY_ENDPOINT_PORT = "endpoint_port"
    private const val KEY_RESERVED = "peer_reserved"
    private const val KEY_CLEAN_IP = "clean_ip"
    private const val KEY_CLEAN_IP_CANDIDATES = "clean_ip_candidates"

    private const val API_URL = "https://api.cloudflareclient.com/v0a2158/reg"
    private const val DEFAULT_ENDPOINT = "engage.cloudflareclient.com"
    private const val DEFAULT_PORT = 2408
    const val MTU = 1280
    private const val DNS = "1.1.1.1"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun client() = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun clientHeaders(): Map<String, String> = mapOf(
        "User-Agent" to "okhttp/3.12.1",
        "CF-Client-Version" to "a-6.30-2158",
        "Content-Type" to "application/json"
    )

    fun isRegistered(context: Context): Boolean =
        prefs(context).getString(KEY_PRIVATE, "").orEmpty().isNotBlank() &&
            prefs(context).getString(KEY_CLIENT_V4, "").orEmpty().isNotBlank()

    /** IP تمیز انتخاب‌شده؛ اسکن TCP/TLS امتیاز می‌دهد و خود اتصال WireGuard هم جداگانه آزموده می‌شود. */
    fun cleanIp(context: Context): String? =
        prefs(context).getString(KEY_CLEAN_IP, "")?.takeIf(::isIpv4)

    fun cleanIpCandidates(context: Context): List<String> {
        val p = prefs(context)
        val selected = cleanIp(context)
        val candidates = p.getString(KEY_CLEAN_IP_CANDIDATES, "").orEmpty()
            .split(',').map { it.trim() }.filter(::isIpv4)
        return (listOfNotNull(selected) + candidates).distinct().take(3)
    }

    fun setCleanIpCandidates(context: Context, ips: List<String>) {
        val candidates = ips.map(String::trim).filter(::isIpv4).distinct().take(10)
        val selected = candidates.firstOrNull()
        prefs(context).edit().apply {
            putString(KEY_CLEAN_IP_CANDIDATES, candidates.joinToString(","))
            if (selected == null) remove(KEY_CLEAN_IP) else putString(KEY_CLEAN_IP, selected)
        }.apply()
    }

    fun setCleanIp(context: Context, ip: String): Boolean {
        val normalized = ip.trim()
        if (!isIpv4(normalized)) return false
        val candidates = prefs(context).getString(KEY_CLEAN_IP_CANDIDATES, "").orEmpty()
            .split(',').map { it.trim() }.filter(::isIpv4)
        prefs(context).edit()
            .putString(KEY_CLEAN_IP, normalized)
            .putString(KEY_CLEAN_IP_CANDIDATES, (listOf(normalized) + candidates).distinct().take(10).joinToString(","))
            .apply()
        return true
    }

    fun clearCleanIp(context: Context) {
        prefs(context).edit().remove(KEY_CLEAN_IP).remove(KEY_CLEAN_IP_CANDIDATES).apply()
    }

    fun endpoint(context: Context): String =
        prefs(context).getString(KEY_ENDPOINT, DEFAULT_ENDPOINT).orEmpty().ifBlank { DEFAULT_ENDPOINT }

    fun endpointPort(context: Context): Int =
        prefs(context).getInt(KEY_ENDPOINT_PORT, DEFAULT_PORT).takeIf { it in 1..65535 } ?: DEFAULT_PORT

    /** Cloudflare's documented WireGuard fallback ports after the registered endpoint port. */
    fun endpointPorts(context: Context): List<Int> =
        (listOf(endpointPort(context)) + listOf(500, 1701, 4500)).distinct()

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
    }

    /** ثبت دستگاه در API کلودفلر؛ کلید خصوصی فقط محلی ذخیره می‌شود. */
    fun register(context: Context, onLog: (String) -> Unit): Boolean {
        onLog("🔐 ساخت کلید دستگاه WARP...")
        val (privateKey, publicKey) = X25519Keys.generate()
        val payload = JSONObject().apply {
            put("key", X25519Keys.encodeBase64(publicKey))
            put("install_id", "")
            put("fcm_token", "")
            put("tos", java.time.Instant.now().toString())
            put("model", android.os.Build.MODEL ?: "Android")
            put("type", "Android")
            put("locale", "en_US")
        }.toString()
        val request = Request.Builder()
            .url(API_URL)
            .post(payload.toRequestBody("application/json".toMediaType()))
            .apply { clientHeaders().forEach { (key, value) -> header(key, value) } }
            .build()

        return try {
            client().newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    onLog("✕ ثبت WARP ناموفق بود (HTTP ${response.code})")
                    Log.w(TAG, "registration failed: HTTP ${response.code}")
                    return false
                }

                val config = JSONObject(body).getJSONObject("config")
                val peer = config.getJSONArray("peers").getJSONObject(0)
                val peerPublic = peer.getString("public_key")
                val addresses = config.getJSONObject("interface").getJSONObject("addresses")
                val v4 = withCidr(addresses.optString("v4", ""), 32)
                val v6 = withCidr(addresses.optString("v6", ""), 128)
                if (v4.isBlank()) {
                    onLog("✕ پاسخ ثبت WARP آدرس IPv4 معتبری نداشت.")
                    return false
                }
                val (endpointHost, endpointPort) = parseEndpoint(peer.opt("endpoint"))
                val reserved = peer.optJSONArray("reserved")?.toString().orEmpty()

                prefs(context).edit()
                    .putString(KEY_PRIVATE, X25519Keys.privateKeyForWireGuard(privateKey))
                    .putString(KEY_PUBLIC, peerPublic)
                    .putString(KEY_CLIENT_V4, v4)
                    .putString(KEY_CLIENT_V6, v6)
                    .putString(KEY_ENDPOINT, endpointHost)
                    .putInt(KEY_ENDPOINT_PORT, endpointPort)
                    .putString(KEY_RESERVED, reserved)
                    .apply()

                onLog("✓ دستگاه WARP ثبت شد ($v4)")
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "registration error", e)
            onLog("✕ خطای ثبت WARP: ${e.message ?: "ارتباط برقرار نشد"}")
            false
        }
    }

    /** sing-box 1.11+ WireGuard endpoint config; null means use Cloudflare's registered hostname. */
    fun buildConfig(
        context: Context,
        socksPort: Int,
        endpointOverride: String? = null,
        endpointPortOverride: Int? = null
    ): String? {
        val p = prefs(context)
        val privateKey = p.getString(KEY_PRIVATE, "").orEmpty()
        val peerPublic = p.getString(KEY_PUBLIC, "").orEmpty()
        val v4 = p.getString(KEY_CLIENT_V4, "").orEmpty()
        val v6 = p.getString(KEY_CLIENT_V6, "").orEmpty()
        if (privateKey.isBlank() || peerPublic.isBlank() || v4.isBlank()) return null

        val server = endpointOverride?.takeIf(::isIpv4) ?: endpoint(context)
        val addresses = JSONArray().put(v4).apply { if (v6.isNotBlank()) put(v6) }
        val port = endpointPortOverride?.takeIf { it in 1..65535 } ?: endpointPort(context)
        val endpoint = wireGuardEndpoint(
            tag = "warp-wg",
            server = server,
            port = port,
            addresses = addresses,
            privateKey = privateKey,
            peerPublic = peerPublic,
            reserved = p.getString(KEY_RESERVED, "").orEmpty()
        )

        return JSONObject().apply {
            put("log", JSONObject().put("level", "warn").put("timestamp", false))
            put("inbounds", JSONArray().put(JSONObject().apply {
                put("type", "socks")
                put("listen", "127.0.0.1")
                put("listen_port", socksPort)
            }))
            put("endpoints", JSONArray().put(endpoint))
            put("route", JSONObject().put("final", "warp-wg"))
        }.toString()
    }

    /** Runs real data-plane probes against several clean IPs in one sing-box process. */
    fun buildProbeConfig(context: Context, socksPorts: List<Int>, endpointOverrides: List<String?>): String? {
        if (socksPorts.size < 2 || socksPorts.size != endpointOverrides.size || socksPorts.size > 4) return null
        if (socksPorts.any { it !in 1..65535 } || endpointOverrides.any { it != null && !isIpv4(it) }) return null

        val p = prefs(context)
        val privateKey = p.getString(KEY_PRIVATE, "").orEmpty()
        val peerPublic = p.getString(KEY_PUBLIC, "").orEmpty()
        val v4 = p.getString(KEY_CLIENT_V4, "").orEmpty()
        val v6 = p.getString(KEY_CLIENT_V6, "").orEmpty()
        if (privateKey.isBlank() || peerPublic.isBlank() || v4.isBlank()) return null

        val addresses = JSONArray().put(v4).apply { if (v6.isNotBlank()) put(v6) }
        val reserved = p.getString(KEY_RESERVED, "").orEmpty()
        val port = p.getInt(KEY_ENDPOINT_PORT, DEFAULT_PORT).takeIf { it in 1..65535 } ?: DEFAULT_PORT
        val inbounds = JSONArray()
        val endpoints = JSONArray()
        val rules = JSONArray()
        endpointOverrides.forEachIndexed { index, endpointOverride ->
            val inboundTag = "warp-probe-in-$index"
            val endpointTag = "warp-probe-out-$index"
            inbounds.put(JSONObject().apply {
                put("type", "socks")
                put("tag", inboundTag)
                put("listen", "127.0.0.1")
                put("listen_port", socksPorts[index])
            })
            endpoints.put(wireGuardEndpoint(
                tag = endpointTag,
                server = endpointOverride ?: endpoint(context),
                port = port,
                addresses = addresses,
                privateKey = privateKey,
                peerPublic = peerPublic,
                reserved = reserved
            ))
            rules.put(JSONObject().apply {
                put("inbound", JSONArray().put(inboundTag))
                put("outbound", endpointTag)
            })
        }
        return JSONObject().apply {
            put("log", JSONObject().put("level", "warn").put("timestamp", false))
            put("inbounds", inbounds)
            put("endpoints", endpoints)
            put("route", JSONObject().put("rules", rules).put("final", "warp-probe-out-0"))
        }.toString()
    }

    private fun wireGuardEndpoint(
        tag: String,
        server: String,
        port: Int,
        addresses: JSONArray,
        privateKey: String,
        peerPublic: String,
        reserved: String
    ): JSONObject {
        val peer = JSONObject().apply {
            put("address", server)
            put("port", port)
            put("public_key", peerPublic)
            put("allowed_ips", JSONArray().put("0.0.0.0/0").put("::/0"))
            put("persistent_keepalive_interval", 25)
            runCatching { JSONArray(reserved) }.getOrNull()?.let { put("reserved", it) }
        }
        return JSONObject().apply {
            put("type", "wireguard")
            put("tag", tag)
            put("system", false)
            put("mtu", MTU)
            put("address", JSONArray(addresses.toString()))
            put("private_key", privateKey)
            put("peers", JSONArray().put(peer))
        }
    }

    private fun parseEndpoint(value: Any?): Pair<String, Int> {
        if (value is JSONObject) {
            val host = value.optString("host", "").ifBlank { value.optString("v4", "") }
            val port = value.optInt("port", DEFAULT_PORT).takeIf { it in 1..65535 } ?: DEFAULT_PORT
            if (host.isNotBlank()) return host to port
        }
        if (value is String && value.isNotBlank()) {
            val raw = value.trim()
            val separator = raw.lastIndexOf(':')
            if (separator > 0 && raw.indexOf(':') == separator) {
                val port = raw.substring(separator + 1).toIntOrNull()?.takeIf { it in 1..65535 }
                if (port != null) return raw.substring(0, separator) to port
            }
            return raw to DEFAULT_PORT
        }
        return DEFAULT_ENDPOINT to DEFAULT_PORT
    }

    private fun withCidr(address: String, prefix: Int): String {
        val value = address.trim()
        if (value.isBlank()) return ""
        return if ('/' in value) value else "$value/$prefix"
    }

    private fun isIpv4(value: String): Boolean {
        val parts = value.split('.')
        return parts.size == 4 && parts.all { part ->
            part.isNotEmpty() && part.all { it in '0'..'9' } && part.toIntOrNull()?.let { it in 0..255 } == true
        }
    }
}
