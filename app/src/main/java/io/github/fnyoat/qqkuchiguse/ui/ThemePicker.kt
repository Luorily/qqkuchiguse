/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import io.github.fnyoat.qqkuchiguse.R
import java.util.Locale

/** 自定义颜色只作用于模块页面及悬浮球，0 表示继续跟随 QQ。 */
internal object ThemePicker {
    private val colors = listOf(
        "#0083E8", "#6658D3", "#9854CB", "#D34D8D", "#D64F58",
        "#C66625", "#A37A15", "#398856", "#008981", "#48657E",
    )
    private val hex = Regex("#?[a-fA-F0-9]{6}")

    fun label(color: Int): String = if (color == 0) "跟随 QQ"
        else String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF)

    fun show(ctx: Activity, current: Int, onApply: (Int) -> Unit) {
        fun dp(v: Int) = SettingsUi.dp(ctx, v)
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        val preview = TextView(ctx).apply {
            gravity = Gravity.CENTER
            textSize = 16f
        }
        val input = SettingsUi.styledInput(ctx, hintText = "#RRGGBB")
        column.addView(preview, LinearLayout.LayoutParams(MATCH_PARENT, dp(52)).apply { bottomMargin = dp(12) })
        for (row in colors.chunked(5)) {
            val line = LinearLayout(ctx)
            for (value in row) {
                line.addView(TextView(ctx).apply {
                    contentDescription = value
                    background = SettingsUi.roundedBg(Color.parseColor(value), dp(8).toFloat())
                    setOnClickListener { input.setText(value) }
                }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
            }
            column.addView(line)
        }
        column.addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        column.addView(SettingsUi.groupFooterNote(ctx, "选择预设或输入六位色值。仅更改模块界面，随时可以恢复跟随 QQ。"))
        val dialog = AlertDialog.Builder(ctx).setTitle("主题配色").setView(column)
            .setNeutralButton("跟随 QQ") { _, _ -> onApply(0) }
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                onApply(Color.parseColor("#" + input.text.toString().trim().removePrefix("#")))
            }.show()
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val value = s.toString().trim()
                val valid = hex.matches(value)
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = valid
                input.error = if (valid || value.isEmpty()) null else "请按 #RRGGBB 输入颜色"
                if (!valid) return
                val color = Color.parseColor("#" + value.removePrefix("#"))
                preview.background = SettingsUi.roundedBg(color, dp(10).toFloat())
                preview.setTextColor(SettingsUi.foregroundOn(color))
                preview.text = "今天好开心喵！  ◍˃ᵕ˂◍"
            }
        })
        input.setText(label(if (current == 0) SettingsUi.accentColor(ctx) else current))
    }
}
