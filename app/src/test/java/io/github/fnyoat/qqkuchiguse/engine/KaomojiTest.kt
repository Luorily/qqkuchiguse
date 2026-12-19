/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.engine

import io.github.fnyoat.qqkuchiguse.config.AffixItem
import io.github.fnyoat.qqkuchiguse.config.AffixKind
import io.github.fnyoat.qqkuchiguse.config.CaptionKind
import io.github.fnyoat.qqkuchiguse.config.ImageDescMode
import io.github.fnyoat.qqkuchiguse.config.KaomojiCatalog
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig
import io.github.fnyoat.qqkuchiguse.config.Mood
import io.github.fnyoat.qqkuchiguse.config.PanguMode
import io.github.fnyoat.qqkuchiguse.config.Scope
import io.github.fnyoat.qqkuchiguse.config.TailParticleMode
import org.junit.Assert.*
import org.junit.Test

class KaomojiTest {
    private val face = "ʢᴗ.ᴗʡᶻ"
    private val cfg = KuchiguseConfig(
        maxLength = 1, tailParticleMode = TailParticleMode.REPLACE,
        kaomojiEnabled = true, kaomojiProbability = 100, kaomojiList = listOf(face),
    )

    private fun check(text: String, expected: String, config: KuchiguseConfig = cfg) {
        assertEquals(text, expected, KuchiguseEngine.process(text, config) ?: text)
        val preview = KuchiguseEngine.previewChunks(text, config)
        assertEquals(text, expected, preview.joinToString("") { it.result })
        assertTrue(preview.count { it.kaomoji != null } <= 1)
    }

    @Test fun preservesAllDistinctOriginalFacesIncludingCombiningMarks() {
        val faces = KaomojiCatalog.faces
        assertEquals(38, faces.size)
        assertEquals(38, faces.distinct().size)
        assertEquals("ต ᳐ ᷇ᵕ ᷆ ᳐ต੭", faces.first())
        assertEquals("^ ̫ _ ̥`", faces[30])
        assertEquals("₍˄ ₗ ̫ ₗ ˄₎◞ ̑̑", faces[33])
        assertEquals("՞˵ •ᴗ• ˵՞", faces.last())
        for (item in faces) {
            val one = cfg.copy(kaomojiList = listOf(item))
            for (punct in listOf("", "！", "？！", "~")) {
                val first = "今天好喵$punct $item"
                check("今天好$punct", first, one)
                assertNull(first, KuchiguseEngine.process(first, one))
                assertNull(item, KuchiguseEngine.process(item, one))
                assertEquals(item, "今天好喵 $item$punct",
                    KuchiguseEngine.process("今天好 $item$punct", one))
            }
        }
    }

    @Test fun appendsOnceAfterTheFinalPunctuationAcrossLinesAndScopes() {
        for (scope in listOf(Scope.PER_SENTENCE, Scope.WHOLE_MESSAGE)) {
            check("  好呀，我回来了！\r\n晚安呀！！  ", "  好喵，我回来了喵！\r\n晚安喵！！ $face  ", cfg.copy(scope = scope))
            check("晚安呀～", "晚安喵～ $face", cfg.copy(scope = scope))
        }
        check("晚安", "晚安喵~ $face", cfg.copy(affixTailTilde = true))
        check("晚安", "晚安喵。 $face", cfg.copy(botChinesePeriod = true))
        check("晚安", "晚安喵～！ $face", cfg.copy(botChinesePeriod = true, botPeriod = "～！"))
        check("今天好", "喵今天好 $face", cfg.copy(affixes = listOf(AffixItem(AffixKind.PREFIX, "喵"))))
        check("QQ晚安", "QQ 晚安喵 $face", cfg.copy(panguMode = PanguMode.WHOLE_MESSAGE))
    }

    @Test fun lastSentenceModeLetsLongMessagesBreathe() {
        val last = cfg.copy(scope = Scope.LAST_SENTENCE)
        check("刚吃完饭，正在下楼。马上就到！！", "刚吃完饭，正在下楼。马上就到喵！！ $face", last)
        check("前一句。晚安！😂", "前一句。晚安喵！😂", last)
        check("晚安。https://example.com", "晚安。https://example.com", last)
        check("前一句，晚安呀！", "前一句，晚安呀！", last.copy(tailParticleMode = TailParticleMode.SKIP))
    }

