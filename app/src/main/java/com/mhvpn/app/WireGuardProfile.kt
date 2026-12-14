package com.mhvpn.app

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.InputStream
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** پروفایل دستی، تک‌همتا و تمام‌مسیر IPv4؛ بدون اجرای دستورهای wg-quick. */
object WireGuardProfile {
    const val MODE = 7
    private const val MAX_BYTES = 16 * 1024
    private const val DEFAULT_DNS = "1.1.1.1"

    class Profile internal constructor(
        private val address: String,
        private val privateKey: String,
        private val peerKey: String,
        private val sharedKey: String?,
        val endpoint: String,
        private val port: Int,
        val dns: String,
        private val mtu: Int
    ) {
        fun buildConfig(socksPort: Int): String = JSONObject().apply {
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
                put("server", endpoint)
                put("server_port", port)
                put("system_interface", false)
                put("local_address", JSONArray().put(address))
                put("private_key", privateKey)
                put("peer_public_key", peerKey)
                if (sharedKey != null) put("pre_shared_key", sharedKey)
                put("mtu", mtu)
            }))
            put("route", JSONObject().put("final", "private-wg"))
        }.toString()
    }

    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "wireguard.conf"))

    fun isConfigured(context: Context): Boolean = file(context).getBaseFile().isFile

    @Synchronized
    fun remove(context: Context) = file(context).delete()

    @Synchronized
    fun load(context: Context): Profile? = runCatching {
        file(context).openRead().use { parse(readBounded(it)) }
    }.getOrNull()

    @Synchronized
    fun importProfile(context: Context, input: InputStream) {
        val text = readBounded(input)
        parse(text)
        val profileFile = file(context)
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
        require(iface.keys.all { it in setOf("Address", "PrivateKey", "DNS", "MTU") })
        require(peer.keys.all { it in setOf("Endpoint", "PublicKey", "PresharedKey", "AllowedIPs") })
        require(peer["AllowedIPs"] == "0.0.0.0/0")
        val address = iface.getValue("Address")
        require('/' in address && isIpv4(address.substringBefore('/')))
        val prefix = address.substringAfter('/').toIntOrNull()
        require(prefix != null && prefix in 1..32)
        val endpoint = peer.getValue("Endpoint")
        val host = endpoint.substringBefore(':')
        require(isIpv4(host))
        val port = endpoint.substringAfter(':', "").toIntOrNull()?.takeIf { it in 1..65535 }
            ?: throw IllegalArgumentException()
        val dns = iface["DNS"] ?: DEFAULT_DNS
        require(isIpv4(dns))
        val mtu = iface["MTU"]?.let { it.toIntOrNull()?.takeIf { value -> value in 1280..1500 } ?: throw IllegalArgumentException() }
            ?: 1408
        return Profile(address, key(iface.getValue("PrivateKey")), key(peer.getValue("PublicKey")),
            peer["PresharedKey"]?.let(::key), host, port, dns, mtu)
    }

    private fun key(value: String): String {
        val decoded = Base64.getDecoder().decode(value)
        require(decoded.size == 32)
        return Base64.getEncoder().encodeToString(decoded)
    }

    private fun isIpv4(value: String): Boolean {
        val parts = value.split('.')
        return parts.size == 4 && parts.all {
            it.length in 1..3 && (it.length == 1 || !it.startsWith('0')) &&
                it.all { digit -> digit in '0'..'9' } && it.toInt() <= 255
        }
    }
}
