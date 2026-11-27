/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.ui

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import io.github.fnyoat.qqkuchiguse.R
import kotlin.math.roundToInt

/**
 * 自适应自动换行的流式标签容器（零 AndroidX 依赖，供语气词标签云、测试快捷短句等使用）。
 */
class FlowLayout(
    context: Context,
    private val hGapPx: Int = 0,
    private val vGapPx: Int = 0,
) : ViewGroup(context) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val maxLineWidth = if (widthMode == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else widthSize - paddingLeft - paddingRight

        var lineWidth = 0
        var lineHeight = 0
        var totalHeight = paddingTop + paddingBottom
        var maxUsedWidth = 0

        val childWSpec = if (widthMode == MeasureSpec.UNSPECIFIED) {
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        } else {
            MeasureSpec.makeMeasureSpec(maxLineWidth.coerceAtLeast(0), MeasureSpec.AT_MOST)
        }
        val childHSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            child.measure(childWSpec, childHSpec)
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            if (lineWidth > 0 && lineWidth + hGapPx + cw > maxLineWidth) {
                totalHeight += lineHeight + vGapPx
                if (lineWidth > maxUsedWidth) maxUsedWidth = lineWidth
                lineWidth = cw
                lineHeight = ch
            } else {
                lineWidth = if (lineWidth == 0) cw else lineWidth + hGapPx + cw
                if (ch > lineHeight) lineHeight = ch
            }
        }
        if (lineHeight > 0) {
            totalHeight += lineHeight
            if (lineWidth > maxUsedWidth) maxUsedWidth = lineWidth
        }

        val finalW = if (widthMode == MeasureSpec.EXACTLY) widthSize else (maxUsedWidth + paddingLeft + paddingRight)
        val finalH = resolveSize(totalHeight, heightMeasureSpec)
        setMeasuredDimension(finalW, finalH)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxRight = (r - l) - paddingRight
        var x = paddingLeft
        var y = paddingTop
        var lineHeight = 0

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            if (x > paddingLeft && x + cw > maxRight) {
                x = paddingLeft
                y += lineHeight + vGapPx
                lineHeight = 0
            }
            child.layout(x, y, x + cw, y + ch)
            x += cw + hGapPx
            if (ch > lineHeight) lineHeight = ch
        }
    }
}

/**
 * QWish / Material 3 / QUI 风格设置界面公共组件库。
 *
 * 全部采用原生 View + [GradientDrawable] 动态绘制，无需 AppCompat / Material 依赖，
 * 确保在 QQ 宿主进程内通过 ActProxy 启动时零资源属性冲突、体积极致轻量。
 */
