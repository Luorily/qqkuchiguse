/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.hook

import io.github.fnyoat.qqkuchiguse.config.ImageDescMode
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig
import io.github.fnyoat.qqkuchiguse.config.TailParticleMode
import org.junit.Assert.*
import org.junit.Test

class MessageElementsTest {
    private class Text(var content: String, val atType: Int = 0)
    private class At(val atName: String)
    private class Picture(var summary: String = "")
    private class Part(val textElement: Any? = null, val atElement: At? = null, val picElement: Picture? = null)
    private class ReadOnly { fun getContent() = "无法写入" }

    private val cfg = KuchiguseConfig(
        maxLength = 1, kaomojiEnabled = true, kaomojiProbability = 100, kaomojiList = listOf("^⎚˕⎚^"),
        statisticsEnabled = true, imageDescMode = ImageDescMode.MAIN, tailParticleMode = TailParticleMode.REPLACE,
    )

    @Test fun onlyLastTextCanReceiveAFaceAndSuccessfulWritesCountOnce() {
        val first = Text("怎么怎么回事？")
        val second = Text("晚安啦！")
        val parts = listOf(Part(first), Part(ReadOnly()), Part(second))
        val changes = KuchiguseCore.rewriteElements(parts, cfg, true)!!
        assertEquals("怎喵怎喵回事喵？", first.content)
        assertEquals("晚安喵！ ^⎚˕⎚^", second.content)
        assertEquals(2, changes.replacements)
        assertEquals(2, changes.suffixes)
        assertEquals(1, changes.kaomoji)
        assertEquals(0, changes.prefixes)
        assertNull(KuchiguseCore.rewriteElements(parts, cfg, true))
        assertEquals("晚安喵！ ^⎚˕⎚^", second.content)
    }

    @Test fun splitMentionsProtectTheEntireCommandIncludingImages() {
        val mentioned = Text("@机器人", 2)
        for (at in listOf(At("机器人"), Part(atElement = At("机器 人")), Part(mentioned), Part(Text("@小猫")))) {
            val before = Text("前面的正文")
            val command = Text("\u2005/签到 今天")
            val pic = Picture()
            val parts = listOf(Part(before), at, Part(command), Part(picElement = pic))
            assertNull(KuchiguseCore.rewriteElements(parts, cfg, true))
            assertEquals("前面的正文", before.content)
            assertEquals("@机器人", mentioned.content)
            assertEquals("\u2005/签到 今天", command.content)
            assertEquals("", pic.summary)
        }
    }

    @Test fun aRealMentionIsNeverRewrittenAndAnImageEndsTheMessage() {
        val mention = Text("@小鱼", 1)
        val content = Text(" 早安")
        val pic = Picture()
        KuchiguseCore.rewriteElements(listOf(Part(mention), Part(content), Part(picElement = pic)), cfg, true)
        assertEquals("@小鱼", mention.content)
        assertEquals(" 早安喵", content.content)
        assertEquals("[图片喵]", pic.summary)
    }

    @Test fun scopeExceptionOnlyAppliesToCaptionsWhenExplicitlyEnabled() {
        val content = Text("不要改这句")
        val pic = Picture()
        val parts = listOf(Part(content), Part(picElement = pic))
        assertNull(KuchiguseCore.rewriteElements(parts, cfg, false))
        assertEquals("", pic.summary)
        assertNull(KuchiguseCore.rewriteElements(parts, cfg.copy(imageDescIgnoreScope = true), false))
        assertEquals("不要改这句", content.content)
        assertEquals("[图片喵]", pic.summary)
    }

    @Test fun blockedWordCanSpanTextElements() {
        val first = Text("现在开")
        val second = Text("会中")
        val pic = Picture()
        val parts = listOf(Part(first), Part(second), Part(picElement = pic))
        assertNull(KuchiguseCore.rewriteElements(parts, cfg.copy(blockKeywords = listOf("开会")), true))
        assertEquals("现在开", first.content)
        assertEquals("会中", second.content)
        assertEquals("", pic.summary)
    }
}
