package com.mhvpn.app

import android.content.Context
import java.io.InputStream

/** پروفایل جدا برای اتصال به سرور WireGuard عمومی یا ارائه‌دهندهٔ انتخابی کاربر. */
object PublicWireGuardEngine {
    const val MODE = WireGuardProfile.PUBLIC_MODE

    fun isConfigured(context: Context): Boolean = WireGuardProfile.isConfigured(context, MODE)

    fun load(context: Context): WireGuardProfile.Profile? = WireGuardProfile.load(context, MODE)

    fun importProfile(context: Context, input: InputStream) =
        WireGuardProfile.importProfile(context, input, MODE)
}
