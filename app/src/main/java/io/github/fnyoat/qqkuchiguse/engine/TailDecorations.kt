/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.engine

import io.github.fnyoat.qqkuchiguse.config.KaomojiCatalog

/** 聊天句尾的文字表情。按首尾字符索引，分句和后缀落点使用同一份词表。 */
internal object TailDecorations {
    private val tokens = buildList {
        addAll(KaomojiCatalog.faces)
        addAll(listOf(
            "orz", "otl", "otz", "囧rz", "QAQ", "QwQ", "QvQ", "QωQ",
            "TAT", "TvT", "TwT", "TωT", "OwO", "OvO", "UwU", "awa", "XD",
            "T_T", "T^T", "T.T", "^_^", "^ω^", ">_<", ">.<", "=_=", "-_-",
            ":)", ":-)", ":D", ":-D", ":(", ":-(", ":P", ":-P", "^o^", "(｡･ω･｡)", "(=^･ω･^=)",
            ";_;", "O_O", "0_0", "（＾ω＾）", "(＾ω＾)", "(≧▽≦)", "（≧▽≦）",
            "(つд⊂)", "（つд⊂）", "(╯°□°）╯︵ ┻━┻", "_(:з」∠)_", "_(:3」∠)_",
            ".jpeg", ".jpg", ".png", ".gif", ".webp", ".bmp", ".mp4", ".avi",
        ))
        val asides = listOf(
            "笑", "哭", "泪", "汗", "悲", "喜", "怒", "雾", "大雾", "误", "大嘘",
            "逃", "溜", "被打", "被揍", "被拖走", "确信", "确定", "无误", "认真",
            "正经", "不是", "并不", "并不是", "并没有", "才怪", "划掉", "滑稽",
            "狗头", "手动狗头", "小声", "震声", "超大声", "棒读", "bushi", "doge",
        )
        for (aside in asides) {
            add("（$aside）")
            add("($aside)")
            add("（$aside")
            add("($aside")
        }
    }.sortedByDescending { it.length }
    private val byFirst = tokens.groupBy { it.first().lowercaseChar() }
    private val byLast = tokens.groupBy { it.last().lowercaseChar() }
    private val wordDecorations = Regex(
        "(?i)(?:w{2,}+|h{2,}+|233++|" +
            tokens.filter { token -> token.all { it.code < 128 && (it.isLetterOrDigit() || it == '.') } }
                .joinToString("|") { Regex.escape(it) } + ")++"
    )

    private fun asciiWord(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z' ||
        c in '0'..'9' || c == '_' || c == '-' || c == '/' || c == '\\'

    private fun matches(text: String, start: Int, token: String, end: Int): Boolean {
        if (start < 0 || !text.regionMatches(start, token, 0, token.length, ignoreCase = true)) return false
        if (token in KaomojiCatalog.moods) return true
        // 英文单词、域名、路径和数字编号内部的同形片段属于正文。
        if ((token.first().isLetterOrDigit() || token.first() == '.') &&
            start > 0 && asciiWord(text[start - 1])) return false
        if (token.first() == '.') {
            var i = start - 1
            while (i >= 0 && !text[i].isWhitespace()) {
                if (text[i] == '/' || text[i] == '\\' || text[i] == ':') return false
                i--
            }
        }
        if (token.last().isLetterOrDigit() && end < text.length && asciiWord(text[end])) return false
        return true
    }

    fun startBefore(text: String, end: Int): Int {
        if (end == 0) return end
        for (token in byLast[text[end - 1].lowercaseChar()].orEmpty()) {
            val start = end - token.length
            if (matches(text, start, token, end)) return start
        }
        val last = text[end - 1].lowercaseChar()
        if (last == 'w' || last == 'h' || last == 'ｗ' || last == 'ｈ') {
            var start = end - 1
            while (start > 0 && text[start - 1].lowercaseChar() == last) start--
            if (end - start >= 2 && (start == 0 || !asciiWord(text[start - 1]))) return start
        }
        if (last == '3') {
            var start = end - 1
            while (start > 0 && text[start - 1] == '3') start--
            if (end - start >= 2 && start > 0 && text[start - 1] == '2' &&
                (start == 1 || !asciiWord(text[start - 2]))) return start - 1
        }
        // 连写的 www.jpg、QAQhhh 作为同一段处理，整段必须完全由已知装饰组成。
        if (text[end - 1].code < 128 && text[end - 1].isLetterOrDigit()) {
            var start = end - 1
            while (start > 0 && (asciiWord(text[start - 1]) || text[start - 1] == '.')) start--
            val run = text.substring(start, end)
            if (wordDecorations.matches(run) && matches(text, start, run, end)) return start
        }
        return end
    }

    /** 分句时完整保留括号吐槽与颜文字，避免在表情内部插入口癖。 */
    fun endAt(text: String, start: Int): Int {
        for (token in byFirst[text[start].lowercaseChar()].orEmpty()) {
            val end = start + token.length
            if (end <= text.length && matches(text, start, token, end)) return end
        }
        return start
    }
}
