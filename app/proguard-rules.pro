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

# Keep HevSocks5Tunnel JNI bridge
-keep class hev.htproxy.** { *; }
-dontwarn hev.htproxy.**

# Keep MH VPN App components
-keep class com.mhvpn.app.** { *; }
