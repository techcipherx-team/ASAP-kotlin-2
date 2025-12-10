package com.xiaomi.getapps.signature.asap.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

class CircularProgressView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    private val rect = RectF()
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var strokePx = dp(6f)
    private var progress = 0
    private var max = 100

    init {
        trackPaint.color = 0xFFEEEEEE.toInt()
        progressPaint.color = 0xFFFF007A.toInt()
        trackPaint.strokeWidth = strokePx
        progressPaint.strokeWidth = strokePx
        trackPaint.strokeCap = Paint.Cap.ROUND
        progressPaint.strokeCap = Paint.Cap.ROUND
    }

    fun setStrokeWidthDp(v: Float) {
        strokePx = dp(v)
        trackPaint.strokeWidth = strokePx
        progressPaint.strokeWidth = strokePx
        invalidate()
    }

    fun setColors(progressColor: Int, trackColor: Int) {
        progressPaint.color = progressColor
        trackPaint.color = trackColor
        invalidate()
    }

    fun setMax(m: Int) {
        max = if (m <= 0) 1 else m
        invalidate()
    }

    fun setProgress(p: Int) {
        progress = p.coerceIn(0, max)
        invalidate()
    }

    fun getProgress(): Int = progress

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = (minOf(w, h) - strokePx) / 2f
        val cx = w / 2f
        val cy = h / 2f
        rect.set(cx - r, cy - r, cx + r, cy + r)
        canvas.drawArc(rect, -90f, 360f, false, trackPaint)
        val sweep = 360f * progress / max.toFloat()
        canvas.drawArc(rect, -90f, sweep, false, progressPaint)
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
}
