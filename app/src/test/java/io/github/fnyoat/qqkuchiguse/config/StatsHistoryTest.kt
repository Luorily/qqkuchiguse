/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.config

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone
import org.junit.Assert.*
import org.junit.Test

class StatsHistoryTest {
    private fun date(year: Int, month: Int, day: Int, zone: String = "Asia/Shanghai") =
        GregorianCalendar(TimeZone.getTimeZone(zone)).apply {
            clear()
            set(year, month - 1, day, 12, 0, 0)
        }

    @Test fun windowsAndHoursExpireOnLocalDatesButAllTimeTotalRemains() {
        val history = StatsHistory()
        for ((index, key) in listOf("2025-12-01", "2025-12-03", "2025-12-25", "2025-12-26", "2026-01-01").withIndex()) {
            val n = 1L shl index
            history.add(key, Counts(n, n, 2 * n, 3 * n, n), 23)
        }
        val now = date(2026, 1, 1)
        val snap = history.snapshot(now)
        assertEquals(31L, snap.total.messages)
        assertEquals(30L, snap.month.messages)
        assertEquals(24L, snap.week.messages)
        assertEquals(16L, snap.today.messages)
        assertEquals(48L, snap.week.suffixes)
        assertEquals(72L, snap.week.replacements)
        assertEquals(16L, snap.todayByHour[23])
        assertEquals(24L, snap.weekByHour[23])
        assertEquals("2025-12-03", snap.days.first().first)
        assertEquals("2026-01-01", snap.days.last().first)
        assertEquals(30, snap.days.size)
        assertEquals(4, history.days.size)
        assertEquals(1, now.get(Calendar.DAY_OF_MONTH))
        val next = history.snapshot(date(2026, 1, 2))
        assertEquals(0L, next.today.messages)
        assertEquals(16L, next.week.kaomoji)
        assertEquals(31L, next.total.messages)
        assertEquals(24L, snap.weekByHour[23])
    }

    @Test fun mergesBatchesAndDoesNotInventHoursForUntrackedMessages() {
        val history = StatsHistory()
        val pending = StatsHistory()
        history.add("2026-01-01", Counts(1, prefixes = 2), null)
        pending.add("2026-01-01", Counts(1, suffixes = 3), 8)
        pending.add("2026-01-01", Counts(1, kaomoji = 1), 8)
        history.merge(pending)
        val data = history.snapshot(date(2026, 1, 1))
        assertEquals(Counts(3, 2, 3, 0, 1), data.today)
        assertEquals(2L, data.todayByHour.sum())
        assertEquals(2L, data.todayByHour[8])
    }

    @Test fun leapDayAndDaylightSavingDoNotDuplicateCalendarCells() {
        for (month in listOf(3, 11)) {
            val days = StatsHistory().snapshot(date(2024, month, 15, "America/New_York")).days
            assertEquals(30, days.map { it.first }.distinct().size)
            if (month == 3) assertTrue(days.any { it.first == "2024-02-29" })
        }
    }
}