object SettingsUi {

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).roundToInt()

    fun color(ctx: Context, resId: Int): Int = ctx.resources.getColor(resId, ctx.theme)

    /** 为顶栏自动适配系统状态栏高度（兼容刘海屏、挖孔屏与沉浸式窗口）。 */
    fun applyStatusBarPadding(activity: Activity, topBar: View, baseTopDp: Int = 10) {
        val baseTop = dp(activity, baseTopDp)
        val fallbackInset = runCatching {
            val id = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
            if (id != 0) activity.resources.getDimensionPixelSize(id) else 0
        }.getOrDefault(0)
        topBar.setPadding(topBar.paddingLeft, baseTop + fallbackInset, topBar.paddingRight, topBar.paddingBottom)

        topBar.setOnApplyWindowInsetsListener { v, insets ->
            val topInset = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(WindowInsets.Type.statusBars()).top
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetTop
            }
            val effective = if (topInset > 0) topInset else fallbackInset
            v.setPadding(v.paddingLeft, baseTop + effective, v.paddingRight, v.paddingBottom)
            insets
        }
    }

    /** 构建现代页面顶栏：左侧返回按钮、中间主副标题、右侧可选操作胶囊。 */
    fun buildTopBar(
        activity: Activity,
        titleText: String,
        badgeText: String? = null,
        actionText: String? = null,
        onAction: (() -> Unit)? = null,
    ): LinearLayout {
        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(color(activity, R.color.card))
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 14), dp(activity, 10))
            elevation = dp(activity, 2).toFloat()
        }
        applyStatusBarPadding(activity, bar, baseTopDp = 8)

        val backBtn = TextView(activity).apply {
            text = "‹"
            textSize = 26f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(color(activity, R.color.text_primary))
            background = pressableBg(
                normalColor = Color.TRANSPARENT,
                pressedColor = color(activity, R.color.surface_subtle),
                radiusPx = dp(activity, 18).toFloat(),
            )
            setOnClickListener { activity.finish() }
        }
        bar.addView(backBtn, LinearLayout.LayoutParams(dp(activity, 36), dp(activity, 36)).apply {
            rightMargin = dp(activity, 6)
        })

        val titleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(activity).apply {
            text = titleText
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(color(activity, R.color.text_primary))
        })
        if (!badgeText.isNullOrEmpty()) {
            titleRow.addView(TextView(activity).apply {
                text = badgeText
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(color(activity, R.color.accent))
                setPadding(dp(activity, 7), dp(activity, 2), dp(activity, 7), dp(activity, 2))
                background = roundedBg(color(activity, R.color.accent_wash), dp(activity, 99).toFloat())
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = dp(activity, 8)
            })
        }
        bar.addView(titleRow, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        if (actionText != null && onAction != null) {
            val actionBtn = TextView(activity).apply {
                text = actionText
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(dp(activity, 14), dp(activity, 7), dp(activity, 14), dp(activity, 7))
                background = pressableBg(
                    normalColor = color(activity, R.color.accent),
                    pressedColor = blendAlpha(color(activity, R.color.accent), 0.8f),
                    radiusPx = dp(activity, 99).toFloat(),
                )
                setOnClickListener { onAction() }
            }
            bar.addView(actionBtn)
        }
        return bar
    }

    /** 分组标题（卡片上方的小字分类标签）。 */
    fun sectionHeader(ctx: Context, title: String): TextView = TextView(ctx).apply {
        text = title
        textSize = 12.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(color(ctx, R.color.text_secondary))
        setPadding(dp(ctx, 4), dp(ctx, 14), dp(ctx, 4), dp(ctx, 6))
    }

    /** QWish 风格圆角分组大卡片。 */
    fun groupCard(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(ctx, 16).toFloat()
            setColor(color(ctx, R.color.card))
            setStroke(1, color(ctx, R.color.border_subtle))
        }
    }

    /** 卡片内部的列表子卡片（如单条口癖、单条替换词）。 */
    fun subItemCard(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10))
        background = pressableBg(
            normalColor = color(ctx, R.color.surface_subtle),
            pressedColor = color(ctx, R.color.accent_wash),
            radiusPx = dp(ctx, 12).toFloat(),
        )
    }

    /** 卡片内细分割线。 */
    fun cardDivider(ctx: Context): View = View(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
            topMargin = dp(ctx, 10)
            bottomMargin = dp(ctx, 10)
        }
        setBackgroundColor(color(ctx, R.color.divider))
    }

    /** 现代胶囊形 Switch（统一在各 Android 版本与 ROM 下的视觉效果）。 */
    fun pillSwitch(ctx: Context, checked: Boolean = false): Switch {
        val onColor = color(ctx, R.color.accent)
        val offTrack = color(ctx, R.color.divider)
        val thumbSize = dp(ctx, 22)
        val trackW = dp(ctx, 44)
        val trackH = dp(ctx, 26)

        fun thumb(isOn: Boolean) = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (isOn) Color.WHITE else 0xFFF8F9FA.toInt())
            setSize(thumbSize, thumbSize)
            setStroke(dp(ctx, 2), Color.TRANSPARENT)
        }

        fun track(isOn: Boolean) = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(ctx, 13).toFloat()
            setColor(if (isOn) onColor else offTrack)
            setSize(trackW, trackH)
        }

        return Switch(ctx).apply {
            text = ""
            textOn = ""
            textOff = ""
            showText = false
            isChecked = checked
            thumbDrawable = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_checked), thumb(true))
                addState(intArrayOf(), thumb(false))
            }
            trackDrawable = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_checked), track(true))
                addState(intArrayOf(), track(false))
            }
        }
    }

    /** 带主标题 + 说明副标题 + 右侧胶囊开关的标准设置行。返回 `(整行视图, Switch实例)`。 */
    fun switchItemRow(
        ctx: Context,
        title: String,
        subtitle: String? = null,
        initial: Boolean = false,
        onToggle: ((Boolean) -> Unit)? = null,
    ): Pair<LinearLayout, Switch> {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 4))
        }
        val textCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, dp(ctx, 12), 0)
        }
        textCol.addView(TextView(ctx).apply {
            text = title
            textSize = 15f
            setTextColor(color(ctx, R.color.text_primary))
        })
        if (!subtitle.isNullOrEmpty()) {
            textCol.addView(TextView(ctx).apply {
                text = subtitle
                textSize = 12f
                setTextColor(color(ctx, R.color.text_secondary))
                setPadding(0, dp(ctx, 2), 0, 0)
            })
        }
        val sw = pillSwitch(ctx, initial)
        if (onToggle != null) {
            sw.setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }
        row.setOnClickListener { sw.isChecked = !sw.isChecked }
        row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(sw, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return row to sw
    }

    /** 分段单选胶囊栏（替代传统丑陋的 RadioGroup / Spinner）。返回刷新选中态的函数 `(Int) -> Unit`。 */
    fun segmentedBar(
        ctx: Context,
        labels: List<String>,
        initialIndex: Int,
        onSelect: (Int) -> Unit,
    ): Pair<LinearLayout, (Int) -> Unit> {
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(ctx, 3), dp(ctx, 3), dp(ctx, 3), dp(ctx, 3))
            background = roundedBg(color(ctx, R.color.surface_subtle), dp(ctx, 11).toFloat())
        }
        val tabs = ArrayList<TextView>(labels.size)
        var currentIdx = initialIndex.coerceIn(0, (labels.size - 1).coerceAtLeast(0))

        fun applySelection(selectedIdx: Int) {
            currentIdx = selectedIdx
            for (i in tabs.indices) {
                val active = i == selectedIdx
                val tv = tabs[i]
                tv.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                tv.setTextColor(
                    if (active) color(ctx, R.color.accent) else color(ctx, R.color.text_secondary),
                )
                tv.background = if (active) {
                    GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(ctx, 8).toFloat()
                        setColor(color(ctx, R.color.card))
                        setStroke(1, color(ctx, R.color.border_subtle))
                    }
                } else {
                    null
                }
            }
        }

        for (i in labels.indices) {
            val tv = TextView(ctx).apply {
                text = labels[i]
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(ctx, 8), dp(ctx, 8), dp(ctx, 8), dp(ctx, 8))
                setOnClickListener {
                    if (currentIdx != i) {
                        applySelection(i)
                        onSelect(i)
                    }
                }
            }
            tabs.add(tv)
            bar.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        applySelection(currentIdx)
        return bar to ::applySelection
    }

    /** 现代圆角输入框。 */
    fun styledInput(
        ctx: Context,
        singleLine: Boolean = true,
        inputTypeFlags: Int = android.text.InputType.TYPE_CLASS_TEXT,
        hintText: String? = null,
    ): EditText = EditText(ctx).apply {
        textSize = 14.5f
        setTextColor(color(ctx, R.color.text_primary))
        setHintTextColor(color(ctx, R.color.text_secondary))
        if (hintText != null) hint = hintText
        if (singleLine) {
            isSingleLine = true
            inputType = inputTypeFlags
        } else {
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
        }
        setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(ctx, 10).toFloat()
            setColor(color(ctx, R.color.surface_subtle))
            setStroke(1, color(ctx, R.color.border_subtle))
        }
    }

    /** 主色/次色圆角动作按钮。 */
    fun actionButton(
        ctx: Context,
        label: String,
        filled: Boolean = true,
        danger: Boolean = false,
        onClick: () -> Unit,
    ): TextView {
        val bgNormal = when {
            danger -> color(ctx, R.color.danger_wash)
            filled -> color(ctx, R.color.accent)
            else -> color(ctx, R.color.accent_wash)
        }
        val fgColor = when {
            danger -> color(ctx, R.color.danger)
            filled -> Color.WHITE
            else -> color(ctx, R.color.accent)
        }
        return TextView(ctx).apply {
            text = label
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(fgColor)
            setPadding(dp(ctx, 14), dp(ctx, 11), dp(ctx, 14), dp(ctx, 11))
            background = pressableBg(
                normalColor = bgNormal,
                pressedColor = blendAlpha(bgNormal, 0.75f),
                radiusPx = dp(ctx, 11).toFloat(),
            )
            setOnClickListener { onClick() }
        }
    }

    /** 可点击跳转/弹窗的导航行（左侧标题+副标题，右侧状态值 + 箭头）。 */
    fun navRow(
        ctx: Context,
        title: String,
        subtitle: String? = null,
        rightValue: String = "",
        danger: Boolean = false,
        onClick: () -> Unit,
    ): Pair<LinearLayout, TextView> {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 8), dp(ctx, 4), dp(ctx, 8))
            background = pressableBg(
                normalColor = Color.TRANSPARENT,
                pressedColor = color(ctx, R.color.surface_subtle),
                radiusPx = dp(ctx, 10).toFloat(),
            )
            setOnClickListener { onClick() }
        }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, dp(ctx, 10), 0)
        }
        col.addView(TextView(ctx).apply {
            text = title
            textSize = 15f
            setTextColor(color(ctx, if (danger) R.color.danger else R.color.text_primary))
        })
        if (!subtitle.isNullOrEmpty()) {
            col.addView(TextView(ctx).apply {
                text = subtitle
                textSize = 12f
                setTextColor(color(ctx, R.color.text_secondary))
                setPadding(0, dp(ctx, 2), 0, 0)
            })
        }
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val valueTv = TextView(ctx).apply {
            text = rightValue
            textSize = 13f
            setTextColor(color(ctx, R.color.text_secondary))
            setPadding(0, 0, dp(ctx, 4), 0)
        }
        row.addView(valueTv)
        row.addView(TextView(ctx).apply {
            text = "›"
            textSize = 18f
            setTextColor(color(ctx, R.color.text_secondary))
        })
        return row to valueTv
    }

    /** 圆角小胶囊标签（用于语气词标签、预设测试短句标签）。 */
    fun chipView(
        ctx: Context,
        label: String,
        accentStyle: Boolean = false,
        onClick: () -> Unit,
    ): TextView = TextView(ctx).apply {
        text = label
        textSize = 13f
        if (accentStyle) typeface = Typeface.DEFAULT_BOLD
        setTextColor(color(ctx, if (accentStyle) R.color.accent else R.color.text_primary))
        setPadding(dp(ctx, 11), dp(ctx, 6), dp(ctx, 11), dp(ctx, 6))
        background = pressableBg(
            normalColor = color(ctx, if (accentStyle) R.color.accent_wash else R.color.surface_subtle),
            pressedColor = color(ctx, R.color.accent_wash),
            radiusPx = dp(ctx, 99).toFloat(),
            strokeColor = color(ctx, if (accentStyle) R.color.accent_wash else R.color.border_subtle),
        )
        setOnClickListener { onClick() }
    }

    fun roundedBg(fillColor: Int, radiusPx: Float, strokeColor: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fillColor)
            if (strokeColor != 0) setStroke(1, strokeColor)
        }

    fun pressableBg(
        normalColor: Int,
        pressedColor: Int,
        radiusPx: Float,
        strokeColor: Int = 0,
    ): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), roundedBg(pressedColor, radiusPx, strokeColor))
        addState(intArrayOf(), roundedBg(normalColor, radiusPx, strokeColor))
    }

    private fun blendAlpha(c: Int, factor: Float): Int {
        val a = ((Color.alpha(c) * factor).roundToInt()).coerceIn(0, 255)
        return Color.argb(a, Color.red(c), Color.green(c), Color.blue(c))
    }
}
