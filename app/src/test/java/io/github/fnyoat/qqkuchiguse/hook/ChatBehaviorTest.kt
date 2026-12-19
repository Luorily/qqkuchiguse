/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.hook

import io.github.fnyoat.qqkuchiguse.config.*
import io.github.fnyoat.qqkuchiguse.engine.KuchiguseEngine
import org.junit.Assert.*
import org.junit.Test

class ChatBehaviorTest {
    private class Text(var content: String)
    private class Picture(var summary: String = "")
    private class Part(val textElement: Any? = null, val picElement: Picture? = null)
    private class ReadOnly { fun getContent() = "无写入权限" }
    private val chat = ChatTarget("223344", false)
    private val group = chat.copy(isGroup = true)
    private val window = ChatPacing()
    private val config = KuchiguseConfig(maxLength = 1, kaomojiEnabled = false, cooldownSeconds = 8,
        cooldownPercent = 0, tailParticleMode = TailParticleMode.REPLACE)

    private fun send(s: String, time: Long, target: ChatTarget? = chat, cfg: KuchiguseConfig = config, id: Long = time): String {
        val text = Text(s)
        KuchiguseCore.rewriteForChat(listOf(Part(text)), cfg, target, target?.isGroup ?: false, id, time, window)
        return text.content
    }

    @Test fun cooldownWorksWithStatsOffAndDoesNotSpillAcrossChats() {
        assertEquals("第一条喵", send("第一条", 1000))
        assertEquals("第二条", send("第二条", 1100))
        assertEquals("其他人喵", send("其他人", 1200, group))
        assertEquals("未知会话喵", send("未知会话", 1300, null))
        assertEquals("下一条", send("下一条", 8999))
        assertEquals("恢复喵", send("恢复", 9000))
    }

    @Test fun noCooldownForMissesBlockedMessagesOrFailedWrites() {
        assertEquals("你好", send("你好", 1000, cfg = config.copy(probabilityExpr = "0")))
        assertEquals("@猫猫 /签到", send("@猫猫 /签到", 1010))
        assertEquals("晚安", send("晚安", 1020, cfg = config.copy(blockKeywords = listOf("晚安"))))
        assertNull(KuchiguseCore.rewriteForChat(listOf(Part(ReadOnly())), config, chat, false, 55, 1030, window))
        assertEquals("正常喵", send("正常", 1040))
    }

    @Test fun manualSkipPreservesEveryPartAndIsNotTouchedByPreviewOrOtherSessions() {
        val cfg = config.copy(statisticsEnabled = true, botChinesePeriod = true, panguMode = PanguMode.WHOLE_MESSAGE,
            imageDescMode = ImageDescMode.MAIN, emotionalEnabled = true, kaomojiEnabled = true,
            kaomojiProbability = 100, kaomojiList = listOf("◍˃ᵕ˂◍"))
        val first = Text("QQ怎么了")
        val second = Text("好开心")
        val pic = Picture()
        val parts = listOf(Part(first), Part(picElement = pic), Part(second))
        window.setPending(chat, true)
        assertTrue(KuchiguseEngine.previewChunks("好开心", cfg).single().hit)
        assertEquals("其他聊天喵", send("其他聊天", 10, group))
        assertNull(KuchiguseCore.rewriteForChat(emptyList<Any>(), cfg, chat, false, 39, 101, window))
        assertTrue(window.pending(chat))
        var calls = 0
        repeat(2) {
            assertNull(KuchiguseCore.rewriteForChat(parts, cfg, chat, false, 40, 110, window) {
                assertEquals(chat, it)
                calls++
            })
        }
        assertEquals(1, calls)
        assertEquals("QQ怎么了", first.content)
        assertEquals("好开心", second.content)
        assertEquals("", pic.summary)
        assertFalse(window.pending(chat))
        val changes = KuchiguseCore.rewriteForChat(parts, cfg, chat, false, 41, 111, window)!!
        assertEquals("QQ 怎喵了喵。", first.content)
        assertEquals("[图片喵]", pic.summary)
        assertEquals("好开心喵～ ◍˃ᵕ˂◍", second.content)
        assertEquals(2, changes.suffixes)
        assertEquals(1, changes.kaomoji)
    }

