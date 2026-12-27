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

# JNI names must match the patched Hev library built from OnionHop.
-keep class io.github.center2055.onionhop.hev.TProxyService { *; }
