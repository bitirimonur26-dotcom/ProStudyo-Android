package com.muphem.prostudyo.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class WaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val barCount = 76
    private val amplitudes = FloatArray(barCount) { 0.25f }
    private var pinFractions: FloatArray = FloatArray(0)

    private var progress: Float = 0f
    private var loopStartFraction: Float? = null
    private var loopEndFraction: Float? = null
    private var showDbGrid: Boolean = true

    var onSeekListener: ((fraction: Float) -> Unit)? = null

    private val playedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E53935")
        strokeCap = Paint.Cap.ROUND
    }
    private val unplayedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3E4659")
        strokeCap = Paint.Cap.ROUND
    }
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF5252")
        strokeWidth = 3f
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#242A38")
        strokeWidth = 1f
    }
    private val loopPaint = Paint().apply {
        color = Color.parseColor("#33FFB300")
    }
    private val pinLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFB300")
        strokeWidth = 2f
    }
    private val pinDiamondPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFB300")
        style = Paint.Style.FILL
    }
    private val diamondPath = Path()
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7A8399")
        textSize = 15f
    }

    init {
        generateSeededWaveform(101L)
    }

    fun setRealWaveform(peaks: FloatArray) {
        val count = min(barCount, peaks.size)
        for (i in 0 until count) {
            amplitudes[i] = peaks[i].coerceIn(0.14f, 1.0f)
        }
        invalidate()
    }

    fun generateSeededWaveform(seed: Long) {
        var x = seed xor 0x5DEECE66DL
        for (i in 0 until barCount) {
            x = (x * 1103515245L + 12345L) and 0x7FFFFFFFL
            val rnd = (x % 1000L) / 1000f
            val envelope = 0.35f + 0.65f * abs(sin(i * 0.22 + (seed % 7))).toFloat()
            amplitudes[i] = (0.18f + rnd * 0.82f * envelope).coerceIn(0.15f, 1.0f)
        }
        invalidate()
    }

    fun getCurrentAmplitude(): Float {
        val idx = (progress * (barCount - 1)).toInt().coerceIn(0, barCount - 1)
        return amplitudes[idx]
    }

    fun setProgress(fraction: Float) {
        progress = fraction.coerceIn(0f, 1f)
        invalidate()
    }

    fun setAbLoop(startFraction: Float?, endFraction: Float?) {
        loopStartFraction = startFraction?.coerceIn(0f, 1f)
        loopEndFraction = endFraction?.coerceIn(0f, 1f)
        invalidate()
    }

    fun setPinFractions(fractions: FloatArray) {
        pinFractions = fractions
        invalidate()
    }

    fun setExpandedMode(expanded: Boolean) {
        showDbGrid = expanded
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val leftMargin = if (showDbGrid) 42f else 6f
        val drawWidth = max(10f, w - leftMargin - 6f)
        val centerY = h * 0.5f

        if (showDbGrid && h >= 56f) {
            val levels = arrayOf("0 dB" to 0.14f, "-12" to 0.50f, "-36" to 0.86f)
            for ((label, frac) in levels) {
                val y = h * frac
                canvas.drawLine(leftMargin, y, w - 6f, y, gridPaint)
                canvas.drawText(label, 2f, y + 5f, labelPaint)
            }
        }

        val ls = loopStartFraction
        val le = loopEndFraction
        if (ls != null && le != null && le > ls) {
            val x1 = leftMargin + drawWidth * ls
            val x2 = leftMargin + drawWidth * le
            canvas.drawRect(x1, 2f, x2, h - 2f, loopPaint)
        }

        val step = drawWidth / barCount
        val strokeW = max(2f, step * 0.52f)
        playedPaint.strokeWidth = strokeW
        unplayedPaint.strokeWidth = strokeW

        val maxBarHalf = (h * 0.42f)
        val playedIndex = (progress * barCount).toInt()

        for (i in 0 until barCount) {
            val cx = leftMargin + i * step + step * 0.5f
            val halfH = max(3f, amplitudes[i] * maxBarHalf)
            val paint = if (i <= playedIndex) playedPaint else unplayedPaint
            canvas.drawLine(cx, centerY - halfH, cx, centerY + halfH, paint)
        }

        // Amber dikey iğne (Pin) işaretçileri + üst elmas nokta
        for (pf in pinFractions) {
            val px = leftMargin + drawWidth * pf.coerceIn(0f, 1f)
            canvas.drawLine(px, 8f, px, h - 2f, pinLinePaint)
            diamondPath.reset()
            diamondPath.moveTo(px, 1f)
            diamondPath.lineTo(px + 5f, 6f)
            diamondPath.lineTo(px, 11f)
            diamondPath.lineTo(px - 5f, 6f)
            diamondPath.close()
            canvas.drawPath(diamondPath, pinDiamondPaint)
        }

        val cursorX = leftMargin + drawWidth * progress
        canvas.drawLine(cursorX, 2f, cursorX, h - 2f, cursorPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
            val leftMargin = if (showDbGrid) 42f else 6f
            val drawWidth = max(10f, width.toFloat() - leftMargin - 6f)
            val frac = min(1f, max(0f, (event.x - leftMargin) / drawWidth))
            progress = frac
            invalidate()
            onSeekListener?.invoke(frac)
            return true
        }
        return super.onTouchEvent(event)
    }
}
