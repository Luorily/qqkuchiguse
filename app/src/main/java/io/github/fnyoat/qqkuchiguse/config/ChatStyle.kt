/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.config

import org.json.JSONArray
import org.json.JSONObject

/** 单聊和群聊独立，号码相同也不共用设置或发送状态。 */
data class ChatTarget(val key: String, val isGroup: Boolean) {
    companion object {
        fun of(key: String?, isGroup: Boolean): ChatTarget? =
            key?.trim()?.takeIf { it.isNotEmpty() && it != "0" }?.let { ChatTarget(it, isGroup) }
    }
}

/** 空字段跟随全局设置。只覆盖正文风格，不能绕过总开关、名单或过滤规则。 */
data class ChatStyle(
    val originalOnly: Boolean = false,
    val probability: Int? = null,
    val faceRate: Int? = null,
    val suffix: String? = null,
    val emotional: Boolean? = null,
    val cooldown: Int? = null,
    val lastOnly: Boolean = false,
    val replaceParticle: Boolean = false,
) {
    val label: String get() = when (this) {
        DEFAULT -> "跟随全局"
        QUIET -> "轻声"
        SWEET -> "撒娇"
        ORIGINAL -> "只发原文"
        else -> if (originalOnly) "只发原文" else "自定义"
    }

    fun applyTo(cfg: KuchiguseConfig): KuchiguseConfig {
        if (originalOnly) return cfg.copy(enabled = false)
        if (this == DEFAULT) return cfg
        return cfg.copy(
            probabilityExpr = probability?.let { (it.coerceIn(0, 100) / 100.0).toString() } ?: cfg.probabilityExpr,
            kaomojiProbability = faceRate?.coerceIn(0, 100) ?: cfg.kaomojiProbability,
            affixes = suffix?.takeIf { it.isNotBlank() }?.let { listOf(AffixItem(AffixKind.SUFFIX, it)) } ?: cfg.affixes,
            emotionalEnabled = emotional ?: cfg.emotionalEnabled,
            cooldownSeconds = cooldown?.coerceIn(0, MAX_COOLDOWN) ?: cfg.cooldownSeconds,
            scope = if (lastOnly) Scope.LAST_SENTENCE else cfg.scope,
            tailParticleMode = if (replaceParticle) TailParticleMode.REPLACE else cfg.tailParticleMode,
        )
    }

    companion object {
        const val MAX_COOLDOWN = 120
        val DEFAULT = ChatStyle()
        val QUIET = ChatStyle(probability = 30, faceRate = 5, emotional = false, cooldown = 15, lastOnly = true)
        val SWEET = ChatStyle(probability = 85, faceRate = 35, emotional = true, cooldown = 5,
            lastOnly = true, replaceParticle = true)
        val ORIGINAL = ChatStyle(originalOnly = true)
        val presets = listOf(DEFAULT, QUIET, SWEET, ORIGINAL)

        internal fun encode(styles: Map<ChatTarget, ChatStyle>): JSONArray = JSONArray().apply {
            for ((target, s) in styles) {
                if (s == DEFAULT || target.key.isBlank()) continue
                put(JSONObject().put("key", target.key).put("group", target.isGroup)
                    .put("original", s.originalOnly).put("probability", s.probability)
                    .put("faceRate", s.faceRate).put("suffix", s.suffix)
                    .put("emotional", s.emotional).put("cooldown", s.cooldown)
                    .put("lastOnly", s.lastOnly).put("replaceParticle", s.replaceParticle))
            }
        }

        internal fun decode(rows: JSONArray?): Map<ChatTarget, ChatStyle> = buildMap {
            if (rows == null) return@buildMap
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val key = row.opt("key") as? String ?: continue
                val target = ChatTarget.of(key, row.opt("group") as? Boolean ?: continue) ?: continue
                fun number(k: String, max: Int = 100) = (row.opt(k) as? Number)?.toLong()?.coerceIn(0L, max.toLong())?.toInt()
                val style = ChatStyle(
                    originalOnly = row.optBoolean("original"),
                    probability = number("probability"), faceRate = number("faceRate"),
                    suffix = (row.opt("suffix") as? String)?.lineSequence()?.first()?.trim()?.ifEmpty { null },
                    emotional = row.opt("emotional") as? Boolean, cooldown = number("cooldown", MAX_COOLDOWN),
                    lastOnly = row.optBoolean("lastOnly"), replaceParticle = row.optBoolean("replaceParticle"),
                )
                if (style != DEFAULT) put(target, style)
            }
        }
    }
}

internal fun KuchiguseConfig.styleFor(chat: ChatTarget?): ChatStyle =
    if (chat == null) ChatStyle.DEFAULT else chatStyles[chat] ?: ChatStyle.DEFAULT

internal fun KuchiguseConfig.withStyle(chat: ChatTarget, style: ChatStyle) = copy(
    chatStyles = if (style == ChatStyle.DEFAULT) chatStyles - chat else chatStyles + (chat to style)
)
