package com.mhvpn.app

import kotlinx.coroutines.*
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.random.Random

data class CleanIpResult(val ip: String, val pingMs: Long)

object CleanIpScanner {
    private val isScanning = AtomicBoolean(false)
    private val cidrPrefixes = listOf(
        "104.16", "104.17", "104.18", "104.19", "104.20", "104.21", "104.22", "104.24", "104.26", "104.27",
        "172.64", "172.65", "172.66", "172.67", "162.158", "162.159",
        "188.114.96", "188.114.97", "188.114.98", "188.114.99",
        "141.101.64", "141.101.65", "141.101.90", "141.101.114", "141.101.115", "141.101.120",
        "198.41.128", "198.41.192", "198.41.200", "198.41.208", "108.162.192", "108.162.216", "108.162.236"
    )

    fun stopScan() { isScanning.set(false) }

    private fun generateRandomCdnIps(count: Int): List<String> {
        val set = LinkedHashSet<String>(count)
        while (set.size < count) {
            val parts = cidrPrefixes[Random.nextInt(cidrPrefixes.size)].split(".")
            val ip = if (parts.size == 2) "${parts[0]}.${parts[1]}.${Random.nextInt(1, 255)}.${Random.nextInt(1, 254)}"
            else "${parts[0]}.${parts[1]}.${parts[2]}.${Random.nextInt(1, 254)}"
            set.add(ip)
        }
        return set.toList()
    }

    suspend fun scanMassiveTop10(
        totalToScan: Int = 300,
        onProgress: (scanned: Int, total: Int, foundCount: Int, currentTop: List<CleanIpResult>) -> Unit
    ): List<CleanIpResult> = withContext(Dispatchers.IO) {
        isScanning.set(true)
        val candidates = generateRandomCdnIps(totalToScan)
        val found = ConcurrentLinkedQueue<CleanIpResult>()
        val scannedCount = AtomicInteger(0)
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val chunks = candidates.chunked((totalToScan / 20).coerceAtLeast(1))
        val jobs = chunks.map { batch ->
            async(Dispatchers.IO) {
                for (ip in batch) {
                    if (!isScanning.get()) break
                    val ping = testTlsHandshake(factory, ip, 1100)
                    if (ping > 0) found.add(CleanIpResult(ip, ping))
                    val done = scannedCount.incrementAndGet()
                    if (done % 10 == 0 || ping > 0) {
                        val top10 = found.sortedBy { it.pingMs }.distinctBy { it.ip }.take(10)
                        withContext(Dispatchers.Main) { onProgress(done, totalToScan, found.size, top10) }
                    }
                }
            }
        }
        jobs.awaitAll()
        isScanning.set(false)
        found.sortedBy { it.pingMs }.distinctBy { it.ip }.take(10)
    }

    private fun testTlsHandshake(factory: SSLSocketFactory, ip: String, timeoutMs: Int): Long {
        return try {
            val start = System.currentTimeMillis()
            Socket().use { transport ->
                transport.connect(InetSocketAddress(ip, 443), timeoutMs)
                transport.soTimeout = timeoutMs
                (factory.createSocket(transport, TLS_HOST, 443, true) as SSLSocket).use { tls ->
                    tls.soTimeout = timeoutMs
                    tls.sslParameters = tls.sslParameters.apply {
                        serverNames = listOf(SNIHostName(TLS_HOST))
                        endpointIdentificationAlgorithm = "HTTPS"
                    }
                    tls.startHandshake()
                }
            }
            System.currentTimeMillis() - start
        } catch (_: Exception) { -1L }
    }

    private const val TLS_HOST = "www.cloudflare.com"
}
