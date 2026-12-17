package com.mhvpn.app

import kotlinx.coroutines.*
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.random.Random

data class CleanIpResult(val ip: String, val pingMs: Long)

object CleanIpScanner {
    private val scanLock = Any()
    private var scanGeneration = 0
    private var scanning = false
    private val cloudflareCidrs = listOf(
        "162.159.192.0/24", "162.159.193.0/24", "162.159.195.0/24", "162.159.204.0/24",
        "104.16.0.0/13", "104.24.0.0/14", "172.64.0.0/13", "131.0.72.0/22",
        "141.101.64.0/18", "108.162.192.0/18", "190.93.240.0/20", "197.234.240.0/22",
        "198.41.128.0/17", "173.245.48.0/20", "103.21.244.0/22", "103.22.200.0/22",
        "103.31.4.0/22", "162.159.0.0/16", "188.114.96.0/20", "185.221.160.0/22"
    )

    fun stopScan() {
        synchronized(scanLock) {
            scanGeneration++
            scanning = false
        }
    }

    private fun isCurrentScan(generation: Int): Boolean = synchronized(scanLock) {
        scanning && scanGeneration == generation
    }

    private fun generateRandomCdnIps(count: Int): List<String> {
        val result = LinkedHashSet<String>(count.coerceAtLeast(0))
        var attempts = 0
        while (result.size < count && attempts < count * 20) {
            val cidr = cloudflareCidrs[Random.nextInt(cloudflareCidrs.size)]
            randomIpFromCidr(cidr)?.let(result::add)
            attempts++
        }
        return result.toList()
    }

    private fun randomIpFromCidr(cidr: String): String? = runCatching {
        val parts = cidr.split('/')
        require(parts.size == 2)
        val octets = parts[0].split('.').map(String::toLong)
        val prefix = parts[1].toInt()
        require(octets.size == 4 && prefix in 0..32 && octets.all { it in 0..255 })
        val address = octets.fold(0L) { value, octet -> (value shl 8) or octet }
        val hostBits = 32 - prefix
        val hostCount = 1L shl hostBits
        val mask = if (prefix == 0) 0L else (0xFFFFFFFFL shl hostBits) and 0xFFFFFFFFL
        val network = address and mask
        val offset = if (hostCount > 2L) Random.nextLong(1L, hostCount - 1L) else 0L
        val value = network or offset
        "${(value ushr 24) and 255}.${(value ushr 16) and 255}.${(value ushr 8) and 255}.${value and 255}"
    }.getOrNull()

    suspend fun scanMassiveTop10(
        totalToScan: Int = 300,
        onProgress: (scanned: Int, total: Int, foundCount: Int, currentTop: List<CleanIpResult>) -> Unit
    ): List<CleanIpResult> = withContext(Dispatchers.IO) {
        val generation = synchronized(scanLock) {
            if (scanning) return@withContext emptyList()
            scanning = true
            ++scanGeneration
        }
        try {
            val candidates = generateRandomCdnIps(totalToScan.coerceAtLeast(0))
            if (candidates.isEmpty()) return@withContext emptyList()
            val found = ConcurrentLinkedQueue<CleanIpResult>()
            val scannedCount = AtomicInteger(0)
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val workerCount = minOf(30, candidates.size)
            val chunkSize = (candidates.size + workerCount - 1) / workerCount
            val jobs = candidates.chunked(chunkSize).map { batch ->
                async(Dispatchers.IO) {
                    for (ip in batch) {
                        if (!isCurrentScan(generation)) break
                        val ping = testTlsHandshake(factory, ip, 1100)
                        if (ping > 0) found.add(CleanIpResult(ip, ping))
                        val done = scannedCount.incrementAndGet()
                        if ((done % 10 == 0 || ping > 0) && isCurrentScan(generation)) {
                            val top10 = found.sortedBy { it.pingMs }.distinctBy { it.ip }.take(10)
                            withContext(Dispatchers.Main) {
                                if (isCurrentScan(generation)) onProgress(done, candidates.size, found.size, top10)
                            }
                        }
                    }
                }
            }
            jobs.awaitAll()
            found.sortedBy { it.pingMs }.distinctBy { it.ip }.take(10)
        } finally {
            synchronized(scanLock) {
                if (scanGeneration == generation) scanning = false
            }
        }
    }

    private fun testTlsHandshake(factory: SSLSocketFactory, ip: String, timeoutMs: Int): Long {
        return try {
            val start = System.nanoTime()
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
            ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
        } catch (_: Exception) { -1L }
    }

    private const val TLS_HOST = "www.cloudflare.com"
}
