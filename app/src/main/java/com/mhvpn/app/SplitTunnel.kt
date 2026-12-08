package com.mhvpn.app

import android.content.Context
import android.net.VpnService

/**
 * تقسیم تونل: انتخاب اینکه کدام برنامه‌ها از VPN عبور کنند.
 *
 * حالت‌ها:
 *  - همهٔ برنامه‌ها از VPN عبور می‌کنند (پیش‌فرض)
 *  - برنامه‌های انتخاب‌شده از VPN خارج می‌شوند (بانک، اسنپ، بازی داخلی)
 *  - فقط برنامه‌های انتخاب‌شده از VPN عبور می‌کنند
 */
object SplitTunnel {

    private const val PREFS = "mh_vpn_split_tunnel"
    private const val KEY_MODE = "mode"
    private const val KEY_PACKAGES = "packages"

    const val MODE_OFF = 0
    const val MODE_EXCLUDE = 1
    const val MODE_INCLUDE = 2

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun mode(context: Context): Int = prefs(context).getInt(KEY_MODE, MODE_OFF).coerceIn(0, 2)

    fun setMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_MODE, mode.coerceIn(0, 2)).apply()
    }

    fun packages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_PACKAGES, emptySet())?.toSet() ?: emptySet()

    fun setPackages(context: Context, packages: Set<String>) {
        prefs(context).edit().putStringSet(KEY_PACKAGES, packages).apply()
    }

    fun modeLabel(context: Context): String = when (mode(context)) {
        MODE_EXCLUDE -> "برنامه‌های انتخاب‌شده بدون VPN (${packages(context).size})"
        MODE_INCLUDE -> "فقط برنامه‌های انتخاب‌شده با VPN (${packages(context).size})"
        else -> "همهٔ برنامه‌ها از VPN عبور می‌کنند"
    }

    /**
     * تنظیم فیلتر برنامه‌ها روی تونل.
     *
     * اندروید اجازه نمی‌دهد هم‌زمان addAllowedApplication و addDisallowedApplication صدا زده
     * شوند؛ پس در حالت «فقط انتخاب‌شده‌ها» خود برنامه به‌طور طبیعی بیرون از تونل می‌ماند.
     */
    fun apply(builder: VpnService.Builder, context: Context, selfPackage: String) {
        val selected = packages(context).filter { it.isNotBlank() && it != selfPackage }
        when {
            mode(context) == MODE_INCLUDE && selected.isNotEmpty() -> {
                for (pkg in selected) {
                    try {
                        builder.addAllowedApplication(pkg)
                    } catch (_: Throwable) {
                    }
                }
            }
            mode(context) == MODE_EXCLUDE -> {
                // ترافیک هستهٔ داخلی نباید به تونل برگردد.
                try {
                    builder.addDisallowedApplication(selfPackage)
                } catch (_: Throwable) {
                }
                for (pkg in selected) {
                    try {
                        builder.addDisallowedApplication(pkg)
                    } catch (_: Throwable) {
                    }
                }
            }
            else -> {
                try {
                    builder.addDisallowedApplication(selfPackage)
                } catch (_: Throwable) {
                }
            }
        }
    }
}
