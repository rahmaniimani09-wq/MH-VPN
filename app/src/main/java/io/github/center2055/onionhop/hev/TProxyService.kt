package io.github.center2055.onionhop.hev

/** JNI entry points matching the patched Hev tunnel built from OnionHop's pinned source. */
object TProxyService {
    init {
        System.loadLibrary("hev-socks5-tunnel")
    }

    @JvmStatic external fun TProxyStartService(configPath: String, fd: Int): Boolean
    @JvmStatic external fun TProxyStopService(): Boolean
    @JvmStatic external fun TProxyIsRunning(): Boolean
    @JvmStatic external fun TProxyGetStats(): LongArray
    @JvmStatic external fun TProxyAnswerNames(on: Boolean)
}
