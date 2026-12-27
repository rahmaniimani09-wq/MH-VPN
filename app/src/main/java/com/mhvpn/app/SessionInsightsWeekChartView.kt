package com.mhvpn.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import kotlin.math.max
import kotlin.math.min

class SessionInsightsWeekChartView(context: Context) : View(context) {
    data class DayValue(val label: String, val durationMillis: Long)

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private var days: List<DayValue> = emptyList()

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#25314B")
        strokeWidth = density
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8B7CFF")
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

    fun setDays(values: List<DayValue>) {
        days = values.toList()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (days.isEmpty() || width <= 0 || height <= 0) return

        val chartTop = dp(18).toFloat()
        val labelTop = height - dp(20).toFloat()
        val chartBottom = labelTop - dp(5).toFloat()
        val chartHeight = (chartBottom - chartTop).coerceAtLeast(1f)
        val maxDuration = max(1L, days.maxOfOrNull { it.durationMillis.coerceAtLeast(0L) } ?: 0L)
        val slotWidth = width.toFloat() / days.size

        canvas.drawLine(0f, chartTop, width.toFloat(), chartTop, gridPaint)
        canvas.drawLine(0f, chartTop + chartHeight / 2f, width.toFloat(), chartTop + chartHeight / 2f, gridPaint)
        canvas.drawLine(0f, chartBottom, width.toFloat(), chartBottom, gridPaint)

        days.forEachIndexed { index, day ->
            val centerX = slotWidth * (index + 0.5f)
            val barWidth = min(dp(23).toFloat(), slotWidth * 0.48f)
            val duration = day.durationMillis.coerceAtLeast(0L)
            if (duration > 0L) {
                val barHeight = max(
                    dp(4).toFloat(),
                    (duration.toDouble() / maxDuration.toDouble() * chartHeight).toFloat()
                ).coerceAtMost(chartHeight)
                val top = chartBottom - barHeight
                val left = centerX - barWidth / 2f
                val right = centerX + barWidth / 2f
                barPaint.color = if (index == days.lastIndex) {
                    Color.parseColor("#A78BFA")
                } else {
                    Color.parseColor("#6D63D9")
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
                canvas.drawText(compactDuration(duration), centerX, valueY, valuePaint)
            }
            canvas.drawText(day.label, centerX, labelTop - labelPaint.fontMetrics.descent, labelPaint)
        }
    }

    private fun compactDuration(durationMillis: Long): String {
        val minutes = durationMillis / 60_000L
        return when {
            minutes >= 60L -> "${minutes / 60L}h"
            minutes > 0L -> "${minutes}m"
            else -> "<1m"
        }
    }

    private fun dp(value: Int): Int = (value * density).toInt()
}
