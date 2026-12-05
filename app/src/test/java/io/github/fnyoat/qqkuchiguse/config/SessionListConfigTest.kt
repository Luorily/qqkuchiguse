/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SessionListConfigTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun editsOnlyTouchTheSelectedList() {
        for (isGroup in listOf(false, true)) {
            for (mode in ListMode.entries) {
                val cfg = KuchiguseConfig(
                    singleListMode = mode, groupListMode = mode,
                    singleWhitelist = setOf("42"), singleBlacklist = setOf("42"),
                    groupWhitelist = setOf("42"), groupBlacklist = setOf("42"),
                )
                val removed = cfg.withSessionListed("42", isGroup, false)
                assertTrue(removed.activeList(isGroup).isEmpty())
                assertEquals(3, removed.sessionListEntryCount)
                assertEquals(removed, cfg.withoutListedIn(isGroup, mode, "42"))
                assertEquals(removed, cfg.withClearedList(isGroup, mode))
                assertEquals(cfg, removed.withSessionListed("42", isGroup, true))
                assertEquals(mode == ListMode.BLACKLIST, removed.enabledForSession("42", isGroup))
            }
        }
    }

    @Test
    fun mergingExternalListEditsPreservesOtherSettings() {
        val edited = KuchiguseConfig(maxLength = 73, singleListMode = ListMode.WHITELIST)
        val disk = KuchiguseConfig(singleBlacklist = setOf("42"), groupWhitelist = setOf("123"))
        assertEquals(edited.copy(singleBlacklist = setOf("42"), groupWhitelist = setOf("123")),
            edited.withSessionListsFrom(disk))
    }

    @Test
    fun firstRunRecognizesMissingConfigWithoutCreatingDirectories() {
        val file = File(folder.root, "qqkuchiguse/config.json")
        assertEquals(ConfigBridge.Load.Missing, ConfigBridge.load(file))
        assertTrue(!file.parentFile!!.exists())
        assertTrue(file.parentFile!!.createNewFile())
        assertTrue(ConfigBridge.load(file) is ConfigBridge.Load.Unreadable)
    }
}
