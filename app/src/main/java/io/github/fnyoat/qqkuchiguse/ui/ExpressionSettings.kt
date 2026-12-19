/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.ui

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import io.github.fnyoat.qqkuchiguse.R
import io.github.fnyoat.qqkuchiguse.config.ChatStyle
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig
import io.github.fnyoat.qqkuchiguse.config.Mood
import io.github.fnyoat.qqkuchiguse.engine.KuchiguseEngine

/** 改动在用户确认后才提交，试看例句不推进抽签或冷却。 */
internal class ExpressionSettings(
    private val ctx: Activity,
    private val config: () -> KuchiguseConfig,
    private val save: (KuchiguseConfig) -> Unit,
) {
    private var binding = false
    private val duration = SettingsUi.quiNavRow(ctx, "冷却时长") {
        editNumber("冷却时长（秒）", config().cooldownSeconds, ChatStyle.MAX_COOLDOWN,
            "填 0 关闭。试试 8 秒，同一聊天里刚喵过的几条消息会安静一些。") {
            update(config().copy(cooldownSeconds = it))
        }
    }
    private val strength = SettingsUi.quiNavRow(ctx, "冷却时保留的概率") {
        editNumber("保留原概率的百分比", config().cooldownPercent, 100,
            "例如原概率 60%，保留 20% 后约为 12%。填 0 则冷却期间一律发原文。") {
            update(config().copy(cooldownPercent = it))
        }
    }
    private val moodSwitch = SettingsUi.quiSwitchRow(ctx, "情绪口癖", "按分句语气变化，只替换抽中的后缀「喵」。") {
        if (!binding) update(config().copy(emotionalEnabled = it))
    }
    private val previews = linkedMapOf<Mood, TextView>()
    private val samples = linkedMapOf(
        Mood.HAPPY to "好开心", Mood.CURIOUS to "在干嘛", Mood.SAD to "好委屈",
        Mood.SLEEPY to "晚安", Mood.SHY to "想你", Mood.WAVE to "明天见",
    )
    private val hint = SettingsUi.groupFooterNote(ctx, "")

    val view = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(SettingsUi.sectionHeader(ctx, "连续聊天"))
        addView(SettingsUi.quiGroupCard(ctx).apply {
            addView(duration.first)
            addView(SettingsUi.quiIndentedDivider(ctx))
            addView(strength.first)
        })
        addView(hint)
        addView(SettingsUi.sectionHeader(ctx, "按语气学猫叫"))
        addView(SettingsUi.quiGroupCard(ctx).apply { addView(moodSwitch.first) })
        addView(SettingsUi.groupFooterNote(ctx, "根据本机关键词和问号选择尾音。和颜文字共用语气判断，两项可分别开关。"))
        addView(SettingsUi.sectionHeader(ctx, "点选修改 · 搭配示例"))
        addView(SettingsUi.quiGroupCard(ctx).apply {
            for ((mood, _) in samples) {
                if (childCount > 0) addView(SettingsUi.quiIndentedDivider(ctx))
                val row = SettingsUi.quiNavRow(ctx, mood.title) { editMood(mood) }
                previews[mood] = row.second
                addView(row.first)
            }
        })
        addView(SettingsUi.groupFooterNote(ctx, "不确定语气时用原口癖。手打的问号、波浪号等会保留，图片说明不加情绪尾音。"))
    }

    fun bind() {
        val cfg = config()
        binding = true
        moodSwitch.second.isChecked = cfg.emotionalEnabled
        binding = false
        duration.second.text = if (cfg.cooldownSeconds == 0) "已关闭" else ctx.getString(R.string.cooldown_seconds, cfg.cooldownSeconds)
        strength.second.text = ctx.getString(R.string.cooldown_percent, cfg.cooldownPercent)
        hint.text = when {
            cfg.cooldownSeconds == 0 -> "点「冷却时长」开启。只在成功加入口癖后计时，单聊和群聊各自独立。"
            cfg.cooldownPercent == 0 -> "同一聊天刚加过口癖时，冷却期内整条发原文。跳过的消息不会重新计时。"
            else -> "同一聊天刚加过口癖时，整条消息先按上面的百分比抽一次。没抽中就发原文，其他聊天不受影响。"
        }
        for ((mood, label) in previews) {
            label.text = ctx.getString(R.string.mood_example, samples.getValue(mood), cfg.moodSuffix(mood))
            label.maxWidth = SettingsUi.dp(ctx, 150)
            label.maxLines = 2
            label.ellipsize = android.text.TextUtils.TruncateAt.END
        }
    }

    private fun update(next: KuchiguseConfig) {
        save(next)
        bind()
    }

    private fun editNumber(title: String, value: Int, max: Int, note: String, commit: (Int) -> Unit) {
        val editor = SettingsUi.styledInput(ctx, inputTypeFlags = InputType.TYPE_CLASS_NUMBER)
        editor.setText(ctx.getString(R.string.cooldown_value, value))
        editor.selectAll()
        editDialog(title, editor, note) {
            val number = editor.text.toString().trim().toIntOrNull()
            if (number == null || number !in 0..max) {
                editor.error = "请输入 0 到 $max 之间的整数"
                false
            } else {
                commit(number)
                true
            }
        }
    }

    private fun editMood(mood: Mood) {
        val editor = SettingsUi.styledInput(ctx, hintText = mood.defaultSuffix)
        editor.setText(config().moodSuffix(mood))
        editor.selectAll()
        editDialog(mood.title + "时的尾音", editor, "留空恢复「" + mood.defaultSuffix + "」。只写尾音，不用重复输入例句。") {
            val text = editor.text.toString().trim()
            val core = KuchiguseEngine.stripTrailingDecor(text).first
            if (text.isNotEmpty() && (core.none(Char::isLetterOrDigit) || KuchiguseEngine.splitSentences(core).size > 1)) {
                editor.error = "请填一个含文字的尾音，例如「呜喵」"
                return@editDialog false
            }
            val values = config().moodSuffixes.toMutableMap()
            if (text.isEmpty() || text == mood.defaultSuffix) values.remove(mood) else values[mood] = text
            update(config().copy(moodSuffixes = values))
            true
        }
    }

    private fun editDialog(title: String, editor: EditText, note: String, commit: () -> Boolean) {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val pad = SettingsUi.dp(ctx, 20)
            setPadding(pad, pad / 2, pad, 0)
            addView(editor, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(SettingsUi.groupFooterNote(ctx, note))
        }
        val dialog = AlertDialog.Builder(ctx).setTitle(title).setView(box)
            .setPositiveButton(R.string.save, null).setNegativeButton(R.string.cancel, null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { if (commit()) dialog.dismiss() }
    }
}
