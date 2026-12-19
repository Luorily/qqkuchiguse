/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.ui

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import io.github.fnyoat.qqkuchiguse.R
import io.github.fnyoat.qqkuchiguse.config.ChatStyle
import io.github.fnyoat.qqkuchiguse.config.ChatTarget
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig
import io.github.fnyoat.qqkuchiguse.config.styleFor
import io.github.fnyoat.qqkuchiguse.config.withStyle
import io.github.fnyoat.qqkuchiguse.engine.KuchiguseEngine

internal fun ChatTarget.displayName(cfg: KuchiguseConfig): String {
    val kind = if (isGroup) "群聊" else "单聊"
    if (!cfg.hideSessionNumber) return "$kind · $key"
    val index = cfg.chatStyles.keys.filter { it.isGroup == isGroup }.indexOf(this)
    return if (index < 0) "当前$kind" else "$kind " + (index + 1)
}

/** 从聊天面板直接进入，或在设置里手动添加单聊/群聊。不会访问 QQ 通讯录。 */
internal class ChatStyleSettings(
    private val ctx: Activity,
    private val config: () -> KuchiguseConfig,
    private val save: (KuchiguseConfig) -> Unit,
    private val preview: (ChatTarget) -> Unit,
) {
    private fun dp(value: Int) = SettingsUi.dp(ctx, value)
    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    val view = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(SettingsUi.sectionHeader(ctx, "为不同聊天单独设置"))
        addView(SettingsUi.quiGroupCard(ctx).apply {
            addView(SettingsUi.quiNavRow(ctx, "添加单聊或群聊", "也可以直接在聊天悬浮球里点「本会话风格」。") { addChat() }.first)
        })
        addView(SettingsUi.groupFooterNote(ctx, "风格遵守模块总开关和会话名单。「只发原文」也会关闭图片外显。选「跟随全局」可移除单独设置。"))
        addView(list)
        addView(SettingsUi.sectionHeader(ctx, "风格说明"))
        addView(SettingsUi.groupCard(ctx).apply {
            addView(SettingsUi.groupFooterNote(ctx, "轻声　30% 口癖，5% 颜文字，冷却 15 秒，只改末句，不加情绪尾音。"))
            addView(SettingsUi.groupFooterNote(ctx, "撒娇　85% 口癖，35% 颜文字，冷却 5 秒，只改末句，替换语气词并开启情绪尾音。"))
            addView(SettingsUi.groupFooterNote(ctx, "自定义　可以只改一项，其余沿用全局设置。关闭全局颜文字开关后，所有风格都不加颜文字。"))
        })
    }

    fun bind() {
        list.removeAllViews()
        val cfg = config()
        for (group in listOf(false, true)) {
            val entries = cfg.chatStyles.keys.filter { it.isGroup == group }
            if (entries.isEmpty()) continue
            list.addView(SettingsUi.sectionHeader(ctx, if (group) "已设置的群聊" else "已设置的单聊"))
            val card = SettingsUi.quiGroupCard(ctx)
            for (chat in entries) {
                if (card.childCount > 0) card.addView(SettingsUi.quiIndentedDivider(ctx))
                val name = chat.displayName(cfg)
                val subtitle = if (cfg.enabledForSession(chat.key, chat.isGroup)) null else "当前被总开关或会话名单停用"
                val row = SettingsUi.quiNavRow(ctx, name, subtitle, cfg.styleFor(chat).label) { edit(chat) }
                card.addView(row.first)
            }
            list.addView(card)
        }
    }

    private fun container() = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(10), dp(18), dp(8))
    }

    private fun addChat() {
        val box = container()
        val single = RadioButton(ctx).apply { id = View.generateViewId(); text = "单聊" }
        val group = RadioButton(ctx).apply { id = View.generateViewId(); text = "群聊" }
        box.addView(RadioGroup(ctx).apply {
            orientation = RadioGroup.HORIZONTAL
            addView(single)
            addView(group)
            check(single.id)
        })
        val number = SettingsUi.styledInput(ctx, inputTypeFlags = InputType.TYPE_CLASS_NUMBER, hintText = "输入 QQ 号或群号")
        box.addView(number)
        val dialog = AlertDialog.Builder(ctx).setTitle("添加单聊或群聊").setView(box)
            .setNegativeButton(R.string.cancel, null).setPositiveButton("选风格", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val key = number.text.toString().trim()
            if (!Regex("[1-9][0-9]{0,19}").matches(key)) {
                number.error = "请输入有效的 QQ 号或群号"
            } else {
                dialog.dismiss()
                edit(ChatTarget(key, group.isChecked))
            }
        }
    }

    private fun apply(chat: ChatTarget, style: ChatStyle) {
        save(config().withStyle(chat, style))
        bind()
    }

    fun edit(chat: ChatTarget) {
        val current = config().styleFor(chat)
        val items = listOf(
            "跟随全局" to "移除此会话的单独设置",
            "轻声" to "口癖 30% · 颜文字 5% · 冷却 15 秒",
            "撒娇" to "口癖 85% · 颜文字 35% · 情绪尾音",
            "只发原文" to "不改文字、标点或图片说明",
            "自定义" to "单独调整后缀、概率、冷却和语气",
        )
        val selected = ChatStyle.presets.indexOf(current).let { if (it < 0) items.lastIndex else it }
        val dialog = AlertDialog.Builder(ctx).setTitle(chat.displayName(config()))
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton("试一句") { _, _ -> preview(chat) }.create()
        val card = SettingsUi.quiCheckGroupCard(ctx, items, selected, allowReselect = true) { i ->
            dialog.dismiss()
            if (i == items.lastIndex) editCustom(chat, current)
            else apply(chat, ChatStyle.presets[i])
        }.first
        dialog.setView(ScrollView(ctx).apply { addView(card) })
        dialog.show()
    }

    private fun editCustom(chat: ChatTarget, current: ChatStyle) {
        val box = container()
        box.addView(SettingsUi.groupFooterNote(ctx, "数字和后缀留空即跟随全局。填 0 可关闭对应效果。"))
        fun field(label: String, hint: String, value: String?, numeric: Boolean = true): EditText {
            box.addView(SettingsUi.sectionHeader(ctx, label))
            val type = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
            return SettingsUi.styledInput(ctx, inputTypeFlags = type, hintText = hint).also {
                it.contentDescription = label
                it.setText(value.orEmpty())
                box.addView(it)
            }
        }
        val probability = field("口癖概率（%）", "0–100", current.probability?.toString())
        val faces = field("颜文字概率（%）", "0–100", current.faceRate?.toString())
        val cooldown = field("冷却时长（秒）", "0–120", current.cooldown?.toString())
        val suffix = field("固定后缀", "留空使用全局前后缀词表", current.suffix, false)
        box.addView(SettingsUi.sectionHeader(ctx, "情绪口癖 · 仅变化后缀「喵」"))
        val options = listOf(null, true, false)
        val mood = Spinner(ctx).apply {
            contentDescription = "情绪口癖"
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, listOf("跟随全局", "开启", "关闭"))
            setSelection(options.indexOf(current.emotional))
            minimumHeight = dp(48)
        }
        box.addView(mood)
        val last = SettingsUi.quiSwitchRow(ctx, "只改最后一句", "关闭时跟随全局范围。") {}
        val replace = SettingsUi.quiSwitchRow(ctx, "替换句末语气词", "关闭时跟随全局处理方式。") {}
        last.second.isChecked = current.lastOnly
        replace.second.isChecked = current.replaceParticle
        box.addView(last.first)
        box.addView(replace.first)
        val dialog = AlertDialog.Builder(ctx).setTitle("自定义风格").setView(ScrollView(ctx).apply { addView(box) })
            .setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.save, null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            for ((editor, max) in listOf(probability to 100, faces to 100, cooldown to ChatStyle.MAX_COOLDOWN)) {
                val text = editor.text.toString().trim()
                val n = text.toIntOrNull()
                if (text.isNotEmpty() && (n == null || n !in 0..max)) {
                    editor.error = "请输入 0 到 $max 之间的整数"
                    editor.requestFocus()
                    return@setOnClickListener
                }
            }
            val ending = suffix.text.toString().trim()
            if (KuchiguseEngine.splitSentences(KuchiguseEngine.stripTrailingDecor(ending).first).size > 1) {
                suffix.error = "请填写一个后缀"
                return@setOnClickListener
            }
            val style = ChatStyle(
                probability = probability.text.toString().trim().toIntOrNull(),
                faceRate = faces.text.toString().trim().toIntOrNull(),
                cooldown = cooldown.text.toString().trim().toIntOrNull(),
                suffix = ending.ifEmpty { null },
                emotional = options[mood.selectedItemPosition],
                lastOnly = last.second.isChecked,
                replaceParticle = replace.second.isChecked,
            )
            apply(chat, style)
            dialog.dismiss()
        }
    }
}
