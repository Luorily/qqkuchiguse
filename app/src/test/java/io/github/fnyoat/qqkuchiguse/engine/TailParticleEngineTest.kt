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
import org.junit.Before
import org.junit.Test

class TailParticleEngineTest {

    private val baseCfg = KuchiguseConfig(
        enabled = true,
        kaomojiEnabled = false,
        probabilityExpr = "1",
        maxLength = 1,
        stability = 1.0,
        stabilityMinGuaranteed = 3,
        affixes = listOf(AffixItem(AffixKind.SUFFIX, "喵", 100)),
    )

    @Before
    fun setUp() {
        KuchiguseEngine.resetAffixStreaks()
    }

    @Test
    fun skipMode_skipsSentencesEndingWithModalParticle() {
        val cfg = baseCfg.copy(tailParticleMode = TailParticleMode.SKIP)
        assertNull(KuchiguseEngine.process("你在干嘛呢？", cfg))
        assertNull(KuchiguseEngine.process("你在干嘛呢?", cfg))
        assertNull(KuchiguseEngine.process("好累啊！", cfg))
        assertNull(KuchiguseEngine.process("好呀~😂", cfg))
        assertNull(KuchiguseEngine.process("好呀😂~", cfg))
    }

    @Test
    fun skipMode_doesNotStealGuaranteedSlotFromNormalSentence() {
        val cfg = baseCfg.copy(
            tailParticleMode = TailParticleMode.SKIP,
            // 总概率池 100% 放行整条消息；把 maxLength 设极大令单句自然长度概率趋近 0，全靠 1 个保底名额命中
            probabilityExpr = "1",
            maxLength = 100_000,
            lengthGradient = 2.0,
            stability = 0.0,
            stabilityMinGuaranteed = 1,
        )
        // 第二句虽然更长，但因带「呢？」被标记为不可操作，唯一的保底名额必定落到第一句上
        val out = KuchiguseEngine.process("今天去上课了，你在学校里干嘛呢？", cfg)
        assertEquals("今天去上课了喵，你在学校里干嘛呢？", out)
    }

    @Test
    fun replaceMode_replacesModalParticleAndRepeatsBeforePunctAndEmoji() {
        val cfg = baseCfg.copy(tailParticleMode = TailParticleMode.REPLACE)
        assertEquals("你在干嘛喵？", KuchiguseEngine.process("你在干嘛呢？", cfg))
        assertEquals("你在干嘛喵?", KuchiguseEngine.process("你在干嘛呢?", cfg))
        assertEquals("好累喵！", KuchiguseEngine.process("好累啊！", cfg))
        assertEquals("好喵！", KuchiguseEngine.process("好啊啊啊！", cfg))
        assertEquals("好喵~😂", KuchiguseEngine.process("好呀~😂", cfg))
        assertEquals("今天怎喵这么累喵？", KuchiguseEngine.process("今天怎么这么累呢？", cfg))
    }

    @Test
    fun replaceMode_supportsMultiCharCustomParticles() {
        val cfg = baseCfg.copy(
            tailParticleMode = TailParticleMode.REPLACE,
            tailParticles = KuchiguseConfig.DEFAULT_TAIL_PARTICLES + listOf("的说", "来着"),
        )
        assertEquals("是这样喵！", KuchiguseEngine.process("是这样的说！", cfg))
        assertEquals("昨天去过喵。", KuchiguseEngine.process("昨天去过来着。", cfg))
    }

    @Test
    fun replaceMode_preservesStandaloneInterjectionsAndPurePunctuation() {
        val cfg = baseCfg.copy(tailParticleMode = TailParticleMode.REPLACE)
        assertNull(KuchiguseEngine.process("啊？", cfg))
        assertNull(KuchiguseEngine.process("啊啊啊！", cfg))
        assertNull(KuchiguseEngine.process("唉", cfg))
        assertNull(KuchiguseEngine.process("???", cfg))
        assertNull(KuchiguseEngine.process("~~~", cfg))
    }

    @Test
    fun protectedWords_areNeverMisidentifiedAsModalParticles() {
        val skipCfg = baseCfg.copy(tailParticleMode = TailParticleMode.SKIP)
        val replaceCfg = baseCfg.copy(tailParticleMode = TailParticleMode.REPLACE)

        assertEquals("今晚去网吧喵！", KuchiguseEngine.process("今晚去网吧！", skipCfg))
        assertEquals("今晚去网吧喵！", KuchiguseEngine.process("今晚去网吧！", replaceCfg))
        assertEquals("去酒吧喵", KuchiguseEngine.process("去酒吧", replaceCfg))
        // 「干嘛」受保护，不会在替换模式下变成崩坏的「你在干喵？」
        assertEquals("你在干嘛喵？", KuchiguseEngine.process("你在干嘛？", replaceCfg))
        assertEquals("彻底被拿捏喵", KuchiguseEngine.process("彻底被拿捏", replaceCfg))
    }

    @Test
    fun offMode_appendsAfterModalParticleAsBefore() {
        val cfg = baseCfg.copy(tailParticleMode = TailParticleMode.OFF)
        assertEquals("你在干嘛呢喵？", KuchiguseEngine.process("你在干嘛呢？", cfg))
    }

    @Test
    fun idempotent_whenAffixOverlapsWithTailParticleList() {
        val cfg = baseCfg.copy(
            affixes = listOf(AffixItem(AffixKind.SUFFIX, "捏", 100)),
            tailParticleMode = TailParticleMode.REPLACE,
        )
        val pass1 = KuchiguseEngine.process("你在干嘛呢？", cfg)
        assertEquals("你在干嘛捏？", pass1)
        // 第二遍（如子进程重复过 sendMsg）识别到已贴过配置的口癖，保持原样返回 null
        val pass2 = KuchiguseEngine.process(pass1!!, cfg)
        assertNull(pass2)
    }
}
