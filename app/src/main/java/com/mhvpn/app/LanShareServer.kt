package com.mhvpn.app

import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * اشتراک‌گذاری اینترنت VPN روی شبکهٔ محلی (هات‌اسپات).
 *
 * روی گوشی یک پروکسی کوچک باز می‌کند که هم پروتکل HTTP Proxy و هم SOCKS5 را می‌فهمد و
 * ترافیک را از پورت SOCKS هستهٔ فعال رد می‌کند. با این کار کامپیوتر یا تبلت فقط با وارد
 * کردن IP گوشی و پورت پروکسی، از همان تونل استفاده می‌کند.
 */
class LanShareServer(
    private val upstreamSocksPort: Int,
    val port: Int = DEFAULT_PORT
) {

    private var serverSocket: ServerSocket? = null
    private val running = AtomicBoolean(false)
    private val clients = CopyOnWriteArrayList<Socket>()

    fun start(): Boolean {
        if (running.get()) return true
        if (upstreamSocksPort <= 0) return false
        return try {
            val socket = ServerSocket()
            socket.reuseAddress = true
            socket.bind(InetSocketAddress("0.0.0.0", port), 32)
            serverSocket = socket
            running.set(true)
            Thread({
                while (running.get()) {
                    val client = try {
                        socket.accept()
                    } catch (_: Throwable) {
                        break
                    }
                    clients.add(client)
                    Thread({ handle(client) }, "mh-lan-client").apply { isDaemon = true }.start()
                }
            }, "mh-lan-accept").apply { isDaemon = true }.start()
            true
        } catch (_: Throwable) {
            stop()
            false
        }
    }

    fun stop() {
        running.set(false)
        try {
            serverSocket?.close()
        } catch (_: Throwable) {
        }
        serverSocket = null
        for (client in clients) {
            try {
                client.close()
            } catch (_: Throwable) {
            }
        }
        clients.clear()
    }

    fun isRunning(): Boolean = running.get()

    private fun handle(client: Socket) {
        try {
            client.soTimeout = 25000
            val input = BufferedInputStream(client.getInputStream())
            input.mark(1)
            val first = input.read()
            if (first < 0) return
            input.reset()
            if (first == 0x05) handleSocks(client, input) else handleHttp(client, input)
        } catch (_: Throwable) {
        } finally {
            try {
                client.close()
            } catch (_: Throwable) {
            }
            clients.remove(client)
        }
    }

    private fun handleHttp(client: Socket, input: InputStream) {
        val reader = BufferedReader(InputStreamReader(input, Charsets.ISO_8859_1))
        val requestLine = reader.readLine() ?: return
        val parts = requestLine.split(" ")
        if (parts.size < 3) return
        val method = parts[0]
        val target = parts[1]

        val headers = mutableListOf<String>()
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            headers.add(line)
        }

        val out = client.getOutputStream()
        if (method.equals("CONNECT", true)) {
            val host = target.substringBeforeLast(':')
            val remotePort = target.substringAfterLast(':', "443").toIntOrNull() ?: 443
            val remote = connectViaUpstream(host, remotePort)
            if (remote == null) {
                out.write("HTTP/1.1 502 Bad Gateway\r\n\r\n".toByteArray())
                out.flush()
                return
            }
            out.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
            out.flush()
            pipe(client, remote)
            return
        }

        val uri = try {
            URI(target)
        } catch (_: Throwable) {
            null
        }
        val host = uri?.host
        if (uri == null || host.isNullOrBlank()) {
            out.write("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray())
            out.flush()
            return
        }
        val remotePort = if (uri.port > 0) uri.port else 80
        val path = (uri.rawPath?.ifBlank { "/" } ?: "/") +
            (uri.rawQuery?.let { "?$it" } ?: "")

        val remote = connectViaUpstream(host, remotePort)
        if (remote == null) {
            out.write("HTTP/1.1 502 Bad Gateway\r\n\r\n".toByteArray())
            out.flush()
            return
        }

        val request = StringBuilder()
        request.append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
        for (header in headers) {
            if (header.startsWith("Proxy-", true) || header.startsWith("Connection:", true)) continue
            request.append(header).append("\r\n")
        }
        request.append("Connection: close\r\n\r\n")
        try {
            remote.getOutputStream().write(request.toString().toByteArray(Charsets.ISO_8859_1))
            remote.getOutputStream().flush()
        } catch (_: Throwable) {
            closeQuietly(remote)
            return
        }
        pipe(client, remote)
    }

    private fun handleSocks(client: Socket, input: InputStream) {
        val out = client.getOutputStream()
        val version = input.read()
        val methodCount = input.read()
        if (version != 5 || methodCount <= 0) return
        readFully(input, ByteArray(methodCount))
        out.write(byteArrayOf(5, 0))
        out.flush()

        val header = ByteArray(4)
        readFully(input, header)
        if (header[1].toInt() != 1) {
            out.write(byteArrayOf(5, 7, 0, 1, 0, 0, 0, 0, 0, 0))
            out.flush()
            return
        }

        val host = when (header[3].toInt()) {
            1 -> {
                val raw = ByteArray(4)
                readFully(input, raw)
                InetAddress.getByAddress(raw).hostAddress.orEmpty()
            }
            3 -> {
                val length = input.read()
                if (length <= 0) return
                val raw = ByteArray(length)
                readFully(input, raw)
                String(raw, Charsets.UTF_8)
            }
            4 -> {
                val raw = ByteArray(16)
                readFully(input, raw)
                InetAddress.getByAddress(raw).hostAddress.orEmpty()
            }
            else -> return
        }

        val portBytes = ByteArray(2)
        readFully(input, portBytes)
        val targetPort = ((portBytes[0].toInt() and 0xFF) shl 8) or (portBytes[1].toInt() and 0xFF)
        if (host.isBlank() || targetPort !in 1..65535) {
            out.write(byteArrayOf(5, 1, 0, 1, 0, 0, 0, 0, 0, 0))
            out.flush()
            return
        }

        val remote = connectViaUpstream(host, targetPort)
        if (remote == null) {
            out.write(byteArrayOf(5, 5, 0, 1, 0, 0, 0, 0, 0, 0))
            out.flush()
            return
        }
        out.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        out.flush()
        pipe(client, remote)
    }

    /** اتصال به مقصد از طریق پورت SOCKS هستهٔ فعال. */
    private fun connectViaUpstream(host: String, port: Int): Socket? {
        return try {
            val socket = Socket()
            socket.soTimeout = 15000
            socket.connect(InetSocketAddress("127.0.0.1", upstreamSocksPort), 8000)
            val out = socket.getOutputStream()
            val input = socket.getInputStream()
            out.write(byteArrayOf(5, 1, 0))
            out.flush()
            if (input.read() != 5 || input.read() != 0) {
                closeQuietly(socket)
                return null
            }
            val nameBytes = host.toByteArray(Charsets.UTF_8)
            val request = ByteArray(5 + nameBytes.size + 2)
            request[0] = 5
            request[1] = 1
            request[2] = 0
            request[3] = 3
            request[4] = nameBytes.size.toByte()
            System.arraycopy(nameBytes, 0, request, 5, nameBytes.size)
            request[5 + nameBytes.size] = ((port shr 8) and 0xFF).toByte()
            request[6 + nameBytes.size] = (port and 0xFF).toByte()
            out.write(request)
            out.flush()

            val reply = ByteArray(4)
            readFully(input, reply)
            if (reply[1].toInt() != 0) {
                closeQuietly(socket)
                return null
            }
            when (reply[3].toInt()) {
                1 -> readFully(input, ByteArray(4))
                4 -> readFully(input, ByteArray(16))
                3 -> {
                    val length = input.read()
                    if (length > 0) readFully(input, ByteArray(length))
                }
                else -> {
                    closeQuietly(socket)
                    return null
                }
            }
            readFully(input, ByteArray(2))
            socket.soTimeout = 0
            socket
        } catch (_: Throwable) {
            null
        }
    }

    private fun pipe(client: Socket, remote: Socket) {
        val up = Thread({
            try {
                copy(client.getInputStream(), remote.getOutputStream())
            } catch (_: Throwable) {
            } finally {
                closeQuietly(remote)
                closeQuietly(client)
            }
        }, "mh-lan-up").apply { isDaemon = true }
        up.start()
        try {
            copy(remote.getInputStream(), client.getOutputStream())
        } catch (_: Throwable) {
        } finally {
            closeQuietly(client)
            closeQuietly(remote)
        }
    }

    private fun copy(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(16384)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            output.write(buffer, 0, read)
            output.flush()
        }
    }

    private fun readFully(input: InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read <= 0) throw IllegalStateException("stream closed")
            offset += read
        }
    }

    private fun closeQuietly(socket: Socket?) {
        try {
            socket?.close()
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val DEFAULT_PORT = 8123

        /** آدرس IPv4 محلی گوشی در شبکهٔ Wi-Fi یا هات‌اسپات. */
        fun localIpv4(): String? {
            return try {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
                for (networkInterface in interfaces) {
                    if (!networkInterface.isUp || networkInterface.isLoopback) continue
                    for (address in networkInterface.inetAddresses) {
                        if (address.isLoopbackAddress) continue
                        val host = address.hostAddress ?: continue
                        if (host.contains(':')) continue
                        return host
                    }
                }
                null
            } catch (_: Throwable) {
                null
            }
        }
    }
}

/** نگه‌داری وضعیت پروکسی محلی تا بین پنجره‌ها و صفحه‌ها پایدار بماند. */
object LanShare {

    @Volatile private var server: LanShareServer? = null

    val isRunning: Boolean
        get() = server?.isRunning() == true

    val port: Int
        get() = server?.port ?: LanShareServer.DEFAULT_PORT

    fun start(upstreamSocksPort: Int, port: Int = LanShareServer.DEFAULT_PORT): Boolean {
        stop()
        if (upstreamSocksPort <= 0) return false
        val created = LanShareServer(upstreamSocksPort, port)
        return if (created.start()) {
            server = created
            true
        } else {
            false
        }
    }

    fun stop() {
        try {
            server?.stop()
        } catch (_: Throwable) {
        }
        server = null
    }

    fun addressForShare(): String? {
        val ip = LanShareServer.localIpv4() ?: return null
        return "http://$ip:$port"
    }
}
