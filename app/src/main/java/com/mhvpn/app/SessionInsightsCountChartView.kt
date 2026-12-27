package com.mhvpn.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

class SessionInsightsCountChartView(context: Context) : View(context) {
    data class BucketValue(val label: String, val sessionCount: Int)

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private var buckets: List<BucketValue> = emptyList()

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#25314B")
        strokeWidth = density
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#34D399")
        style = Paint.Style.FILL
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#AAB7CC")
        textSize = 10f * scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1")
        textSize = 8.5f * scaledDensity
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val countFormatter = NumberFormat.getIntegerInstance(Locale.getDefault())

    fun setBuckets(values: List<BucketValue>) {
        buckets = values.toList()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (buckets.isEmpty() || width <= 0 || height <= 0) return

        val chartTop = dp(18).toFloat()
        val labelTop = height - dp(20).toFloat()
        val chartBottom = labelTop - dp(5).toFloat()
        val chartHeight = (chartBottom - chartTop).coerceAtLeast(1f)
        val maxCount = max(1, buckets.maxOfOrNull { it.sessionCount.coerceAtLeast(0) } ?: 0)
        val slotWidth = width.toFloat() / buckets.size

        canvas.drawLine(0f, chartTop, width.toFloat(), chartTop, gridPaint)
        canvas.drawLine(0f, chartTop + chartHeight / 2f, width.toFloat(), chartTop + chartHeight / 2f, gridPaint)
        canvas.drawLine(0f, chartBottom, width.toFloat(), chartBottom, gridPaint)

        buckets.forEachIndexed { index, bucket ->
            val centerX = slotWidth * (index + 0.5f)
            val barWidth = min(dp(23).toFloat(), slotWidth * 0.48f)
            val count = bucket.sessionCount.coerceAtLeast(0)
            if (count > 0) {
                val barHeight = max(
                    dp(4).toFloat(),
                    (count.toDouble() / maxCount.toDouble() * chartHeight).toFloat()
                ).coerceAtMost(chartHeight)
                val top = chartBottom - barHeight
                val left = centerX - barWidth / 2f
                val right = centerX + barWidth / 2f
                barPaint.color = if (index == buckets.lastIndex) {
                    Color.parseColor("#6EE7B7")
                } else {
                    Color.parseColor("#10B981")
                }
                canvas.drawRoundRect(
                    left,
                    top,
                    right,
                    chartBottom,
                    dp(5).toFloat(),
                    dp(5).toFloat(),
                    barPaint
                )
                val valueY = max(chartTop + valuePaint.textSize, top - dp(4).toFloat())
                canvas.drawText(countFormatter.format(count), centerX, valueY, valuePaint)
            }
            canvas.drawText(bucket.label, centerX, labelTop - labelPaint.fontMetrics.descent, labelPaint)
        }
    }

    private fun dp(value: Int): Int = (value * density).toInt()
}