    @Test fun skipsExistingExpressionProtectedTailAndUnmodifiedEndings() {
        for (tail in listOf("www", "QAQ", "（确信）", ".jpg", "😂", "👩‍💻", "❤️", "🥱！", "？😂", " ^_^")) {
            check("晚安$tail", "晚安喵$tail")
        }
        for (text in listOf("", "???", "（笑）", "😂", "👩‍💻", "QAQ", "喵", "晚安喵。",
            "https://example.com", "192.168.1.1/a", "1234567890", "呐！", "@猫猫 /help")) {
            check(text, text)
        }
        check("今天好。https://example.com", "今天好喵。https://example.com")
        check("今天好。晚安啦", "今天好喵。晚安啦", cfg.copy(tailParticleMode = TailParticleMode.SKIP))
        check("今天好。谢绝", "今天好喵。谢绝", cfg.copy(suffixBlockKeywords = listOf("谢绝")))
        check("今天好", "今天好", cfg.copy(blockKeywords = listOf("今天")))
        check("今天好", "今天好喵", cfg.copy(blockKeywords = listOf(face)))
        check("今天好", "今天好", cfg.copy(enabled = false))
        check("今天好", "今天好", cfg.copy(probabilityExpr = "0"))
        check("今天好", "今天好", cfg.copy(affixes = emptyList()))
        check("今天好", "今天好喵", cfg.copy(kaomojiEnabled = false))
        check("今天好", "今天好喵", cfg.copy(kaomojiProbability = 0))
        check("今天好", "今天好喵", cfg.copy(kaomojiList = emptyList()))
    }

    @Test fun chooseByFinalClauseAndAvoidRepeatsWithoutRecordingPreview() {
        val all = cfg.copy(kaomojiList = KaomojiCatalog.faces)
        val cues = mapOf("晚安" to Mood.SLEEPY, "好耶！" to Mood.HAPPY, "不开心" to Mood.SAD,
            "想你" to Mood.SHY, "在吗？" to Mood.CURIOUS, "明天见" to Mood.WAVE, "到了" to Mood.NEUTRAL)
        for ((cue, mood) in cues) {
            var previous = ""
            repeat(12) {
                val result = KuchiguseEngine.process("今天好，$cue", all)!!
                val chosen = result.substringAfter(" ")
                assertEquals(cue, mood, KaomojiCatalog.moods[chosen])
                assertNotEquals(previous, chosen)
                previous = chosen
            }
        }
        val pair = cfg.copy(kaomojiList = listOf("A", "B"), kaomojiMatchTone = false)
        val sent = Kaomoji.draw("试试", pair, preview = false)
        val trial = Kaomoji.draw("试试", pair, preview = true)
        assertNotEquals(sent, trial)
        assertEquals(trial, Kaomoji.draw("试试", pair, preview = false))
    }

    @Test fun questionsAndNegationsDoNotGetAffectionateOrHappyFacesByAccident() {
        assertEquals(Mood.CURIOUS, Kaomoji.moodOf("你喜欢我吗？"))
        assertEquals(Mood.CURIOUS, Kaomoji.moodOf("你开心吗？"))
        assertEquals(Mood.SAD, Kaomoji.moodOf("今天不太开心"))
        assertEquals(Mood.HAPPY, Kaomoji.moodOf("你好看"))
        for (text in listOf("我不喜欢你", "我不想你", "并没有心动", "不想睡觉", "没那么好看")) {
            assertEquals(text, Mood.NEUTRAL, Kaomoji.moodOf(text))
        }
    }

    @Test fun handlesUserEnteredFacesAndKeepsCaptionsFreeOfFaces() {
        val custom = cfg.copy(kaomojiList = listOf("(=^ ･ω･ ^=)"), imageDescMode = ImageDescMode.MAIN)
        check("好呀！", "好喵！ (=^ ･ω･ ^=)", custom)
        check("好喵！ (=^ ･ω･ ^=)", "好喵！ (=^ ･ω･ ^=)", custom)
        for (s in listOf("晚安(=^ ･ω･ ^=)！", "晚安 (=^ ･ω･ ^=)！？", "(=^ ･ω･ ^=)~")) {
            check(s, s, custom)
        }
        assertEquals("[图片喵]", KuchiguseEngine.imageCaption(custom, CaptionKind.PICTURE, "[图片]", null))
    }

    @Test fun preservesManualSpacingAndDoesNotStackEmoticons() {
        for (tail in listOf(" 😂?", " 🥱  💤", "  👩‍💻  ✨", " :-)", ":D", "(｡･ω･｡)", "(=^･ω･^=)")) {
            check("好呀$tail", "好喵$tail")
            check("好喵$tail", "好喵$tail")
            check("收到$tail", "收到$tail", cfg.copy(suffixBlockKeywords = listOf("收到")))
        }
    }

    @Test(timeout = 3000) fun longEmojiRunsStayIntact() {
        val run = "👩‍💻🐈".repeat(5000)
        assertEquals(listOf("晚安$run", "明天见"), KuchiguseEngine.splitSentences("晚安${run}明天见"))
        check("晚安$run", "晚安喵$run")
        check(run, run)
    }

    @Test fun probabilityAppliesOnlyToEligibleEndingsAndPureRandomUsesTheWholeCatalog() {
        val all = cfg.copy(kaomojiList = KaomojiCatalog.faces, kaomojiMatchTone = false, kaomojiProbability = 20)
        val random = kotlin.random.Random(42)
        val results = List(10_000) { Kaomoji.draw("晚安", all, preview = false, random = random) }.filterNotNull()
        assertTrue(results.size in 1800..2200)
        assertEquals(KaomojiCatalog.faces.toSet(), results.toSet())
        assertTrue(results.zipWithNext().none { (first, second) -> first == second })
    }
}
