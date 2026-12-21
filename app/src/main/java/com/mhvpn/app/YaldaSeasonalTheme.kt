package com.mhvpn.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import android.widget.FrameLayout
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.ceil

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
class YaldaPomegranateView(context: Context) : FrameLayout(context) {
    private data class Particle(
        val xFraction: Float,
        val sizeDp: Float,
        val durationMs: Long,
        val phaseMs: Long,
        val view: PomegranateParticleView
    )

    private val particles = listOf(
        Particle(0.018f, 8f, 5200L, 0L, PomegranateParticleView(context)),
        Particle(0.046f, 7f, 6100L, 1700L, PomegranateParticleView(context)),
        Particle(0.954f, 8f, 5700L, 2900L, PomegranateParticleView(context)),
        Particle(0.982f, 7f, 6500L, 900L, PomegranateParticleView(context)),
        Particle(0.026f, 7.5f, 5900L, 3900L, PomegranateParticleView(context)),
        Particle(0.974f, 8f, 6300L, 4600L, PomegranateParticleView(context))
    )

    private var animationActive = false
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!animationActive || !isShown || width <= 0 || height <= 0) {
                stopAnimation()
                return
            }
            updateParticles(SystemClock.uptimeMillis())
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        clipChildren = true
        clipToPadding = true
        setWillNotDraw(true)
        val density = resources.displayMetrics.density
        particles.forEach { particle ->
            val size = ceil(particle.sizeDp * density).toInt().coerceAtLeast(1)
            addView(particle.view, LayoutParams(size, size))
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAnimation()
    }

    override fun onDetachedFromWindow() {
        stopAnimation()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isShown) startAnimation() else stopAnimation()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateParticles(SystemClock.uptimeMillis())
    }

    private fun startAnimation() {
        if (animationActive || !isAttachedToWindow || !isShown) return
        animationActive = true
        updateParticles(SystemClock.uptimeMillis())
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopAnimation() {
        if (!animationActive) return
        animationActive = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    private fun updateParticles(now: Long) {
        if (width <= 0 || height <= 0) return
        val density = resources.displayMetrics.density
        particles.forEach { particle ->
            val size = particle.sizeDp * density
            val progress = ((now + particle.phaseMs) % particle.durationMs).toFloat() / particle.durationMs
            val centerY = progress * (height + size * 2f) - size
            val centerX = width * particle.xFraction
            particle.view.x = centerX - size / 2f
            particle.view.y = centerY - size * 0.52f
        }
    }
}

private class PomegranateParticleView(context: Context) : View(context) {
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(198, 40, 72)
        alpha = 76
    }
    private val crownPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(248, 190, 116)
        alpha = 102
    }
    private val crownPath = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = minOf(width, height).toFloat()
        if (size <= 0f) return
        val cx = width / 2f
        val cy = size * 0.52f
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
