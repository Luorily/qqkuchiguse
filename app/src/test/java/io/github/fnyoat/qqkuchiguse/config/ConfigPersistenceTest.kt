/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.config

import org.junit.Assert.*
import org.junit.Test

class ConfigPersistenceTest {
    @Test fun roundTripPreservesTheCatalogAndEveryNewOption() {
        val defaults = KuchiguseConfig()
        val changed = defaults.copy(
            scope = Scope.LAST_SENTENCE, ignoreIpv4 = false, commandIgnore = false,
            suffixBlockKeywords = listOf("收到", "好的"), strongIgnoreChineseOnly = true,
            imageDescIgnoreScope = true, botChinesePeriod = true, botPeriod = "～！",
            statisticsEnabled = true, statsHourlyEnabled = true, themeColor = 0xFFD34D8D.toInt(),
            kaomojiProbability = 77, kaomojiEnabled = false, kaomojiMatchTone = false,
            kaomojiList = listOf("ฅ´ ꄃ ฅ՞", "自定义  表情", "ʢᴗ.ᴗʡᶻ"), singleWhitelist = setOf("u_example"),
        )
        for (config in listOf(defaults, changed, changed.copy(kaomojiList = emptyList()))) {
            assertEquals(config, KuchiguseConfig.decode(config.toJson()))
        }
    }

    @Test fun legacyConfigKeepsItsCustomizationsAndReceivesSafeDefaults() {
        val old = KuchiguseConfig.decode(
            """{"tics":["咕"],"scope":"whole","ignoreUrl":false,"groupBlacklist":["123"],"probability":"0.4"}"""
        )
        assertEquals("咕", old.affixes.single().text)
        assertEquals(Scope.WHOLE_MESSAGE, old.scope)
        assertEquals("0.4", old.probabilityExpr)
        assertFalse(old.ignoreIpv4)
        assertTrue(old.commandIgnore)
        assertFalse(old.statisticsEnabled)
        assertFalse(old.imageDescIgnoreScope)
        assertFalse(old.enabledForSession("123", true))
        assertTrue(old.kaomojiEnabled)
        assertEquals(20, old.kaomojiProbability)
        assertEquals(38, old.kaomojiList.size)
        assertTrue(KuchiguseConfig.decode("""{"affixes":[]}""").affixes.isEmpty())
    }

    @Test fun invalidValuesAreConstrainedWithoutLosingInternalWhitespace() {
        val decoded = KuchiguseConfig.decode(
            """{"kaomojiList":["  ^  ᴗ  ^  ", " ^  ᴗ  ^", null, "", 4, "abc\ndef"], "kaomojiProbability":150, "botPeriod":"  ", "scope":"future"}"""
        )
        assertEquals(listOf("^  ᴗ  ^", "abc", "def"), decoded.kaomojiList)
        assertEquals(100, decoded.kaomojiProbability)
        assertEquals("。", decoded.botPeriod)
        assertEquals(Scope.PER_SENTENCE, decoded.scope)
        assertEquals(0, KuchiguseConfig.decode("""{"kaomojiProbability":-1}""").kaomojiProbability)
    }

    @Test fun emptyCaptionKindsDoNotHideLegacyRandomBases() {
        val config = KuchiguseConfig.decode(
            """{"imageDescMode":"main","imageDescRandomBase":true,"imageDescBases":["猫片"],"imageDescKinds":{}}"""
        )
        for (kind in CaptionKind.entries) {
            assertTrue(config.captionRandomBase(kind))
            assertEquals(listOf("猫片"), config.basesFor(kind))
        }
        assertEquals(config, KuchiguseConfig.decode(config.toJson()))
    }

    @Test fun onlyDatesAndAggregateCountsArePersisted() {
        val history = StatsHistory()
        history.add("2026-12-19", Counts(3, 2, 1, 0, 1), 10)
        history.add("2026-12-18", Counts(1, 0, 1, 0, 0), null)
        val text = history.encode()
        val result = StatsHistory.decode(text)
        assertEquals(history.total, result.total)
        assertEquals(history.days.keys, result.days.keys)
        assertEquals(3L, result.days.getValue("2026-12-19").hours[10])
        assertFalse(org.json.JSONObject(text).getJSONObject("days").getJSONObject("2026-12-18").has("hours"))
        assertEquals(setOf("days", "total"), org.json.JSONObject(text).keySet())
    }
}
