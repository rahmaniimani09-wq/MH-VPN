package com.mhvpn.app

import android.content.Context
import android.util.Log

object DxtunEngine {
    const val MODE = 12

    @Volatile var isRunning = false

    init {
        try {
            System.loadLibrary("dxtun")
        } catch (e: Throwable) {
            Log.w("DxtunEngine", "Failed to load libdxtun.so: ${e.message}")
        }
    }

    @JvmStatic
    private external fun StartTunnelFd(fd: Int, mtu: Int, proxyPort: String, resolverPort: String, dnsIp: String): Int

    @JvmStatic
    private external fun StopTunnelFd(): Int

    @JvmStatic
    private external fun DxtunIsAlive(): Int

    @JvmStatic
    private external fun DxtunVersion(): String?

    fun start(fd: Int, mtu: Int, proxyPort: Int, dnsIp: String = "1.1.1.1"): Boolean {
        return try {
            val result = StartTunnelFd(fd, mtu, proxyPort.toString(), proxyPort.toString(), dnsIp)
            isRunning = (result == 0)
            if (!isRunning) {
                Log.w("DxtunEngine", "StartTunnelFd returned $result")
            }
            isRunning
        } catch (e: Throwable) {
            Log.w("DxtunEngine", "StartTunnelFd failed: ${e.message}")
            false
        }
    }

    fun stop() {
        try {
            StopTunnelFd()
        } catch (_: Throwable) { }
        isRunning = false
    }

    fun isAlive(): Boolean {
        return try {
            DxtunIsAlive() == 1
        } catch (_: Throwable) {
            false
        }
    }

    fun version(): String {
        return try {
            DxtunVersion() ?: "unknown"
        } catch (_: Throwable) {
            "unknown"
        }
    }
}
