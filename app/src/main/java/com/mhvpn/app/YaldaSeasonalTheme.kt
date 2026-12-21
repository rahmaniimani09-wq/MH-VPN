package com.mhvpn.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View
import java.time.LocalDateTime
import java.time.ZoneId

object YaldaSeasonalTheme {
    private val tehranZone = ZoneId.of("Asia/Tehran")
    private val startsAtMs = LocalDateTime.parse("2026-12-21T22:27:38")
        .atZone(tehranZone).toInstant().toEpochMilli()
    private val expiresAtMs = LocalDateTime.parse("2026-12-23T22:27:38")
        .atZone(tehranZone).toInstant().toEpochMilli()

    fun isActive(nowMs: Long = System.currentTimeMillis()): Boolean =
        nowMs >= startsAtMs && nowMs < expiresAtMs

    fun millisUntilNextBoundary(nowMs: Long = System.currentTimeMillis()): Long? = when {
        nowMs < startsAtMs -> startsAtMs - nowMs
        nowMs < expiresAtMs -> expiresAtMs - nowMs
        else -> null
    }
}

/** Small, low-contrast pomegranates fall only through the narrow side gutters. */
class YaldaPomegranateView(context: Context) : View(context) {
    private data class Particle(
        val xFraction: Float,
        val sizeDp: Float,
        val durationMs: Long,
        val phaseMs: Long
    )

    private val particles = listOf(
        Particle(0.018f, 8f, 5200L, 0L),
        Particle(0.046f, 7f, 6100L, 1700L),
        Particle(0.954f, 8f, 5700L, 2900L),
        Particle(0.982f, 7f, 6500L, 900L),
        Particle(0.026f, 7.5f, 5900L, 3900L),
        Particle(0.974f, 8f, 6300L, 4600L)
    )
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(198, 40, 72)
        alpha = 76
    }
    private val crownPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(248, 190, 116)
        alpha = 102
    }
    private val crownPath = Path()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val now = SystemClock.uptimeMillis()
        val density = resources.displayMetrics.density
        particles.forEach { particle ->
            val size = particle.sizeDp * density
            val cycle = particle.durationMs
            val progress = ((now + particle.phaseMs) % cycle).toFloat() / cycle
            val y = progress * (height + size * 2f) - size
            val x = width * particle.xFraction
            drawPomegranate(canvas, x, y, size)
        }
        postInvalidateDelayed(34L)
    }

    private fun drawPomegranate(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        canvas.drawOval(
            cx - size * 0.38f,
            cy - size * 0.12f,
            cx + size * 0.38f,
            cy + size * 0.48f,
            bodyPaint
        )
        crownPath.reset()
        crownPath.moveTo(cx - size * 0.28f, cy - size * 0.08f)
        crownPath.lineTo(cx - size * 0.40f, cy - size * 0.40f)
        crownPath.lineTo(cx - size * 0.08f, cy - size * 0.27f)
        crownPath.lineTo(cx, cy - size * 0.52f)
        crownPath.lineTo(cx + size * 0.10f, cy - size * 0.27f)
        crownPath.lineTo(cx + size * 0.40f, cy - size * 0.40f)
        crownPath.lineTo(cx + size * 0.28f, cy - size * 0.08f)
        crownPath.close()
        canvas.drawPath(crownPath, crownPaint)
    }
}
