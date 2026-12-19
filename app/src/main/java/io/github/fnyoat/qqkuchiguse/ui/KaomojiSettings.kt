/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.SeekBar
import android.widget.TextView
import io.github.fnyoat.qqkuchiguse.R
import io.github.fnyoat.qqkuchiguse.config.KaomojiCatalog
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig
import io.github.fnyoat.qqkuchiguse.engine.Kaomoji

/** 单独的颜文字设置页。预览和编辑只用当前配置，不会写入发送历史。 */
internal class KaomojiSettings(
    private val ctx: Activity,
    private val config: () -> KuchiguseConfig,
    private val save: (KuchiguseConfig) -> Unit,
) {
    private val brand = SettingsUi.accentColor(ctx)
    private var binding = false
    private val enabledRow = SettingsUi.quiSwitchRow(
        ctx, "随机加颜文字", "最后一句加上口癖后再抽一次。每条消息最多一个，已有表情时跳过。",
    ) { if (!binding) save(config().copy(kaomojiEnabled = it)) }
    private val moodRow = SettingsUi.quiSwitchRow(
        ctx, "按语气挑选", "晚安用困困脸，开心用笑脸。关闭后从整个表情库随机选。",
    ) {
        if (!binding) {
            save(config().copy(kaomojiMatchTone = it))
            showSample()
        }
    }
    private val rate = TextView(ctx).apply {
        textSize = 16f
        setTextColor(SettingsUi.color(ctx, R.color.text_primary))
    }
    private val slider = SeekBar(ctx).apply {
        max = 100
        progressTintList = ColorStateList.valueOf(brand)
        thumbTintList = ColorStateList.valueOf(brand)
        contentDescription = "颜文字出现概率"
    }
    private val sample = TextView(ctx).apply {
        textSize = 18f
        gravity = Gravity.CENTER
        setTextColor(SettingsUi.color(ctx, R.color.text_primary))
        setPadding(0, dp(8), 0, dp(16))
    }
    private val libraryRow = SettingsUi.quiNavRow(ctx, "编辑颜文字库") { editLibrary() }
    private val samples = listOf("晚安喵！", "好开心喵！", "想你喵～", "在干嘛喵？", "明天见喵！", "好委屈喵…")
    private var sampleIndex = 0

    private fun dp(n: Int) = SettingsUi.dp(ctx, n)

    val view = LinearLayout(ctx).apply {
        orientation = VERTICAL
        addView(SettingsUi.sectionHeader(ctx, "句尾装饰"))
        addView(SettingsUi.quiGroupCard(ctx).apply {
            addView(enabledRow.first)
            addView(SettingsUi.quiIndentedDivider(ctx))
            addView(moodRow.first)
            addView(SettingsUi.quiIndentedDivider(ctx))
            addView(libraryRow.first)
        })
        addView(SettingsUi.sectionHeader(ctx, "出现频率"))
        addView(SettingsUi.groupCard(ctx).apply {
            addView(rate)
            addView(slider, LayoutParams(MATCH_PARENT, dp(48)))
        })
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            private var dragging = false
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                rate.text = ctx.getString(R.string.kaomoji_rate, progress)
                if (fromUser && !dragging) save(config().copy(kaomojiProbability = progress))
            }
            override fun onStartTrackingTouch(bar: SeekBar) { dragging = true }
            override fun onStopTrackingTouch(bar: SeekBar) {
                dragging = false
                save(config().copy(kaomojiProbability = bar.progress))
            }
        })
        addView(SettingsUi.groupFooterNote(ctx, "例如设为 20%，平均每 5 条符合条件的消息出现一次。候选有多个时避开上次用过的表情。"))
        addView(SettingsUi.sectionHeader(ctx, "搭配示例"))
        addView(SettingsUi.groupCard(ctx).apply {
            addView(sample, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(SettingsUi.actionButton(ctx, "换一句", filled = false) {
                sampleIndex = (sampleIndex + 1) % samples.size
                showSample()
            }, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        })
        addView(SettingsUi.groupFooterNote(ctx, "这里固定展示搭配。想按真实概率预览自己的话，可以回到首页点「试一句」。"))
    }

    fun bind() {
        binding = true
        val cfg = config()
        enabledRow.second.isChecked = cfg.kaomojiEnabled
        moodRow.second.isChecked = cfg.kaomojiMatchTone
        slider.progress = cfg.kaomojiProbability
        rate.text = ctx.getString(R.string.kaomoji_rate, cfg.kaomojiProbability)
        libraryRow.second.text = ctx.getString(R.string.kaomoji_count, cfg.kaomojiList.size)
        showSample()
        binding = false
    }

    private fun showSample() {
        val text = samples[sampleIndex]
        val face = Kaomoji.draw(text, config().copy(kaomojiEnabled = true, kaomojiProbability = 100), preview = true)
        sample.text = if (face == null) "暂无可用的颜文字" else "$text $face"
    }

    private fun editLibrary() {
        val content = LinearLayout(ctx).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(4))
        }
        content.addView(SettingsUi.groupFooterNote(ctx, "每行一个。会去掉重复行并保留表情内部的空格，留空时不追加。"))
        val editor = SettingsUi.styledInput(ctx, singleLine = false, hintText = "粘贴喜欢的颜文字").apply {
            maxLines = 9
            textSize = 18f
            setText(config().kaomojiList.joinToString("\n"))
            isVerticalScrollBarEnabled = true
        }
        content.addView(editor, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(SettingsUi.actionButton(ctx, "填入内置的 ${KaomojiCatalog.faces.size} 个颜文字", filled = false) {
            editor.setText(KaomojiCatalog.faces.joinToString("\n"))
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        AlertDialog.Builder(ctx).setTitle("编辑颜文字库").setView(content)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                val faces = editor.text.toString().lines().map(String::trim).filter(String::isNotEmpty).distinct()
                save(config().copy(kaomojiList = faces))
                bind()
            }.show()
    }
}
