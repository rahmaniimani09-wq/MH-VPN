package com.mhvpn.app.tor

/**
 * JNI bridge for the HEV tunnel built with OnionHop's DNS/bootstrapping patches.
 * The native library is registered for this exact class, so it must not be moved or renamed.
 */
object OnionHopTProxyService {
    init {
        System.loadLibrary("onionhop-hev")
    }

    @JvmStatic external fun TProxyStartService(configPath: String, fd: Int): Boolean
    @JvmStatic external fun TProxyStopService(): Boolean
    @JvmStatic external fun TProxyIsRunning(): Boolean
    @JvmStatic external fun TProxyGetStats(): LongArray
    @JvmStatic external fun TProxyAnswerNames(on: Boolean)
}
