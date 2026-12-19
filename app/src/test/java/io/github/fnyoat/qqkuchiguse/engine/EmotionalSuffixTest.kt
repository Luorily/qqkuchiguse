/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.engine

import io.github.fnyoat.qqkuchiguse.config.*
import org.junit.Assert.*
import org.junit.Test

class EmotionalSuffixTest {
    private val cfg = KuchiguseConfig(emotionalEnabled = true, maxLength = 1, kaomojiEnabled = false,
        tailParticleMode = TailParticleMode.REPLACE)

    private fun check(input: String, expected: String, config: KuchiguseConfig = cfg) {
        val result = KuchiguseEngine.process(input, config) ?: input
        assertEquals(input, expected, result)
        assertEquals(input, expected, KuchiguseEngine.previewChunks(input, config).joinToString("") { it.result })
        assertNull("already sent: $expected", KuchiguseEngine.process(expected, config))
    }

    @Test fun sixMoodsAndNeutralAreChosenInTheirOwnClauses() {
        check("好开心", "好开心喵～")
        check("在干嘛", "在干嘛喵？")
        check("你还在吗？", "你还在喵？")
        check("好委屈啊！", "好委屈呜喵！")
        check("晚安呀", "晚安喵…")
        check("想你啦", "想你喵呜")
        check("明天见", "明天见喵～")
        check("到家了", "到家了喵")
        check("我不喜欢你", "我不喜欢你喵")
        check("不开心，想你", "不开心呜喵，想你喵呜")
        check("好开心，想你", "好开心，想你喵呜", cfg.copy(scope = Scope.LAST_SENTENCE))
    }

    @Test fun punctuationAlreadyTypedByTheUserWins() {
        check("好开心～", "好开心喵～")
        check("好开心~！", "好开心喵~！")
        check("好开心！", "好开心喵～！")
        check("在干嘛？？", "在干嘛喵？？")
        check("在干嘛?!", "在干嘛喵?!")
        check("晚安…", "晚安喵…")
        check("晚安！！", "晚安喵！！")
        check("晚安", "晚安喵…", cfg.copy(botChinesePeriod = true))
        check("好开心", "好开心喵～", cfg.copy(affixTailTilde = true))
        check("想你呀 😂", "想你喵呜 😂")
    }

    @Test fun customMoodTailsStayIdempotentAndNeverOverrideUserRules() {
        val custom = cfg.copy(moodSuffixes = mapOf(Mood.SAD to "呜咪", Mood.HAPPY to "嘿嘿～"))
        check("不开心", "不开心呜咪", custom)
        check("好开心", "好开心嘿嘿～", custom)
        check("好开心！", "好开心咪！", cfg.copy(moodSuffixes = mapOf(Mood.HAPPY to "咪!")))
        check("好委屈.", "好委屈唔.", cfg.copy(moodSuffixes = mapOf(Mood.SAD to "唔。")))
        check("不开心", "不开心喵", custom.copy(blockKeywords = listOf("呜咪")))
        check("好开心", "好开心喵", cfg.copy(emotionalEnabled = false))
        check("好开心", "好开心咪", cfg.copy(affixes = listOf(AffixItem(AffixKind.SUFFIX, "咪"))))
        check("好开心", "喵好开心", cfg.copy(affixes = listOf(AffixItem(AffixKind.PREFIX, "喵"))))
        check("好开心", "好开心", cfg.copy(suffixBlockKeywords = listOf("开心")))
        check("好开心", "好开心", cfg.copy(probabilityExpr = "0"))
        check("好开心呀", "好开心呀", cfg.copy(tailParticleMode = TailParticleMode.SKIP))
        assertEquals("[好开心喵]", KuchiguseEngine.imageCaption(cfg.copy(imageDescMode = ImageDescMode.MAIN),
            CaptionKind.PICTURE, "[好开心]", null))
    }

    @Test fun faceAndTailCanWorkTogetherOrIndependently() {
        val faces = cfg.copy(kaomojiEnabled = true, kaomojiProbability = 100,
            kaomojiList = listOf("ʢᴗ.ᴗʡᶻ", "◍˃ᵕ˂◍", "꒦ິᯅ꒦ິ"))
        check("晚安", "晚安喵… ʢᴗ.ᴗʡᶻ", faces)
        check("好开心！", "好开心喵～！ ◍˃ᵕ˂◍", faces)
        check("好委屈", "好委屈呜喵 ꒦ິᯅ꒦ິ", faces)
        check("好委屈", "好委屈喵 ꒦ິᯅ꒦ິ", faces.copy(emotionalEnabled = false))
        check("好委屈QAQ", "好委屈呜喵QAQ", faces)
    }
}
