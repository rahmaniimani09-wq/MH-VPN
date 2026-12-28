# Keep Official Xray-core & Go bindings
-keep class libv2ray.** { *; }
-keep class go.** { *; }
-dontwarn libv2ray.**
-dontwarn go.**

# Keep Official Sing-box Core (libbox)
-keep class io.nekohasekai.libbox.** { *; }
-dontwarn io.nekohasekai.libbox.**

# Keep Official Psiphon Tunnel Core
-keep class ca.psiphon.** { *; }
-dontwarn ca.psiphon.**

# Keep the official Hev JNI bridge bundled in hev-socks5-tunnel.aar.
-keep class hev.htproxy.** { *; }
-dontwarn hev.htproxy.**

# JNI names must match the patched Hev library built from OnionHop.
-keep class com.mhvpn.app.tor.OnionHopTProxyService { *; }

# Keep app components and Kotlin objects; 2.1.7 shipped without this and lost engine classes.
-keep class com.mhvpn.app.** { *; }
-dontwarn com.mhvpn.app.**
