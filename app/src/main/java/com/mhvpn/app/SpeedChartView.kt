package com.mhvpn.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.max

/**
 * نمودار زندهٔ سرعت دانلود و آپلود.
 *
 * نمونه‌ها یک‌بار در ثانیه از سرویس خوانده می‌شوند؛ نیمهٔ بالای نمودار دانلود و
 * نیمهٔ پایین آپلود است تا هر دو در یک کارت کوچک جا شوند.
 */
class SpeedChartView(context: Context) : View(context) {

    private val maxPoints = 50
    private val downSamples = ArrayDeque<Float>(maxPoints)
    private val upSamples = ArrayDeque<Float>(maxPoints)

    private val density = resources.displayMetrics.density

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#25314B")
        strokeWidth = density
        style = Paint.Style.STROKE
    }

    private val downPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#34D399")
        strokeWidth = 2.2f * density
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    private val upPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#60A5FA")
        strokeWidth = 2.2f * density
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    /** یک نمونهٔ تازه (بایت بر ثانیه) اضافه می‌کند و نمودار را دوباره می‌کشد. */
    fun push(downBps: Long, upBps: Long) {
        downSamples.addLast(downBps.coerceAtLeast(0L).toFloat())
        upSamples.addLast(upBps.coerceAtLeast(0L).toFloat())
        while (downSamples.size > maxPoints) downSamples.removeFirst()
        while (upSamples.size > maxPoints) upSamples.removeFirst()
        invalidate()
    }

    fun reset() {
        downSamples.clear()
        upSamples.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val mid = h / 2f
        canvas.drawLine(0f, mid, w, mid, gridPaint)

        val peak = max(1f, max(downSamples.maxOrNull() ?: 0f, upSamples.maxOrNull() ?: 0f))
        drawSeries(canvas, downSamples, peak, w, 0f, mid, downPaint)
        drawSeries(canvas, upSamples, peak, w, mid, mid, upPaint)
    }

    private fun drawSeries(
        canvas: Canvas,
        samples: Collection<Float>,
        peak: Float,
        width: Float,
        laneTop: Float,
        laneHeight: Float,
        paint: Paint
    ) {
        if (samples.size < 2) return
        val step = width / (maxPoints - 1)
        val path = Path()
        var started = false
        samples.forEachIndexed { index, value ->
            val x = index * step
            val ratio = (value / peak).coerceIn(0f, 1f)
            val y = laneTop + laneHeight - 2f - ratio * (laneHeight - 6f)
            if (!started) {
                path.moveTo(x, y)
                started = true
            } else {
                path.lineTo(x, y)
            }
        }
        canvas.drawPath(path, paint)
    }
}
