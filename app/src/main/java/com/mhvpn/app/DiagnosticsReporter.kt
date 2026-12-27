package com.mhvpn.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.content.SharedPreferences
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Opt-in diagnostics with a small, short-lived, strictly allowlisted offline queue. */
object DiagnosticsReporter {
    private const val PREFS = "mh_vpn_diagnostics"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_QUEUE = "queued_events_v1"
    private const val COLLECT_URL = "https://mh-vpn-diagnostics-xuzn--preview.freemilk.app/api/collect"
    private const val MAX_QUEUED_EVENTS = 50
    private const val MAX_QUEUE_AGE_MS = 24L * 60L * 60L * 1000L
    private const val RETRY_DELAY_MINUTES = 5L
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val httpClient = OkHttpClient.Builder()
        .callTimeout(10, TimeUnit.SECONDS)
        .build()
    private val worker = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "mh-vpn-diagnostics").apply { isDaemon = true }
    }
    private val retryScheduled = AtomicBoolean(false)
    private val lock = Any()

    @Volatile private var applicationContext: Context? = null
    private var activeCall: okhttp3.Call? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private data class QueuedEvent(
        val queuedAt: Long,
        val payload: JSONObject
    )

    fun initialize(context: Context) {
        val app = context.applicationContext
        applicationContext = app
        if (isEnabled(app)) {
            registerNetworkCallback(app)
            flush(app)
        }
    }

    fun isEnabled(context: Context): Boolean = preferences(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        val callToCancel = synchronized(lock) {
            val prefs = preferences(app)
            val wasEnabled = prefs.getBoolean(KEY_ENABLED, false)
            prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
            if (!enabled && wasEnabled) {
                // A previous opt-out always clears queued data; no old events are revived.
                prefs.edit().remove(KEY_QUEUE).apply()
            }
            val call = if (enabled) null else activeCall.also { activeCall = null }
            if (!enabled) prefs.edit().remove(KEY_QUEUE).commit()
            call
        }

        if (enabled) {
            registerNetworkCallback(app)
            flush(app)
        } else {
            callToCancel?.cancel()
            unregisterNetworkCallback(app)
        }
    }

    fun recordConnectionSuccess(context: Context, engineMode: Int, durationMs: Long) {
        enqueue(
            context,
            JSONObject()
                .put("event_type", "diagnostic")
                .put("app_version", BuildConfig.VERSION_NAME)
                .put("engine", engineKey(engineMode))
                .put("result", "success")
                .put("duration_ms", durationMs.coerceIn(0L, 86_400_000L))
        )
    }

    fun recordConnectionFailure(context: Context, engineMode: Int, errorCode: String, durationMs: Long) {
        val safeErrorCode = errorCode.takeIf { it in ERROR_CODES } ?: "UNKNOWN"
        enqueue(
            context,
            JSONObject()
                .put("event_type", "connection_failure")
                .put("app_version", BuildConfig.VERSION_NAME)
                .put("engine", engineKey(engineMode))
                .put("result", "failure")
                .put("error_code", safeErrorCode)
                .put("duration_ms", durationMs.coerceIn(0L, 86_400_000L))
        )
    }

    fun recordCrash(context: Context) {
        val engineMode = runCatching { NetworkSmartAnalyzer.getSavedEngineMode(context) }.getOrDefault(-1)
        enqueue(
            context,
            JSONObject()
                .put("event_type", "crash")
                .put("app_version", BuildConfig.VERSION_NAME)
                .put("engine", engineKey(engineMode))
                .put("result", "failure")
                .put("error_code", "UNHANDLED_EXCEPTION"),
            persistImmediately = true
        )
    }

    private fun enqueue(context: Context, payload: JSONObject, persistImmediately: Boolean = false) {
        val app = context.applicationContext
        synchronized(lock) {
            val prefs = preferences(app)
            if (!prefs.getBoolean(KEY_ENABLED, false)) return

            val now = System.currentTimeMillis()
            val queue = readQueue(prefs)
                .filter { now - it.optLong("queued_at", 0L) in 0..MAX_QUEUE_AGE_MS }
                .takeLast(MAX_QUEUED_EVENTS - 1)
                .toMutableList()
            queue += JSONObject()
                .put("queued_at", now)
                .put("event", payload)
            writeQueue(prefs, queue, persistImmediately)
        }
        flush(app)
    }

    private fun flush(context: Context) {
        if (!isEnabled(context)) return
        runCatching { worker.execute { drain(context.applicationContext) } }
    }

    private fun drain(context: Context) {
        while (true) {
            val queued = synchronized(lock) {
                val prefs = preferences(context)
                if (!prefs.getBoolean(KEY_ENABLED, false)) return
                val now = System.currentTimeMillis()
                val existing = readQueue(prefs)
                val valid = existing
                    .filter { now - it.optLong("queued_at", 0L) in 0..MAX_QUEUE_AGE_MS }
                    .takeLast(MAX_QUEUED_EVENTS)
                if (valid.size != existing.size) writeQueue(prefs, valid, false)
                val envelope = valid.firstOrNull() ?: return
                val payload = envelope.optJSONObject("event") ?: return
                QueuedEvent(envelope.optLong("queued_at"), payload)
            }

            val body = queued.payload.toString().toRequestBody(jsonMediaType)
            val call = httpClient.newCall(
                Request.Builder()
                    .url(COLLECT_URL)
                    .post(body)
                    .header("Accept", "application/json")
                    .build()
            )
            synchronized(lock) {
                if (!preferences(context).getBoolean(KEY_ENABLED, false)) return
                activeCall = call
            }

            val status = try {
                call.execute().use { it.code }
            } catch (_: Throwable) {
                synchronized(lock) { if (activeCall === call) activeCall = null }
                scheduleRetry(context)
                return
            }
            synchronized(lock) { if (activeCall === call) activeCall = null }

            if (status !in 200..299) {
                scheduleRetry(context)
                return
            }
            removeQueuedEvent(context, queued)
        }
    }

    private fun removeQueuedEvent(context: Context, sent: QueuedEvent) {
        synchronized(lock) {
            val prefs = preferences(context)
            if (!prefs.getBoolean(KEY_ENABLED, false)) return
            val queue = readQueue(prefs)
            val index = queue.indexOfFirst {
                it.optLong("queued_at") == sent.queuedAt &&
                    it.optJSONObject("event")?.toString() == sent.payload.toString()
            }
            if (index >= 0) {
                queue.removeAt(index)
                writeQueue(prefs, queue, false)
            }
        }
    }

    private fun scheduleRetry(context: Context) {
        if (!isEnabled(context) || !retryScheduled.compareAndSet(false, true)) return
        runCatching {
            worker.schedule({
                retryScheduled.set(false)
                drain(context.applicationContext)
            }, RETRY_DELAY_MINUTES, TimeUnit.MINUTES)
        }.onFailure { retryScheduled.set(false) }
    }

    private fun registerNetworkCallback(context: Context) {
        synchronized(lock) {
            if (networkCallback != null) return
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    flush(context)
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) flush(context)
                }
            }
            runCatching {
                manager.registerDefaultNetworkCallback(callback)
                networkCallback = callback
            }
        }
    }

    private fun unregisterNetworkCallback(context: Context) {
        val callback = synchronized(lock) {
            networkCallback.also { networkCallback = null }
        } ?: return
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { manager.unregisterNetworkCallback(callback) }
    }

    private fun readQueue(prefs: SharedPreferences): MutableList<JSONObject> {
        val raw = prefs.getString(KEY_QUEUE, null) ?: return mutableListOf()
        val parsed = runCatching { JSONArray(raw) }.getOrNull() ?: return mutableListOf()
        return (0 until parsed.length())
            .mapNotNull { parsed.optJSONObject(it) }
            .filter { it.optJSONObject("event") != null && it.optLong("queued_at", 0L) > 0L }
            .toMutableList()
    }

    private fun writeQueue(prefs: SharedPreferences, queue: List<JSONObject>, immediately: Boolean) {
        val array = JSONArray().apply { queue.forEach { put(it) } }
        val editor = prefs.edit().putString(KEY_QUEUE, array.toString())
        if (immediately) editor.commit() else editor.apply()
    }

    private fun preferences(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun engineKey(mode: Int): String = when (mode) {
        0 -> "psiphon"
        1 -> "argo"
        2 -> "lantern"
        3 -> "dnstt"
        4 -> "warp"
        5 -> "firefox_vpn"
        6 -> "aether_warp"
        WireGuardProfile.MODE -> "wireguard"
        TunnelBearEngine.MODE -> "openvpn_tunnelbear"
        WarpWireGuardEngine.MODE -> "warp_wireguard"
        PublicWireGuardEngine.MODE -> "wireguard_public"
        else -> "unknown"
    }

    private val ERROR_CODES = setOf(
        "UNHANDLED_EXCEPTION", "VPN_START_FAILED", "CORE_EXITED", "CONNECTION_TIMEOUT",
        "DNS_FAILURE", "TUNNEL_NOT_READY", "AUTH_FAILED", "UNKNOWN"
    )
}
