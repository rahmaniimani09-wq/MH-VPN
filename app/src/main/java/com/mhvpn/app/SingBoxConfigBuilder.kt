package com.mhvpn.app

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

object SingBoxConfigBuilder {

    fun isSupportedUri(uri: String): Boolean {
        val t = uri.trim().lowercase()
        return t.startsWith("hysteria2://") ||
            t.startsWith("hy2://") ||
            t.startsWith("tuic://") ||
            t.startsWith("vless://") ||
            t.startsWith("vmess://") ||
            t.startsWith("trojan://") ||
            t.startsWith("ss://")
    }

    fun buildConfig(rawUri: String, localSocksPort: Int = 10809, adblock: Boolean = false): String? {
        val outbound = buildProxyOutbound(rawUri) ?: return null
        return assemble(listOf(outbound), localSocksPort, adblock)
    }

    /**
     * بالانسر چندسروره: چند سرور برتر هم‌زمان در یک گروه urltest قرار می‌گیرند و
     * sing-box خودش کم‌پینگ‌ترین را انتخاب می‌کند. اگر سرور فعال وسط کار افت کند،
     * ترافیک روی سرور بعدی می‌رود و تونل قطع نمی‌شود.
     */
    fun buildBalancerConfig(
        rawUris: List<String>,
        localSocksPort: Int = 10809,
        adblock: Boolean = false,
        maxServers: Int = 5
    ): String? {
        val members = ArrayList<JSONObject>()
        val memberTags = JSONArray()
        var index = 0
        for (raw in rawUris) {
            if (index >= maxServers) break
            val outbound = buildProxyOutbound(raw, "proxy-${index + 1}") ?: continue
            members.add(outbound)
            memberTags.put("proxy-${index + 1}")
            index++
        }
        if (members.size < 2) return null
        members.add(JSONObject().apply {
            put("type", "urltest")
            put("tag", "proxy-out")
            put("outbounds", memberTags)
            put("url", "https://www.gstatic.com/generate_204")
            put("interval", "45s")
            put("tolerance", 80)
        })
        return assemble(members, localSocksPort, adblock)
    }

    /** خروجی پروکسی یک لینک را می‌سازد؛ برای استفاده در بالانسر با تگ دلخواه. */
    fun buildProxyOutbound(rawUri: String, tag: String = "proxy-out"): JSONObject? {
        val uri = rawUri.trim()
        val outbound = when {
            uri.startsWith("hysteria2://", true) || uri.startsWith("hy2://", true) -> parseHysteria2(uri)
            uri.startsWith("tuic://", true) -> parseTuic(uri)
            uri.startsWith("vless://", true) -> parseVless(uri)
            uri.startsWith("vmess://", true) -> parseVmess(uri)
            uri.startsWith("trojan://", true) -> parseTrojan(uri)
            uri.startsWith("ss://", true) -> parseShadowsocks(uri)
            else -> null
        } ?: return null
        outbound.put("tag", tag)
        return outbound
    }

