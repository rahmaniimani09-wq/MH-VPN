package com.mhvpn.app

import android.content.Context
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Resolves profile hostnames once, prefers the last working address per network, then falls back to DNS. */
object WireGuardEndpointResolver {
    private const val PREFS = "mh_vpn_wireguard_endpoint_cache_v1"
    private val resolver = Executors.newFixedThreadPool(2) { task ->
        Thread(task, "mh-wg-endpoint-dns").apply { isDaemon = true }
    }

    fun candidates(context: Context, host: String, port: Int, networkKey: String): List<String> {
        val endpoint = host.trim().removePrefix("[").removeSuffix("]")
        if (isIpLiteral(endpoint)) return listOf(endpoint)

        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cacheKey = cacheKey(endpoint, port, networkKey)
        val cached = prefs.getString(cacheKey, null)?.takeIf(::isIpLiteral)
        val resolved = try {
            resolver.submit(Callable {
                InetAddress.getAllByName(endpoint)
                    .mapNotNull { address -> address.hostAddress?.substringBefore('%') }
                    .filter(::isIpLiteral)
                    .distinct()
                    .sortedBy { if (isIpv4(it)) 0 else 1 }
            }).get(2500L, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            emptyList()
        }

        return (listOfNotNull(cached) + resolved.take(3) + endpoint).distinct()
    }

    fun remember(context: Context, host: String, port: Int, networkKey: String, address: String) {
        if (!isIpLiteral(address)) return
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(cacheKey(host.trim().removePrefix("[").removeSuffix("]"), port, networkKey), address)
            .apply()
    }

    fun isIpLiteral(value: String): Boolean = isIpv4(value) || isIpv6(value)

    private fun cacheKey(host: String, port: Int, networkKey: String): String =
        "last_good_${networkKey}_${host.lowercase()}_$port"

    private fun isIpv4(value: String): Boolean {
        val parts = value.split('.')
        return parts.size == 4 && parts.all { part ->
            part.isNotEmpty() && part.all { it in '0'..'9' } && part.toIntOrNull()?.let { it in 0..255 } == true
        }
    }

    private fun isIpv6(value: String): Boolean = value.contains(':') && runCatching {
        InetAddress.getByName(value) !is Inet4Address
    }.getOrDefault(false)
}
