/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.config

import io.github.fnyoat.qqkuchiguse.hook.SessionKeys
import org.junit.Assert.*
import org.junit.Test

class ChatStyleConfigTest {
    private val person = ChatTarget("12345", false)
    private val group = person.copy(isGroup = true)

    @Test fun oldConfigsOptIntoNeitherCooldownNorTone() {
        val before = KuchiguseConfig.decode("""{"probability":"0.6","kaomojiProbability":43,"groupBlacklist":["12345"]}""")
        assertEquals(0, before.cooldownSeconds)
        assertFalse(before.emotionalEnabled)
        assertTrue(before.chatStyles.isEmpty())
        assertSame(before, before.styleFor(person).applyTo(before))
        assertFalse(before.enabledForSession(group.key, true))
        assertEquals(43, before.kaomojiProbability)
        assertEquals("0.6", before.probabilityExpr)
    }

    @Test fun roundTripStoresIndependentStylesAndRestoringDefaultsRemovesAnEntry() {
        val mine = ChatStyle(probability = 77, faceRate = 0, suffix = "咪 ～", emotional = false,
            cooldown = 10, lastOnly = true, replaceParticle = true)
        val cfg = KuchiguseConfig(cooldownSeconds = 23, cooldownPercent = 15, emotionalEnabled = true,
            moodSuffixes = mapOf(Mood.SHY to "咪呜", Mood.CURIOUS to "喵嗷？"))
            .withStyle(person, mine).withStyle(group, ChatStyle.ORIGINAL)
            .withStyle(ChatTarget("67890", true), ChatStyle.SWEET)
            .withStyle(ChatTarget("u_something", false), ChatStyle.QUIET)
        val restored = KuchiguseConfig.decode(cfg.toJson())
        assertEquals(cfg, restored)
        val resolved = restored.styleFor(person).applyTo(restored)
        assertEquals(0, resolved.kaomojiProbability)
        assertFalse(resolved.emotionalEnabled)
        assertEquals(10, resolved.cooldownSeconds)
        assertEquals(15, resolved.cooldownPercent)
        assertEquals("咪 ～", resolved.affixes.single().text)
        assertEquals(Scope.LAST_SENTENCE, resolved.scope)
        assertEquals(TailParticleMode.REPLACE, resolved.tailParticleMode)
        assertEquals("0.77", resolved.probabilityExpr)
        assertFalse(restored.styleFor(group).applyTo(restored).enabled)
        val reset = restored.withStyle(person, ChatStyle.DEFAULT)
        assertFalse(person in reset.chatStyles)
        assertEquals(ChatStyle.ORIGINAL, reset.styleFor(group))
        assertEquals(ChatStyle.DEFAULT, reset.styleFor(null))
        assertEquals("撒娇", ChatStyle.SWEET.label)
    }

    @Test fun profilesDoNotTurnOnMasterSwitchesOrBypassWhitelists() {
        val off = KuchiguseConfig(enabled = false, kaomojiEnabled = false, singleListMode = ListMode.WHITELIST)
        val profile = ChatStyle.SWEET.applyTo(off)
        assertFalse(profile.enabled)
        assertFalse(profile.kaomojiEnabled)
        assertFalse(profile.copy(enabled = true).enabledForSession(person.key, false))
        val follow = ChatStyle(suffix = "咪").applyTo(off)
        assertEquals(off.probabilityExpr, follow.probabilityExpr)
        assertEquals(off.scope, follow.scope)
        assertEquals(off.tailParticleMode, follow.tailParticleMode)
    }

    @Test fun safelyReadsMalformedStyleAndRangeInputs() {
        val cfg = KuchiguseConfig.decode("""
            {"cooldownSeconds":1000,"cooldownPercent":-12,"moodSuffixes":{"SAD":"  呜喵  ","NEW":"!!","SHY":4},
            "chatStyles":[null,{},{"key":" ","group":true},{"key":"12345","group":"true","original":true},
                {"key":"12345","group":false,"probability":-2,"faceRate":300,"cooldown":999,"suffix":false}]}
        """)
        assertEquals(120, cfg.cooldownSeconds)
        assertEquals(0, cfg.cooldownPercent)
        assertEquals(mapOf(Mood.SAD to "呜喵"), cfg.moodSuffixes)
        assertEquals(mapOf(person to ChatStyle(probability = 0, faceRate = 100, cooldown = 120)), cfg.chatStyles)
        assertNull(ChatTarget.of("0", true))
        assertNull(ChatTarget.of("  ", false))
    }

    @Test fun migratingUidsKeepsNewOverridesAndChatType() {
        val old = ChatTarget("u_friend", false)
        val unchanged = ChatTarget("u_missing", false)
        val styles = mapOf(old to ChatStyle.SWEET, person to ChatStyle.QUIET,
            old.copy(isGroup = true) to ChatStyle.ORIGINAL, unchanged to ChatStyle(faceRate = 1))
        val result = SessionKeys.mapStyles(styles) { if (it == old.key) person.key else null }
        assertEquals(mapOf(person to ChatStyle.QUIET, group to ChatStyle.ORIGINAL, unchanged to ChatStyle(faceRate = 1)), result)
    }
}
