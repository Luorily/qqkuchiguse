/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.engine

import io.github.fnyoat.qqkuchiguse.config.AffixItem
import io.github.fnyoat.qqkuchiguse.config.AffixKind
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig
import io.github.fnyoat.qqkuchiguse.config.TailParticleMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TailDecorationsTest {
    private val cfg = KuchiguseConfig(maxLength = 1, tailParticleMode = TailParticleMode.REPLACE, kaomojiEnabled = false)

    @Test
    fun preservesCommonSuffixesInSendAndPreview() {
        val suffixes = listOf(
            "www", "wwwwwwwwww", "hhh", "HHH", "ＷＷＷ", "233", "233333",
            ".jpg", ".JPEG", ".png", ".gif", ".webp", ".bmp", ".mp4", ".avi",
            "orz", "OTL", "OTZ", "囧rz", "QAQ", "QwQ", "QvQ", "TAT", "OwO", "awa", "XD",
            "^_^", ">_<", ">.<", "T_T", "T^T", "T.T", "=_=", "-_-", ";_;",
            "（笑）", "(笑)", "（确信）", "（大雾）", "（逃）", "（被打）", "（bushi）", "（雾", "(确信",
            "（＾ω＾）", "(≧▽≦)", "_(:з」∠)_",
        )
        for (suffix in suffixes) {
            val text = "我喜欢你$suffix"
            val expected = "我喜欢你喵$suffix"
            assertEquals(text, expected, KuchiguseEngine.process(text, cfg))
            assertEquals(text, expected, KuchiguseEngine.previewChunks(text, cfg).joinToString("") { it.result })
            assertNull(text, KuchiguseEngine.process(expected, cfg))
        }
    }

    @Test
    fun handlesMixedPunctuationEmojiAndLineBreaks() {
        for (suffix in listOf("www😂~", "😂www", "（确信）！", "（笑）.jpg", ".jpg😂！", "QAQ？", "www.jpg", ".jpgwww", "QAQhhh")) {
            assertEquals("今天好喵$suffix", KuchiguseEngine.process("今天好$suffix", cfg))
        }
        assertEquals("我喜欢你喵www\n我喜欢你喵hhh", KuchiguseEngine.process("我喜欢你www\n我喜欢你hhh", cfg))
    }

    @Test
    fun tailParticlesApplyBeforeDecorations() {
        assertEquals("好喵www", KuchiguseEngine.process("好呀www", cfg))
        assertNull(KuchiguseEngine.process("好呀www", cfg.copy(tailParticleMode = TailParticleMode.SKIP)))
        assertEquals("好呀喵www", KuchiguseEngine.process("好呀www", cfg.copy(tailParticleMode = TailParticleMode.OFF)))
        assertEquals("你在干嘛喵.jpg", KuchiguseEngine.process("你在干嘛.jpg", cfg))
    }

    @Test
    fun standaloneDecorationsStayUnchanged() {
        for (text in listOf("www", "hhh", "233333", ".jpg", "QAQ", "（笑）", "(≧▽≦)", "^_^", "orz")) {
            assertNull(text, KuchiguseEngine.process(text, cfg))
        }
    }

    @Test
    fun wordsNumbersUrlsAndFilePathsKeepTheirContents() {
        for (text in listOf(
            "https://example.com/喜欢.jpg", "www.example.com", "photo.jpg", "https://example.com/www",
            "C:\\images\\照片.jpg", "/tmp/照片.jpg",
        )) {
            val stem = KuchiguseEngine.stripTrailingDecor(text).first
            assertEquals(text, text, stem)
        }
        for (text in listOf("showww", "ahhh", "snow", "第12333", "myQAQ")) {
            // 中文数字尾缀仅识别独立的 233…，不从更长数字中截取。
            assertEquals(text, text, KuchiguseEngine.stripTrailingDecor(text).first)
        }
    }

    @Test
    fun prefixOnlyRewritingKeepsCompleteDecorations() {
        val prefix = cfg.copy(affixes = listOf(AffixItem(AffixKind.PREFIX, "喵")))
        assertEquals("喵我喜欢你（确信）", KuchiguseEngine.process("我喜欢你（确信）", prefix))
    }

    @Test
    fun configuredAffixesContainingDecorationsRemainIdempotent() {
        for (affix in listOf("喵www", "www", "喵QAQ", "（笑）", "喵.jpg")) {
            val config = cfg.copy(affixes = listOf(AffixItem(AffixKind.SUFFIX, affix)))
            val first = KuchiguseEngine.process("今天好！", config)!!
            assertEquals("今天好$affix！", first)
            assertNull(first, KuchiguseEngine.process(first, config))
        }
    }

    @Test(timeout = 2000)
    fun longNonDecorationWordsDoNotBacktrackThroughRepeatedLaughter() {
        val word = "w".repeat(20_000) + "invalid"
        assertEquals(word, KuchiguseEngine.stripTrailingDecor(word).first)
        assertEquals("今天好" to "w".repeat(20_000), KuchiguseEngine.stripTrailingDecor("今天好" + "w".repeat(20_000)))
    }
}
