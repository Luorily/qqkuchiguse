/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig
import io.github.fnyoat.qqkuchiguse.ui.SettingsUi

/**
 * Small chart for the sentence-length probability gate. X axis = sentence length
 *  (0..maxLength), Y axis = probability (0..1). Redraw via [setParams].
 */
class LengthCurveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var curveConfig = KuchiguseConfig.DEFAULT
    private val path = Path()
    private val fill = Path()
    private val gridLabels = arrayOf("0%", "25%", "50%", "75%", "100%")
    private val brandColor: Int = SettingsUi.accentColor(context)

    private val axisPaint = Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF8A8A8E.toInt()
        strokeWidth = dpF(1f)
        style = Paint.Style.STROKE
    }
    private val gridPaint = Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x228A8A8E.toInt()
        strokeWidth = dpF(1f)
        style = Paint.Style.STROKE
    }
    private val curvePaint = Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = brandColor
        strokeWidth = dpF(2f)
        style = Paint.Style.STROKE
    }
    private val dotPaint = Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = brandColor
        style = Paint.Style.FILL
    }
    private val labelPaint = Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF8A8A8E.toInt()
        textSize = sp(10)
    }
    private val curveFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(0x28, Color.red(brandColor), Color.green(brandColor), Color.blue(brandColor))
        style = Paint.Style.FILL
    }

    fun setParams(maxLength: Int, gradient: Double) {
        val length = maxLength.coerceAtLeast(0)
        val exponent = if (gradient.isFinite() && gradient > 0) gradient else 1.0
        if (curveConfig.maxLength == length && curveConfig.lengthGradient == exponent) return
        curveConfig = curveConfig.copy(maxLength = length, lengthGradient = exponent)
        invalidate()
    }

    private fun dpF(v: Float): Float = v * resources.displayMetrics.density
    private fun dpI(v: Int): Float = dpF(v.toFloat())
    private fun sp(v: Int): Float = v * resources.displayMetrics.scaledDensity

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = android.view.View.MeasureSpec.getSize(widthMeasureSpec)
        val h = dpI(120)
        setMeasuredDimension(w, h.toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val padL = dpI(6)
        val padR = dpI(6)
        val padT = dpI(10)
        val padB = dpI(18)
        val plotW = w - padL - padR
        val plotH = h - padT - padB

        val alpha = if (isEnabled) 1f else 0.4f
        val a = (255 * alpha).toInt()

        axisPaint.alpha = a
        gridPaint.alpha = a
        curvePaint.alpha = a
        dotPaint.alpha = a
        labelPaint.alpha = a
        curveFill.alpha = (0x33 * alpha).toInt()

        val maxLength = curveConfig.maxLength
        fun yOf(p: Double): Float = padT + ((1.0 - p.coerceIn(0.0, 1.0)) * plotH).toFloat()

        // gridlines at y = 100%, 75%, 50%, 25%, 0%
        for (i in gridLabels.indices) {
            val gy = yOf(i / 4.0)
            canvas.drawLine(padL, gy, w - padR, gy, if (i == 0 || i == 4) axisPaint else gridPaint)
            canvas.drawText(
                gridLabels[i], w - padR, gy - dpI(3),
                labelPaint.apply { textAlign = Paint.Align.RIGHT }
            )
        }
        // x axis line
        canvas.drawLine(padL, yOf(0.0), w - padR, yOf(0.0), axisPaint)

        if (maxLength == 0) {
            canvas.drawText(
                "off", padL, padT + dpI(12),
                labelPaint.apply { textAlign = Paint.Align.LEFT }
            )
            return
        }

        path.rewind()
        fill.rewind()
        fill.moveTo(padL, yOf(1.0))
        // 每个横向像素最多采一个区间，保留真实句长与两个端点。
        val steps = minOf(maxLength, plotW.toInt().coerceAtLeast(1))
        val dotRadius = dpI(2)
        for (i in 0..steps) {
            val len = (i.toLong() * maxLength / steps).toInt()
            val x = padL + len.toFloat() / maxLength * plotW
            val y = yOf(curveConfig.lengthProbability(len))
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            fill.lineTo(x, y)
            canvas.drawCircle(x, y, dotRadius, dotPaint)
        }
        fill.lineTo(w - padR, yOf(0.0))
        fill.lineTo(padL, yOf(0.0))
        fill.close()
        canvas.drawPath(fill, curveFill)
        canvas.drawPath(path, curvePaint)

        canvas.drawText(
            "0", padL, h - dpI(3),
            labelPaint.apply { textAlign = Paint.Align.LEFT }
        )
        canvas.drawText(
            maxLength.toString(), w - padR, h - dpI(3),
            labelPaint.apply { textAlign = Paint.Align.RIGHT }
        )
    }
}
