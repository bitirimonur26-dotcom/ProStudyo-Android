package com.muphem.prostudyo.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/**
 * Canlı Stereo L/R Stüdyo VU Metre (sıfır bellek tahsisli onDraw).
 */
class VuMeterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val segments = 16
    private var leftLevel = 0f
    private var rightLevel = 0f

    private val offPaint = Paint().apply { color = Color.parseColor("#242A38") }
    private val greenPaint = Paint().apply { color = Color.parseColor("#2ECC71") }
    private val amberPaint = Paint().apply { color = Color.parseColor("#FFB300") }
    private val redPaint = Paint().apply { color = Color.parseColor("#E53935") }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7A8399")
        textSize = 16f
        textAlign = Paint.Align.CENTER
    }

    fun updateLevels(left: Float, right: Float) {
        leftLevel = (leftLevel * 0.55f + left.coerceIn(0f, 1f) * 0.45f)
        rightLevel = (rightLevel * 0.55f + right.coerceIn(0f, 1f) * 0.45f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 20f) return

        val meterHeight = h - 18f
        val gap = 3f
        val barW = (w - 6f) * 0.5f
        val segH = (meterHeight - (segments - 1) * gap) / segments

        drawChannel(canvas, 1f, barW, meterHeight, segH, gap, leftLevel)
        drawChannel(canvas, barW + 5f, barW, meterHeight, segH, gap, rightLevel)

        canvas.drawText("L", 1f + barW * 0.5f, h - 2f, labelPaint)
        canvas.drawText("R", barW + 5f + barW * 0.5f, h - 2f, labelPaint)
    }

    private fun drawChannel(
        canvas: Canvas,
        x: Float,
        barW: Float,
        meterH: Float,
        segH: Float,
        gap: Float,
        level: Float
    ) {
        val litCount = (level * segments).toInt()
        for (i in 0 until segments) {
            val bottom = meterH - i * (segH + gap)
            val top = bottom - segH
            val paint = if (i < litCount) {
                when {
                    i >= segments - 3 -> redPaint
                    i >= segments - 6 -> amberPaint
                    else -> greenPaint
                }
            } else {
                offPaint
            }
            canvas.drawRect(x, top, x + barW, bottom, paint)
        }
    }
}
