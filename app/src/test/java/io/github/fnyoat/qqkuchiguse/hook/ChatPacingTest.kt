/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.hook

import io.github.fnyoat.qqkuchiguse.config.ChatTarget
import io.github.fnyoat.qqkuchiguse.hook.ChatPacing.Decision.*
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class ChatPacingTest {
    private val person = ChatTarget("11223344", false)
    private val group = person.copy(isGroup = true)

    @Test fun cooldownUsesMonotonicTimeExactBoundariesAndDoesNotSelfExtend() {
        val window = ChatPacing()
        window.onAffixed(person, 10_000)
        assertEquals(PASS, window.decide(group, 100, 10_001, 8, 0))
        assertEquals(PASS, window.decide(person, 101, 9_999, 8, 0))
        assertEquals(PASS, window.decide(person, 102, 10_200, 0, 0))
        assertEquals(PASS, window.decide(person, 103, 10_201, 8, 100))
        assertEquals(COOLING, window.decide(person, 104, 10_202, 8, 0))
        assertEquals(COOLING, window.decide(person, 105, 17_999, 8, 0))
        assertEquals(PASS, window.decide(person, 106, 18_000, 8, 0))
        assertEquals(REPEATED, window.decide(person, 104, 18_001, 8, 0))
        assertEquals(PASS, window.decide(person, 104, 150_000, 8, 0))
    }

    @Test fun resendingTheBypassedMessageDoesNotConsumeAnotherManualRequest() {
        val window = ChatPacing()
        assertTrue(window.setPending(person, true))
        assertEquals(PASS, window.decide(group, 1, 101, 0, 0))
        assertTrue(window.pending(person))
        assertEquals(ORIGINAL, window.decide(person, 1, 102, 0, 0))
        assertFalse(window.pending(person))
        window.setPending(person, true)
        assertEquals(REPEATED, window.decide(person, 1, 103, 0, 0))
        assertTrue(window.pending(person))
        assertTrue(window.setPending(person, false))
        assertEquals(PASS, window.decide(person, 2, 104, 0, 0))
        window.setPending(person, true)
        window.clear()
        assertFalse(window.pending(person))
        assertEquals(PASS, window.decide(person, 1, 105, 0, 0))
    }

    @Test fun placeholderIdsDoNotBlockFutureMessages() {
        val window = ChatPacing()
        for (id in listOf(0L, -1L)) {
            window.setPending(person, true)
            assertEquals(ORIGINAL, window.decide(person, id, 100, 0, 0))
            assertEquals(PASS, window.decide(person, id, 101, 0, 0))
        }
    }

    @Test fun oneManualRequestHasOneWinnerAcrossConcurrentSenders() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            val window = ChatPacing()
            window.setPending(person, true)
            val decisions = pool.invokeAll((1L..60L).map { id -> Callable {
                window.decide(person, id, 1000, 0, 0)
            } }).map { it.get() }
            assertEquals(1, decisions.count { it == ORIGINAL })
            assertEquals(59, decisions.count { it == PASS })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun twoIndependentMappingsSharePendingCooldownAndRepeatProtection() {
        val file = File.createTempFile("qqkuchiguse-test-", ".bin").also { it.deleteOnExit() }
        try {
            ChatPacing.shared(file, true).use { ui ->
                ChatPacing.shared(file, false).use { service ->
                    ui.setPending(person, true)
                    assertTrue(service.pending(person))
                    assertEquals(ORIGINAL, service.decide(person, 123, 1000, 0, 0))
                    assertFalse(ui.pending(person))
                    assertEquals(REPEATED, ui.decide(person, 123, 1001, 0, 0))
                    ui.onAffixed(group, 2000)
                    assertEquals(COOLING, service.decide(group, 124, 3000, 8, 0))
                    assertTrue(file.length() < 16_384L)
                    assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains(person.key))
                }
            }
        } finally {
            file.delete()
        }
    }

    @Test fun configuredRateIsRelativeAndWaitingRequestsSurviveRegistryEviction() {
        val window = ChatPacing()
        window.setPending(group, true)
        repeat(500) { window.onAffixed(ChatTarget("chat$it", false), 1L + it) }
        assertTrue(window.pending(group))
        window.onAffixed(person, 1_000L)
        val random = Random(111)
        val pass = (1L..5000L).count { window.decide(person, it, 1005, 10, 20, random) == PASS }
        assertTrue(pass in 900..1100)
    }
}
