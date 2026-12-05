/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.engine

import io.github.fnyoat.qqkuchiguse.config.AffixItem
import io.github.fnyoat.qqkuchiguse.config.AffixKind
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MessagePlanningTest {
    @Test
    fun mixedDecorPreservesWhitespaceAndLineTerminators() {
        val tail = "😂~".repeat(512) + "！ \t\r\n"
        assertEquals("好呀" to tail, KuchiguseEngine.stripTrailingDecor("好呀$tail"))
        assertEquals("好呀😂\n" to "", KuchiguseEngine.stripTrailingDecor("好呀😂\n"))
        assertEquals("好呀 " to "😂?", KuchiguseEngine.stripTrailingDecor("好呀 😂?"))
    }

    @Test
    fun firstOfTwoEquallyLongShortClausesGetsTheOnlyGuarantee() {
        val cfg = KuchiguseConfig(maxLength = 100, stability = 0.0, stabilityMinGuaranteed = 3)
        val plans = KuchiguseEngine.previewChunks("甲，明天见，明天见，", cfg)
        assertEquals(listOf(0.02, 1.0, 0.04), plans.map { it.probability })
    }

    @Test
    fun guaranteedFullLengthClausesKeepTheirOriginalOrder() {
        // 对仗分句使整条通过总闸，其他分句仍按 50% 概率池分配保底。
        val cfg = KuchiguseConfig(
            probabilityExpr = "0.5", maxLength = 3, antithesisEnabled = true,
            stability = 0.0, stabilityMinGuaranteed = 1,
        )
        val plans = KuchiguseEngine.previewChunks("春风、秋雨。甲，明天见，明天见。", cfg)
        assertEquals(listOf(1.0, 0.5 * (2.0 / 3), 1.0, 0.5), plans.map { it.probability })
    }

    @Test
    fun zeroPoolSuppressesGuaranteesInPreviewAndSend() {
        val cfg = KuchiguseConfig(probabilityExpr = "0")
        val text = "今天天气真好。"
        val preview = KuchiguseEngine.previewChunks(text, cfg).single()
        assertEquals(text, preview.result)
        assertEquals(0.0, preview.probability, 0.0)
        assertFalse(preview.hit)
        assertNull(KuchiguseEngine.process(text, cfg))
    }

    @Test
    fun previewLocksTheFirstAffixKindAcrossTheMessage() {
        val cfg = KuchiguseConfig(maxLength = 1, affixes = listOf(
            AffixItem(AffixKind.PREFIX, "前"), AffixItem(AffixKind.SUFFIX, "后"),
        ))
        val plans = KuchiguseEngine.previewChunks("今天晴天，".repeat(20), cfg)
        val first = plans.first().affix
        assertNotNull(first)
        plans.forEach { assertEquals(first, it.affix) }
    }

    @Test
    fun largeWeightsAndSingletonKindFiltersAreSupported() {
        val item = AffixItem(AffixKind.SUFFIX, "喵", Int.MAX_VALUE)
        assertNotNull(KuchiguseEngine.pickWeighted(listOf(item, item.copy(text = "呢"))))
        assertNull(KuchiguseEngine.pickWeighted(listOf(item), onlyKind = AffixKind.PREFIX))
    }
}
