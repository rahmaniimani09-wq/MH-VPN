package com.mhvpn.app

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.InputStream
import java.net.Inet6Address
import java.net.InetAddress
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** پروفایل تک‌همتای تمام‌مسیر sing-box؛ پیکربندی‌های شخصی و سرورهای عمومی جدا نگه داشته می‌شوند. */
object WireGuardProfile {
    const val MODE = 7
    const val PUBLIC_MODE = 10
    private const val MAX_BYTES = 16 * 1024
    private const val DEFAULT_DNS = "1.1.1.1"

    class Profile internal constructor(
        private val address: String,
        private val privateKey: String,
        private val peerKey: String,
        private val sharedKey: String?,
        val endpoint: String,
        val endpointPort: Int,
        val dns: String,
        val mtu: Int
    ) {
        fun buildConfig(socksPort: Int, endpointOverride: String? = null): String = JSONObject().apply {
            put("log", JSONObject().put("level", "warn").put("timestamp", false))
            put("dns", JSONObject().apply {
                put("servers", JSONArray().put(JSONObject().apply {
                    put("tag", "tunnel-dns")
                    put("address", dns)
                    put("detour", "private-wg")
                }))
                put("strategy", "ipv4_only")
            })
            put("inbounds", JSONArray().put(JSONObject().apply {
                put("type", "socks")
                put("listen", "127.0.0.1")
                put("listen_port", socksPort)
            }))
            put("outbounds", JSONArray().put(JSONObject().apply {
                put("type", "wireguard")
                put("tag", "private-wg")
                put("server", endpointOverride?.takeIf { WireGuardProfile.isIpLiteral(it) } ?: endpoint)
                put("server_port", endpointPort)
                put("system_interface", false)
                put("local_address", localAddresses())
                put("private_key", privateKey)
                put("peer_public_key", peerKey)
                if (sharedKey != null) put("pre_shared_key", sharedKey)
                put("mtu", mtu)
            }))
            put("route", JSONObject().put("final", "private-wg"))
        }.toString()

        /** Multiple isolated WireGuard outbounds let the same profile be measured concurrently. */
        fun buildProbeConfig(socksPorts: List<Int>, endpoints: List<String>): String? {
            if (socksPorts.size < 2 || socksPorts.size != endpoints.size || endpoints.size > 4) return null
            if (socksPorts.any { it !in 1..65535 } || endpoints.any { !WireGuardProfile.isIpLiteral(it) }) return null

            val inbounds = JSONArray()
            val outbounds = JSONArray()
            val rules = JSONArray()
            endpoints.forEachIndexed { index, server ->
                val inboundTag = "wg-probe-in-$index"
                val outboundTag = "wg-probe-out-$index"
                inbounds.put(JSONObject().apply {
                    put("type", "socks")
                    put("tag", inboundTag)
                    put("listen", "127.0.0.1")
                    put("listen_port", socksPorts[index])
                })
                outbounds.put(JSONObject().apply {
                    put("type", "wireguard")
                    put("tag", outboundTag)
                    put("server", server)
                    put("server_port", endpointPort)
                    put("system_interface", false)
                    put("local_address", localAddresses())
                    put("private_key", privateKey)
                    put("peer_public_key", peerKey)
                    if (sharedKey != null) put("pre_shared_key", sharedKey)
                    put("mtu", mtu)
                })
                rules.put(JSONObject().apply {
                    put("inbound", JSONArray().put(inboundTag))
                    put("outbound", outboundTag)
                })
            }
            return JSONObject().apply {
                put("log", JSONObject().put("level", "warn").put("timestamp", false))
                put("inbounds", inbounds)
                put("outbounds", outbounds)
                put("route", JSONObject().put("rules", rules).put("final", "wg-probe-out-0"))
            }.toString()
        }

        fun formatEndpoint(host: String): String =
            if (host.contains(':')) "[$host]:$endpointPort" else "$host:$endpointPort"

        private fun localAddresses() = JSONArray().apply {
            address.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { put(it) }
        }
    }

    private fun file(context: Context, mode: Int = MODE): AtomicFile {
        require(mode == MODE || mode == PUBLIC_MODE)
        val name = if (mode == PUBLIC_MODE) "wireguard-public.conf" else "wireguard.conf"
        return AtomicFile(File(context.noBackupFilesDir, name))
    }

    fun isConfigured(context: Context, mode: Int = MODE): Boolean = file(context, mode).getBaseFile().isFile

    @Synchronized
    fun remove(context: Context, mode: Int = MODE) = file(context, mode).delete()

    @Synchronized
    fun load(context: Context, mode: Int = MODE): Profile? = runCatching {
        file(context, mode).openRead().use { parse(readBounded(it)) }
    }.getOrNull()

    @Synchronized
    fun importProfile(context: Context, input: InputStream, mode: Int = MODE) {
        val text = readBounded(input)
        parse(text)
        val profileFile = file(context, mode)
        val output = profileFile.startWrite()
        try {
            output.write(text.toByteArray(Charsets.UTF_8))
            profileFile.finishWrite(output)
        } catch (e: Exception) {
            profileFile.failWrite(output)
            throw e
        }
    }

