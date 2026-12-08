package com.mhvpn.app

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator

/**
 * بازخورد لمسی و صوتی در لحظهٔ اتصال و قطع شدن.
 *
 * صدا اختیاری است و به‌طور پیش‌فرض خاموش می‌ماند؛ لرزش کوتاه پیش‌فرض روشن است.
 */
object Feedback {

    private const val PREFS = "mh_vpn_feedback"
    private const val KEY_HAPTIC = "haptic"
    private const val KEY_SOUND = "sound"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isHapticEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_HAPTIC, true)

    fun setHapticEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HAPTIC, enabled).apply()
    }

    fun isSoundEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_SOUND, false)

    fun setSoundEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SOUND, enabled).apply()
    }

    fun onConnected(context: Context) {
        buzz(context, 30L)
        beep(context, ToneGenerator.TONE_PROP_ACK)
    }

    fun onDisconnected(context: Context) {
        buzz(context, 18L)
        beep(context, ToneGenerator.TONE_PROP_NACK)
    }

    private fun buzz(context: Context, ms: Long) {
        if (!isHapticEnabled(context)) return
        try {
            val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (!vibrator.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(
                    VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(ms)
            }
        } catch (_: Throwable) {
        }
    }

    private fun beep(context: Context, tone: Int) {
        if (!isSoundEnabled(context)) return
        try {
            val generator = ToneGenerator(AudioManager.STREAM_MUSIC, 55)
            generator.startTone(tone, 140)
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    generator.release()
                } catch (_: Throwable) {
                }
            }, 500)
        } catch (_: Throwable) {
        }
    }
}
