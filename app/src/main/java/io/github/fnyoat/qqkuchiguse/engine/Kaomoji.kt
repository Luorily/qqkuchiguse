/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.engine

import io.github.fnyoat.qqkuchiguse.config.KaomojiCatalog
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig
import io.github.fnyoat.qqkuchiguse.config.Mood
import kotlin.random.Random

/** 消息只在本地匹配简短的语气线索。仅记住上一个表情，不留正文或会话标识。 */
internal object Kaomoji {
    private val cues = listOf(
        Mood.SLEEPY to listOf("晚安", "困困", "好困", "睡觉", "睡了", "睡啦", "睡咯", "做个好梦", "早睡"),
        Mood.SAD to listOf("不开心", "不太开心", "不高兴", "不快乐", "难过", "难受", "伤心", "委屈", "想哭", "呜呜", "好累", "好疼", "好痛", "崩溃", "对不起"),
        Mood.SHY to listOf("想你", "喜欢你", "爱你", "贴贴", "抱抱", "亲亲", "害羞", "脸红", "可爱", "心动"),
        Mood.WAVE to listOf("早安", "早上好", "你好", "我来啦", "我来了", "回来啦", "再见", "拜拜", "回见", "明天见", "先走啦"),
        Mood.HAPPY to listOf("开心", "快乐", "好耶", "太好", "太棒", "好棒", "哈哈", "好吃", "谢谢", "好喜欢", "好看", "好诶", "好哎", "好哇", "好呀"),
    )

    private val negations = listOf("不", "没", "别", "不太", "没有", "不想", "不再", "不怎么", "没那么", "不那么")

    internal fun moodOf(text: String): Mood {
        if ('？' in text || '?' in text) return Mood.CURIOUS
        val plain = text.trimEnd { it.isWhitespace() || it in "！!。…～~，," }
        if (plain.endsWith("吗") || plain.endsWith("么") || plain.endsWith("哪儿") ||
            plain.endsWith("干嘛") || plain.endsWith("是不是") || plain.endsWith("怎么样")) return Mood.CURIOUS
        for ((mood, words) in cues) {
            for (word in words) {
                val at = text.indexOf(word)
                if (at < 0 || negations.any { text.startsWith(it, at - it.length) }) continue
                if (word == "你好" && text.startsWith("你好看", at)) continue
                return mood
            }
        }
        return Mood.NEUTRAL
    }

    private var lastSent: String? = null

    /** 真实发送和预览共用候选表。预览不消耗防复读记录。 */
    @Synchronized
    fun draw(text: String, cfg: KuchiguseConfig, preview: Boolean, random: Random = Random.Default): String? {
        if (!cfg.kaomojiEnabled || cfg.kaomojiList.isEmpty() || cfg.kaomojiProbability <= 0) return null
        if (cfg.kaomojiProbability < 100 && random.nextInt(100) >= cfg.kaomojiProbability) return null

        val pool = cfg.kaomojiList.filter { face ->
            face.isNotBlank() && cfg.blockKeywords.none { it.isNotEmpty() && face.contains(it) }
        }
        if (pool.isEmpty()) return null
        val candidates = if (cfg.kaomojiMatchTone) {
            val mood = moodOf(text)
            // 自定义表情不猜含义，和中性表情一样适用于日常闲聊。
            pool.filter { (KaomojiCatalog.moods[it] ?: Mood.NEUTRAL) == mood }
                .ifEmpty { pool.filter { (KaomojiCatalog.moods[it] ?: Mood.NEUTRAL) == Mood.NEUTRAL } }
                .ifEmpty { pool }
        } else pool
        val previous = candidates.indexOf(lastSent)
        val skip = previous >= 0 && candidates.size > 1
        val i = random.nextInt(if (skip) candidates.size - 1 else candidates.size)
        val picked = candidates[if (skip && i >= previous) i + 1 else i]
        if (!preview) lastSent = picked
        return picked
    }
}
