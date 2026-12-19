/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
/*
 * qq-kuchiguse - 统计页的柱状图与日历热力网格（自绘 View）。
 *
 * SPDX-License-Identifier: MPL-2.0
 */

package io.github.fnyoat.qqkuchiguse

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import io.github.fnyoat.qqkuchiguse.ui.SettingsUi

/** 从上游 v2.0 的绘图组件移植，沿用本分支的 QQ 主题和夜间模式。 */
internal class ChartColors(ctx: Context) {
    val primary = SettingsUi.accentColor(ctx)
    val onPrimary = SettingsUi.foregroundOn(primary)
    val onSurface = SettingsUi.color(ctx, R.color.text_primary)
    val onSurfaceVariant = SettingsUi.color(ctx, R.color.text_secondary)
    val outline = SettingsUi.color(ctx, R.color.border_subtle)
    val outlineVariant = SettingsUi.color(ctx, R.color.divider)
    val surfaceContainerHighest = SettingsUi.color(ctx, R.color.surface_subtle)
}

/** 24 小时或近七日的分布。标签和峰值只在数据更新时计算。 */
internal class StatsBarView(context: Context) : View(context) {
    private var values = LongArray(0)
    private var labels = emptyList<String>()
    private var palette: ChartColors? = null

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9f * resources.displayMetrics.scaledDensity
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9f * resources.displayMetrics.scaledDensity
    }

    /** 复用的柱子矩形，见 [onDraw]。 */
    private val barRect = RectF()

    private var maximum = 0L
    private var yTicks = emptyList<String>()
    private var valueText = emptyList<String>()

    fun setData(data: LongArray, c: ChartColors, captions: List<String> = List(24) { "${it}时" }) {
        require(data.size == captions.size && data.isNotEmpty())
        values = data
        labels = captions
        palette = c
        maximum = (data.maxOrNull() ?: 0L).coerceAtLeast(4)
        maximum += (4 - maximum % 4) % 4
        yTicks = List(5) { (maximum / 4 * it).toString() }
        valueText = values.map { it.toString() }
        contentDescription = captions.indices.joinToString("，") { "${captions[it]} ${values[it]} 条" }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wantedH = (140f * resources.displayMetrics.density).toInt()
        setMeasuredDimension(
            resolveSize(
                MeasureSpec.getSize(widthMeasureSpec),
                widthMeasureSpec,
            ),
            resolveSize(wantedH, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val c = palette ?: return
        val d = resources.displayMetrics.density

        val padL = 30f * d
        val padR = 4f * d
        val padT = 14f * d
        val padB = 30f * d
        val plotL = padL
        val plotR = width - padR
        val plotT = padT
        val plotB = height - padB
        val plotW = plotR - plotL
        val plotH = plotB - plotT
        if (plotW <= 0 || plotH <= 0) return

        val max = maximum
        val slot = plotW / values.size

        gridPaint.color = c.outlineVariant
        labelPaint.color = c.onSurfaceVariant
        labelPaint.textAlign = Paint.Align.RIGHT
        for (step in 1..4) {
            val y = plotB - plotH * step / 4f
            canvas.drawLine(plotL, y, plotR, y, gridPaint)
            canvas.drawText(yTicks[step], plotL - 4f * d, y + 3f * d, labelPaint)
        }
        gridPaint.color = c.outline
        canvas.drawLine(plotL, plotB, plotR, plotB, gridPaint)
        canvas.drawText("0", plotL - 4f * d, plotB + 3f * d, labelPaint)

        // 柱子
        val barW = slot * 0.62f
        valuePaint.color = c.onSurface
        valuePaint.textAlign = Paint.Align.CENTER
        for (h in values.indices) {
            val v = values[h]
            val cx = plotL + slot * (h + 0.5f)
            val barH = if (v <= 0L) 0f else (plotH * (v.toFloat() / max)).coerceAtLeast(2f * d)
            if (barH > 0f) {
                // 非峰值柱子半透明：0x99 = 60% 不透明度，峰值柱子保持全色。
                barPaint.color = if (v == max) c.primary else withAlphaLocal(c.primary, 0x99)
                // 复用同一个 RectF：每帧 new 24 个矩形纯属给 GC 添活。
                barRect.set(cx - barW / 2f, plotB - barH, cx + barW / 2f, plotB)
                val r = minOf(3f * d, barW / 2f, barH)
                canvas.drawRoundRect(barRect, r, r, barPaint)
                // 柱顶数值：柱太矮就不标，免得压到基线上
                if (barH > 18f * d && valuePaint.measureText(valueText[h]) < slot) {
                    canvas.drawText(valueText[h], cx, plotB - barH - 4f * d, valuePaint)
                }
            }
        }

        // 小时图每三小时标一次，每日图标出每一天。
        labelPaint.textAlign = Paint.Align.CENTER
        labelPaint.color = c.onSurfaceVariant
        for (h in values.indices step (if (values.size == 24) 3 else 1)) {
            val cx = plotL + slot * (h + 0.5f)
            canvas.drawText(labels[h], cx, plotB + 13f * d, labelPaint)
        }
    }

    private fun withAlphaLocal(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha shl 24)
}

/**
 * 近 30 天日历热力网格：7 列对齐到星期，格子颜色深浅表示当日消息数。
 *
 * 日期来源是 `YYYY-MM-DD`，按实际日期算出星期几再排进对应列，不会因为缺天而错位。
 */
internal class CalendarGridView(context: Context) : View(context) {

    private var days: List<Pair<String, Long>> = emptyList()
    private var palette: ChartColors? = null

    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val weekPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val weekNames = arrayOf("一", "二", "三", "四", "五", "六", "日")

    private val cellRect = RectF()
    private var maxCount = 0L
    private var firstDow = 0
    private var labels = emptyList<String>()

    fun setData(data: List<Pair<String, Long>>, c: ChartColors) {
        days = data
        palette = c
        maxCount = data.maxOfOrNull { it.second } ?: 0L
        firstDow = if (data.isEmpty()) 0 else {
            val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).parse(data.first().first)!!
            val calendar = java.util.Calendar.getInstance().apply { time = date }
            (calendar.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7
        }
        labels = data.map { it.first.substring(8).trimStart('0') }
        contentDescription = data.joinToString("，") { "${it.first} ${it.second} 条" }
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val cell = (w / 7f)
        val rows = if (days.isEmpty()) 1 else {
            (firstDow + days.size + 6) / 7
        }
        val wantedH = (18f * d + rows * (cell + 3f * d)).toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(wantedH, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val c = palette ?: return
        val d = resources.displayMetrics.density
        val cellW = width / 7f
        val headerH = 14f * d
        val gap = 3f * d
        val max = maxCount

        weekPaint.color = c.onSurfaceVariant
        for (column in 0 until 7) {
            canvas.drawText(weekNames[column], cellW * (column + 0.5f), headerH - 3f * d, weekPaint)
        }

        // 没有日期数据时同样只留星期表头，不画占位文字。
        if (days.isEmpty()) return

        days.forEachIndexed { index, (_, count) ->
            val slot = firstDow + index
            val row = slot / 7
            val column = slot % 7
            val left = cellW * column + gap / 2f
            val top = headerH + row * (cellW + gap) + gap / 2f
            // 复用同一个矩形：30 个格子每帧 new 30 个 RectF 没必要。
            val rect = cellRect.apply { set(left, top, left + cellW - gap, top + cellW - gap) }
            val v = if (max > 0) count.toFloat() / max else 0f
            cellPaint.color = when {
                count <= 0L -> c.surfaceContainerHighest
                v < 0.25f -> withAlphaLocal(c.primary, 0x40)
                v < 0.5f -> withAlphaLocal(c.primary, 0x73)
                v < 0.75f -> withAlphaLocal(c.primary, 0xA6)
                else -> c.primary
            }
            val r = 4f * d
            canvas.drawRoundRect(rect, r, r, cellPaint)
            textPaint.color = if (v >= 0.5f) c.onPrimary else c.onSurfaceVariant
            canvas.drawText(
                labels[index],
                rect.centerX(),
                rect.centerY() + 3f * d,
                textPaint,
            )
        }
    }

    private fun withAlphaLocal(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha shl 24)
}
