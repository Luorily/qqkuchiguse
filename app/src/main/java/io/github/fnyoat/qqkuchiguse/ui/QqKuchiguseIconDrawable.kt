/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 仿 QQ 原生设置页（QUI）单色圆角线稿风格的「口癖设置」图标。
 *
 * 与「消息通知」「个性装扮」「通用」保持完全一致的视觉参数：
 *  - 默认固有尺寸 `20dp × 20dp`；
 *  - 线宽按 `24 × 24` 视口下的 `1.85` 比例缩放（在 `20dp` 下约 `1.55dp`），圆头圆角连接；
 *  - 日间 `#1A1A1A`、夜间 `#EBEBF0`，同时完整响应宿主 QUI 的 `ColorFilter` 着色；
 *  - 造型为带圆润猫耳的聊天气泡 + 内部口癖波浪线 `~`。
 */
class QqKuchiguseIconDrawable(
    context: Context,
    sizeDp: Int = 20,
) : Drawable() {

    private val density = context.resources.displayMetrics.density
    private val intrinsicPx = (sizeDp * density).roundToInt().coerceAtLeast(16)

    private val defaultColor: Int = run {
        val isNight = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        if (isNight) 0xFFEBEBF0.toInt() else 0xFF1A1A1A.toInt()
    }

    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = defaultColor
    }

    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = defaultColor
    }

    private val bubblePath = Path()
    private val wavePath = Path()

    override fun getIntrinsicWidth(): Int = intrinsicPx
    override fun getIntrinsicHeight(): Int = intrinsicPx

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return

        val side = min(b.width(), b.height()).toFloat()
        val ox = b.left + (b.width() - side) * 0.5f
        val oy = b.top + (b.height() - side) * 0.5f
        fun sx(v: Float): Float = ox + v / 24f * side
        fun sy(v: Float): Float = oy + v / 24f * side

        val stroke = (side * (1.85f / 24f)).coerceAtLeast(1.5f)
        bubblePaint.strokeWidth = stroke
        bubblePaint.pathEffect = CornerPathEffect(side * (1.35f / 24f))
        wavePaint.strokeWidth = stroke * 0.92f

        // 外轮廓：圆润猫耳聊天气泡（按 24x24 视口与 QQ 原生图标对齐留白）
        bubblePath.reset()
        bubblePath.moveTo(sx(9.5f), sy(6.2f))
        bubblePath.lineTo(sx(14.5f), sy(6.2f))
        // 右猫耳
        bubblePath.lineTo(sx(17.9f), sy(3.4f))
        bubblePath.lineTo(sx(19.9f), sy(7.8f))
        // 右侧弧与右下圆角
        bubblePath.lineTo(sx(20.4f), sy(13.8f))
        bubblePath.quadTo(sx(20.4f), sy(17.8f), sx(16.4f), sy(17.8f))
        // 底边与左下对话小尾巴
        bubblePath.lineTo(sx(10.4f), sy(17.8f))
        bubblePath.lineTo(sx(6.6f), sy(20.4f))
        bubblePath.lineTo(sx(6.9f), sy(17.6f))
        // 左下圆角与左侧弧
        bubblePath.quadTo(sx(3.6f), sy(17.1f), sy(13.8f).let { sx(3.6f) }, sy(13.6f))
        bubblePath.lineTo(sx(4.1f), sy(7.8f))
        // 左猫耳回到顶部桥接
        bubblePath.lineTo(sx(6.1f), sy(3.4f))
        bubblePath.close()

        // 内部口癖波浪符「~」
        wavePath.reset()
        wavePath.moveTo(sx(8.3f), sy(12.5f))
        wavePath.cubicTo(sx(9.7f), sy(10.1f), sx(11.1f), sy(10.3f), sx(12.0f), sy(12.1f))
        wavePath.cubicTo(sx(12.9f), sy(13.9f), sx(14.3f), sy(14.1f), sx(15.7f), sy(11.7f))

        canvas.drawPath(bubblePath, bubblePaint)
        canvas.drawPath(wavePath, wavePaint)
    }

    override fun setAlpha(alpha: Int) {
        bubblePaint.alpha = alpha
        wavePaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        bubblePaint.colorFilter = colorFilter
        wavePaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