    private fun assemble(
        proxyOutbounds: List<JSONObject>,
        localSocksPort: Int,
        adblock: Boolean
    ): String {
        val dns = JSONObject().apply {
            put("servers", JSONArray().apply {
                put(JSONObject().apply {
                    put("type", "https")
                    put("tag", "remote-dns")
                    put("server", "1.1.1.1")
                    put("path", "/dns-query")
                    put("detour", "proxy-out")
                })
                put(JSONObject().apply {
                    put("type", "local")
                    put("tag", "local-dns")
                })
            })
            // DEPRECATED in sing-box 1.12.0, will be removed in 1.14.0:
            // https://sing-box.github.io/docs/configuration/dns/#domainresolver
            put("domain_resolver", JSONObject().apply {
                put("type", "https")
                put("server", "https://dns.google/dns-query")
            })
            put("rules", JSONArray().apply {
                put(JSONObject().apply {
                    put("action", "route")
                    put("domain_suffix", JSONArray().put(".ir"))
                    put("server", "local-dns")
                })
            })
            put("final", "remote-dns")
            put("strategy", "ipv4_only")
            put("disable_cache", false)
        }

        val inbounds = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "mixed")
                put("tag", "mixed-in")
                put("listen", "127.0.0.1")
                put("listen_port", localSocksPort)
            })
        }

        val outbounds = JSONArray().apply {
            for (proxy in proxyOutbounds) put(proxy)
            put(JSONObject().put("type", "direct").put("tag", "direct-out"))
        }

        val routeRules = JSONArray().apply {
            put(JSONObject().put("action", "sniff"))
            put(JSONObject().apply {
                put("action", "reject")
                put("ip_cidr", JSONArray().put("10.10.34.0/24").put("2001:4188:2:600::/64"))
            })
            put(JSONObject().apply {
                put("action", "route")
                put("domain_suffix", JSONArray().apply {
                    for (domain in AdBlock.TELEGRAM_EXCLUDED_DOMAINS) put(domain)
                })
                put("outbound", "proxy-out")
            })
            if (adblock) {
                val adDomains = JSONArray()
                for (domain in AdBlock.BLOCKED_DOMAINS) adDomains.put(domain)
                put(JSONObject().apply {
                    put("action", "reject")
                    put("domain_suffix", adDomains)
                })
            }
            put(JSONObject().apply {
                put("action", "route")
                put("domain_suffix", JSONArray().put(".ir"))
                put("outbound", "direct-out")
            })
            put(JSONObject().apply {
                put("action", "route")
                put("ip_is_private", true)
                put("outbound", "direct-out")
            })
            put(JSONObject().apply {
                put("action", "reject")
                put("network", JSONArray().put("udp"))
                put("port", JSONArray().put(443))
            })
        }

        val route = JSONObject().apply {
            put("rules", routeRules)
            put("final", "proxy-out")
            put("auto_detect_interface", true)
        }

        return JSONObject().apply {
            put("log", JSONObject().put("level", "warn").put("timestamp", false))
            put("dns", dns)
            put("inbounds", inbounds)
            put("outbounds", outbounds)
            put("route", route)
        }.toString(2)
    }

    private fun parseHysteria2(uri: String): JSONObject? {
        val rest = uri.substringAfter("://")
        val (main, query, _) = splitLink(rest)
        val at = main.lastIndexOf('@')
        if (at <= 0) return null
        val password = urlDecode(main.substring(0, at))
        val (host, port) = splitHostPort(main.substring(at + 1), 443) ?: return null
        if (isLoopback(host)) return null
        val q = parseQuery(query)
        val sni = q["sni"]?.takeIf { it.isNotEmpty() } ?: host
        val insecure = q["insecure"] == "1" || q["allowInsecure"] == "1" || q["insecure"] == "true"

        return JSONObject().apply {
            put("type", "hysteria2")
            put("tag", "proxy-out")
            put("server", host)
            put("server_port", port)
            put("password", password)
            put("up_mbps", 50)
            put("down_mbps", 100)
            val obfsType = q["obfs"]
            val obfsPass = q["obfs-password"]
            if (!obfsType.isNullOrEmpty() && !obfsPass.isNullOrEmpty()) {
                put("obfs", JSONObject().put("type", obfsType).put("password", obfsPass))
            }
            put("tls", JSONObject().apply {
                put("enabled", true)
                put("server_name", sni)
                put("insecure", insecure)
            })
        }
    }

    private fun parseTuic(uri: String): JSONObject? {
        val rest = uri.substringAfter("://")
        val (main, query, _) = splitLink(rest)
        val at = main.lastIndexOf('@')
        if (at <= 0) return null
        val creds = main.substring(0, at)
        val colon = creds.indexOf(':')
        if (colon <= 0) return null
        val uuid = urlDecode(creds.substring(0, colon))
        val password = urlDecode(creds.substring(colon + 1))
        val (host, port) = splitHostPort(main.substring(at + 1), 443) ?: return null
        if (isLoopback(host)) return null
        val q = parseQuery(query)
        val sni = q["sni"]?.takeIf { it.isNotEmpty() } ?: host
        val cc = q["congestion_control"]?.takeIf { it.isNotEmpty() } ?: "bbr"
        val relay = q["udp_relay_mode"]?.takeIf { it.isNotEmpty() } ?: "native"
        val insecure = q["allow_insecure"] == "1" || q["insecure"] == "1"

        return JSONObject().apply {
            put("type", "tuic")
            put("tag", "proxy-out")
            put("server", host)
            put("server_port", port)
            put("uuid", uuid)
            put("password", password)
            put("congestion_control", cc)
            put("udp_relay_mode", relay)
            put("tls", JSONObject().apply {
                put("enabled", true)
                put("server_name", sni)
                put("insecure", insecure)
                put("alpn", JSONArray().put(q["alpn"]?.takeIf { it.isNotEmpty() } ?: "h3"))
            })
        }
    }

    private fun parseVless(uri: String): JSONObject? {
        val rest = uri.substringAfter("://")
        val (main, query, _) = splitLink(rest)
        val at = main.lastIndexOf('@')
        if (at <= 0) return null
        val uuid = main.substring(0, at)
        val (host, port) = splitHostPort(main.substring(at + 1), 443) ?: return null
        if (isLoopback(host)) return null
        val q = parseQuery(query)
        val security = q["security"] ?: "none"
        val net = q["type"] ?: "tcp"
        val encryption = q["encryption"]?.trim()?.lowercase().orEmpty()
        if (encryption.isNotEmpty() && encryption != "none") return null
        val sni = q["sni"]?.takeIf { it.isNotEmpty() } ?: q["host"]?.takeIf { it.isNotEmpty() } ?: host
        val fp = q["fp"]?.takeIf { it.isNotEmpty() } ?: "chrome"
        val insecure = listOf("allowInsecure", "insecure", "allow_insecure").any { key ->
            val value = q[key]?.lowercase()
            value == "1" || value == "true"
        }
        val alpn = q["alpn"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

        return JSONObject().apply {
            put("type", "vless")
            put("tag", "proxy-out")
            put("server", host)
            put("server_port", port)
            put("uuid", uuid)
            val flow = q["flow"]
            if (!flow.isNullOrEmpty() && (security == "tls" || security == "reality")) {
                put("flow", flow)
            }
            if (security == "tls" || security == "reality") {
                put("tls", JSONObject().apply {
                    put("enabled", true)
                    put("server_name", sni)
                    put("insecure", insecure)
                    if (alpn.isNotEmpty()) put("alpn", JSONArray().apply { alpn.forEach { put(it) } })
                    put("utls", JSONObject().put("enabled", true).put("fingerprint", fp))
                    if (security == "reality") {
                        put("reality", JSONObject().apply {
                            put("enabled", true)
                            put("public_key", q["pbk"] ?: "")
                            put("short_id", q["sid"] ?: "")
                        })
                    }
                })
            }
            buildTransport(net, q["host"], q["path"] ?: q["serviceName"])?.let { put("transport", it) }
        }
    }

    private fun parseTrojan(uri: String): JSONObject? {
        val rest = uri.substringAfter("://")
        val (main, query, _) = splitLink(rest)
        val at = main.lastIndexOf('@')
        if (at <= 0) return null
        val password = urlDecode(main.substring(0, at))
        val (host, port) = splitHostPort(main.substring(at + 1), 443) ?: return null
        if (isLoopback(host)) return null
        val q = parseQuery(query)
        val sni = q["sni"]?.takeIf { it.isNotEmpty() } ?: q["host"]?.takeIf { it.isNotEmpty() } ?: host
        val fp = q["fp"]?.takeIf { it.isNotEmpty() } ?: "chrome"
        val insecure = listOf("allowInsecure", "insecure", "allow_insecure").any { key ->
            val value = q[key]?.lowercase()
            value == "1" || value == "true"
        }
        val alpn = q["alpn"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

        return JSONObject().apply {
            put("type", "trojan")
            put("tag", "proxy-out")
            put("server", host)
            put("server_port", port)
            put("password", password)
            put("tls", JSONObject().apply {
                put("enabled", true)
                put("server_name", sni)
                put("insecure", insecure)
                if (alpn.isNotEmpty()) put("alpn", JSONArray().apply { alpn.forEach { put(it) } })
                put("utls", JSONObject().put("enabled", true).put("fingerprint", fp))
            })
            buildTransport(q["type"] ?: "tcp", q["host"], q["path"] ?: q["serviceName"])?.let { put("transport", it) }
        }
    }

    private fun parseVmess(uri: String): JSONObject? {
        val b64 = uri.substringAfter("://").trim()
        val jsonStr = decodeBase64(b64) ?: return null
        val j = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return null
        val host = j.optString("add", "")
        val port = j.optInt("port", 0)
        val uuid = j.optString("id", "")
        if (host.isEmpty() || port <= 0 || uuid.isEmpty() || isLoopback(host)) return null

        val net = j.optString("net", "tcp")
        val tlsVal = j.optString("tls", "none")
        val sni = j.optString("sni", "").ifEmpty { j.optString("host", "").ifEmpty { host } }
        val insecure = listOf("allowInsecure", "insecure").any { key ->
            val value = j.optString(key).lowercase()
            value == "1" || value == "true"
        }

        return JSONObject().apply {
            put("type", "vmess")
            put("tag", "proxy-out")
            put("server", host)
            put("server_port", port)
            put("uuid", uuid)
            put("alter_id", j.optInt("aid", 0))
            put("security", "auto")
            if (tlsVal == "tls") {
                put("tls", JSONObject().apply {
                    put("enabled", true)
                    put("server_name", sni)
                    put("insecure", insecure)
                    put("utls", JSONObject().put("enabled", true).put("fingerprint", "chrome"))
                })
            }
            buildTransport(net, j.optString("host", ""), j.optString("path", ""))?.let { put("transport", it) }
        }
    }

    private fun parseShadowsocks(uri: String): JSONObject? {
        val rest = uri.substringAfter("://").substringBefore('#')
        val at = rest.lastIndexOf('@')
        if (at <= 0) return null
        val userInfo = rest.substring(0, at)
        val (host, port) = splitHostPort(rest.substring(at + 1), 8388) ?: return null
        if (isLoopback(host)) return null
        val decoded = if (userInfo.contains(':')) userInfo else decodeBase64(userInfo) ?: return null
        val sep = decoded.indexOf(':')
        if (sep <= 0) return null
        val method = decoded.substring(0, sep)
        val password = decoded.substring(sep + 1)

        return JSONObject().apply {
            put("type", "shadowsocks")
            put("tag", "proxy-out")
            put("server", host)
            put("server_port", port)
            put("method", method)
            put("password", password)
        }
    }

    private fun buildTransport(net: String, host: String?, path: String?): JSONObject? {
        return when (net.lowercase()) {
            "ws" -> JSONObject().apply {
                put("type", "ws")
                if (!path.isNullOrEmpty()) put("path", path)
                if (!host.isNullOrEmpty()) put("headers", JSONObject().put("Host", host))
            }
            "grpc" -> JSONObject().apply {
                put("type", "grpc")
                if (!path.isNullOrEmpty()) put("service_name", path)
            }
            "httpupgrade" -> JSONObject().apply {
                put("type", "httpupgrade")
                if (!host.isNullOrEmpty()) put("host", host)
                if (!path.isNullOrEmpty()) put("path", path)
            }
            "h2", "http" -> JSONObject().apply {
                put("type", "http")
                if (!host.isNullOrEmpty()) put("host", JSONArray().put(host))
                if (!path.isNullOrEmpty()) put("path", path)
            }
            else -> null
        }
    }

    private fun splitLink(rest: String): Triple<String, String, String> {
        val fragIdx = rest.indexOf('#')
        val frag = if (fragIdx >= 0) rest.substring(fragIdx + 1) else ""
        val beforeFrag = if (fragIdx >= 0) rest.substring(0, fragIdx) else rest
        val qIdx = beforeFrag.indexOf('?')
        val query = if (qIdx >= 0) beforeFrag.substring(qIdx + 1) else ""
        val main = if (qIdx >= 0) beforeFrag.substring(0, qIdx) else beforeFrag
        return Triple(main, query, frag)
    }

    private fun splitHostPort(hostPort: String, defaultPort: Int): Pair<String, Int>? {
        val clean = hostPort.substringBefore('/')
        val colon = clean.lastIndexOf(':')
        if (colon <= 0) return clean.trim('[', ']') to defaultPort
        val host = clean.substring(0, colon).trim('[', ']')
        val port = clean.substring(colon + 1).toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null
        return host to port
    }

    private fun parseQuery(q: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        if (q.isEmpty()) return map
        for (pair in q.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            if (eq < 0) map[urlDecode(pair)] = ""
            else map[urlDecode(pair.substring(0, eq))] = urlDecode(pair.substring(eq + 1))
        }
        return map
    }

    private fun urlDecode(s: String): String =
        runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    private fun decodeBase64(raw: String): String? = runCatching {
        var b64 = raw.trim().replace('-', '+').replace('_', '/')
        val pad = b64.length % 4
        if (pad == 1) return null
        if (pad > 0) b64 += "=".repeat(4 - pad)
        String(Base64.decode(b64, Base64.DEFAULT), StandardCharsets.UTF_8)
    }.getOrNull()

    fun isLoopback(addr: String): Boolean {
        val a = addr.trim().lowercase()
        return a.isEmpty() || a == "localhost" || a == "::1" || a.startsWith("127.")
    }
}