    @Test fun profileSelectsAnIndependentTailAndRatesButHonorsTheListAndMasterSwitch() {
        val cfg = config.copy(kaomojiEnabled = true, kaomojiProbability = 0,
            kaomojiList = listOf("◍˃ᵕ˂◍"), probabilityExpr = "0")
            .withStyle(chat, ChatStyle(suffix = "咪", probability = 100, cooldown = 0, faceRate = 100, lastOnly = true))
            .withStyle(group, ChatStyle(suffix = "嗷", probability = 100))
        assertEquals("早安，想你咪 ◍˃ᵕ˂◍", send("早安，想你啦", 1, chat, cfg))
        assertEquals("晚安咪 ◍˃ᵕ˂◍", send("晚安", 2, chat, cfg))
        assertEquals("晚安嗷", send("晚安", 3, group, cfg))
        assertEquals("晚安", send("晚安", 4, null, cfg))
        assertEquals("晚安", send("晚安", 5, chat, cfg.copy(singleBlacklist = setOf(chat.key))))
        assertEquals("晚安", send("晚安", 6, chat, cfg.copy(enabled = false)))
        assertEquals("晚安咪", send("晚安", 7, chat, cfg.copy(kaomojiEnabled = false)))
    }

    @Test fun unassignedIdsOnlyDeduplicateTheSameMessageObject() {
        val cfg = config.copy(cooldownSeconds = 0)
        val text = Text("一样的内容")
        val message = arrayListOf(Part(text))
        window.setPending(chat, true)
        KuchiguseCore.rewriteForChat(message, cfg, chat, false, 0L, 100, window)
        assertFalse(window.pending(chat))
        window.setPending(chat, true)
        KuchiguseCore.rewriteForChat(message, cfg, chat, false, -1L, 101, window)
        assertTrue(window.pending(chat))
        assertEquals("一样的内容", text.content)
        assertEquals("一样的内容", send("一样的内容", 102, chat, cfg, 0L))
        assertFalse(window.pending(chat))
        assertEquals("一样的内容喵", send("一样的内容", 103, chat, cfg, 0L))
    }

    @Test fun imageAndCommandConsumeOneRequestAndTextStyleDoesNotReplaceImageSuffix() {
        val cfg = config.copy(imageDescMode = ImageDescMode.MAIN)
            .withStyle(chat, ChatStyle(suffix = "咪"))
        val pic = Picture()
        val parts = listOf(Part(picElement = pic))
        window.setPending(chat, true)
        KuchiguseCore.rewriteForChat(parts, cfg, chat, false, 5, 100, window)
        assertFalse(window.pending(chat))
        assertEquals("", pic.summary)
        KuchiguseCore.rewriteForChat(parts, cfg, chat, false, 6, 101, window)
        assertEquals("[图片喵]", pic.summary)
        window.setPending(chat, true)
        assertEquals("/签到", send("/签到", 102, chat, cfg))
        assertFalse(window.pending(chat))
        assertEquals("晚安咪", send("晚安", 103, chat, cfg))
    }

    @Test fun originalProfileWinsEvenWhenImagesIgnoreTheScope() {
        val cfg = config.copy(imageDescMode = ImageDescMode.MAIN, imageDescIgnoreScope = true,
            panguMode = PanguMode.WHOLE_MESSAGE, botChinesePeriod = true).withStyle(group, ChatStyle.ORIGINAL)
        val pic = Picture()
        val words = Text("QQ怎么了")
        assertNull(KuchiguseCore.rewriteForChat(listOf(Part(words), Part(picElement = pic)), cfg, group, true, 2, 100, window))
        assertEquals("QQ怎么了", words.content)
        assertEquals("", pic.summary)
    }
}