    private fun readBounded(input: InputStream): String {
        val bytes = ByteArray(MAX_BYTES + 1)
        var size = 0
        while (size < bytes.size) {
            val count = input.read(bytes, size, bytes.size - size)
            if (count < 0) break
            size += count
        }
        require(size in 1..MAX_BYTES)
        return String(bytes, 0, size, Charsets.UTF_8)
    }

    internal fun parse(text: String): Profile {
        val sections = linkedMapOf<String, MutableMap<String, String>>()
        var fields: MutableMap<String, String>? = null
        text.removePrefix("\uFEFF").lineSequence().forEach { raw ->
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) return@forEach
            if (line.startsWith('[')) {
                require(line == "[Interface]" || line == "[Peer]")
                require(line !in sections)
                val section = mutableMapOf<String, String>()
                sections[line] = section
                fields = section
            } else {
                val section = requireNotNull(fields)
                val equals = line.indexOf('=')
                require(equals > 0)
                val key = line.substring(0, equals).trim()
                val value = line.substring(equals + 1).trim()
                require(value.isNotEmpty() && section.put(key, value) == null)
            }
        }
        val iface = sections.getValue("[Interface]")
        val peer = sections.getValue("[Peer]")
        require(iface.keys.all { it in setOf("Address", "PrivateKey", "DNS", "MTU", "ListenPort", "Table", "FwMark") })
        require(peer.keys.all { it in setOf("Endpoint", "PublicKey", "PresharedKey", "AllowedIPs", "PersistentKeepalive") })

        val addresses = iface.getValue("Address").split(',').map { it.trim() }
        require(addresses.isNotEmpty() && addresses.all(::isAddressCidr))
        require(addresses.any { isIpv4(it.substringBefore('/')) })
        val allowedIps = peer.getValue("AllowedIPs").split(',').map { it.trim() }
        require("0.0.0.0/0" in allowedIps && allowedIps.all { it == "0.0.0.0/0" || it == "::/0" })

        val (host, port) = parseEndpoint(peer.getValue("Endpoint"))
        val dns = (iface["DNS"] ?: DEFAULT_DNS).split(',').map { it.trim() }.firstOrNull(::isIpLiteral)
            ?: throw IllegalArgumentException("DNS address is invalid")
        val mtu = iface["MTU"]?.let { it.toIntOrNull()?.takeIf { value -> value in 1280..1500 } ?: throw IllegalArgumentException() }
            ?: 1420

        return Profile(
            addresses.joinToString(", "),
            key(iface.getValue("PrivateKey")),
            key(peer.getValue("PublicKey")),
            peer["PresharedKey"]?.let(::key),
            host,
            port,
            dns,
            mtu
        )
    }

    private fun parseEndpoint(value: String): Pair<String, Int> {
        val endpoint = value.trim()
        val host: String
        val portText: String
        if (endpoint.startsWith('[')) {
            val closingBracket = endpoint.indexOf(']')
            require(closingBracket > 1 && endpoint.getOrNull(closingBracket + 1) == ':')
            host = endpoint.substring(1, closingBracket)
            portText = endpoint.substring(closingBracket + 2)
        } else {
            val separator = endpoint.lastIndexOf(':')
            require(separator > 0 && endpoint.indexOf(':') == separator)
            host = endpoint.substring(0, separator)
            portText = endpoint.substring(separator + 1)
        }
        require(isIpLiteral(host) || isHostname(host))
        val port = portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: throw IllegalArgumentException()
        return host to port
    }

    private fun key(value: String): String {
        val decoded = Base64.getDecoder().decode(value)
        require(decoded.size == 32)
        return Base64.getEncoder().encodeToString(decoded)
    }

    private fun isAddressCidr(value: String): Boolean {
        val parts = value.split('/')
        if (parts.size != 2) return false
        val prefix = parts[1].toIntOrNull() ?: return false
        return when {
            isIpv4(parts[0]) -> prefix in 1..32
            isIpv6(parts[0]) -> prefix in 1..128
            else -> false
        }
    }

    private fun isIpLiteral(value: String): Boolean = isIpv4(value) || isIpv6(value)

    private fun isIpv4(value: String): Boolean {
        val parts = value.split('.')
        return parts.size == 4 && parts.all {
            it.length in 1..3 && (it.length == 1 || !it.startsWith('0')) &&
                it.all { digit -> digit in '0'..'9' } && it.toInt() <= 255
        }
    }

    private fun isIpv6(value: String): Boolean = value.contains(':') && runCatching {
        InetAddress.getByName(value) is Inet6Address
    }.getOrDefault(false)

    private fun isHostname(value: String): Boolean {
        val hostname = value.removeSuffix(".")
        return hostname.length in 1..253 && hostname.split('.').all { label ->
            label.length in 1..63 && label.first().isLetterOrDigit() && label.last().isLetterOrDigit() &&
                label.all { it.isLetterOrDigit() || it == '-' }
        }
    }
}
