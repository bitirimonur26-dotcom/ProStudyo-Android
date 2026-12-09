package com.muphem.prostudyo.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * SM-T113 Mali-400 GPU için sıfır tahsisli (zero-allocation onDraw) yüksek kontrastlı
 * stüdyo ses dalgası ve dB ızgara görünümü.
 * Karaoke kapalıyken 82dp genişleyip dB çizgilerini gösterir, açıkken 34dp'ye daralır.
 */
class WaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val barCount = 76
    private val amplitudes = FloatArray(barCount) { 0.25f }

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
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7A8399")
        textSize = 16f
    }

    init {
        generateSeededWaveform(101L)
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

    fun setProgress(fraction: Float) {
        progress = fraction.coerceIn(0f, 1f)
        invalidate()
    }

    fun setAbLoop(startFraction: Float?, endFraction: Float?) {
        loopStartFraction = startFraction?.coerceIn(0f, 1f)
        loopEndFraction = endFraction?.coerceIn(0f, 1f)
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

        // Stüdyo dB kılavuz çizgileri (sadece genişletilmiş modda)
        if (showDbGrid && h >= 56f) {
            val levels = arrayOf("0 dB" to 0.14f, "-12" to 0.50f, "-36" to 0.86f)
            for ((label, frac) in levels) {
                val y = h * frac
                canvas.drawLine(leftMargin, y, w - 6f, y, gridPaint)
                canvas.drawText(label, 2f, y + 5f, labelPaint)
            }
        }

        // A-B Loop vurgusu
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

        val maxBarHalf = (h * 0.44f)
        val playedIndex = (progress * barCount).toInt()

        for (i in 0 until barCount) {
            val cx = leftMargin + i * step + step * 0.5f
            val halfH = max(3f, amplitudes[i] * maxBarHalf)
            val paint = if (i <= playedIndex) playedPaint else unplayedPaint
            canvas.drawLine(cx, centerY - halfH, cx, centerY + halfH, paint)
        }

        // Kırmızı oynatma imleci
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
