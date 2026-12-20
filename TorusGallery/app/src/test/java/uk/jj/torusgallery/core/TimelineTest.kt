// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

class TimelineTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val london = TimeZone.getTimeZone("Europe/London")

    private fun at(zone: TimeZone, y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0): Long =
        GregorianCalendar(zone).apply { clear(); set(y, m - 1, d, h, min, 0) }.timeInMillis

    @Test fun civilDatesMatchTheCalendar() {
        // Every day across leap years, century years and a year end, checked against Java's own calendar.
        val cal = GregorianCalendar(utc)
        cal.clear()
        cal.set(1999, Calendar.DECEMBER, 25, 0, 0, 0)
        repeat(12_000) {
            val t = cal.timeInMillis
            val c = Timeline.civil(Timeline.dayNumber(t, utc))
            assertArrayEquals(
                intArrayOf(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH)), c
            )
            cal.add(Calendar.DAY_OF_MONTH, 1)
        }
        assertArrayEquals(intArrayOf(1970, 1, 1), Timeline.civil(0))
        assertArrayEquals(intArrayOf(1969, 12, 31), Timeline.civil(-1))
    }

    @Test fun theDayChangesAtMidnightOnThePhonesClock() {
        // 00:30 British Summer Time on 1 July is still 30 June in UTC.
        val t = at(london, 2026, 7, 1, 0, 30)
        assertArrayEquals(intArrayOf(2026, 7, 1), Timeline.civil(Timeline.dayNumber(t, london)))
        assertArrayEquals(intArrayOf(2026, 6, 30), Timeline.civil(Timeline.dayNumber(t, utc)))
    }

    @Test fun dayLabels() {
        val today = Timeline.dayNumber(at(utc, 2026, 11, 19), utc)
        assertEquals("Today", Timeline.dayLabel(today, today))
        assertEquals("Yesterday", Timeline.dayLabel(today - 1, today))
        assertEquals("Tue 17 Nov", Timeline.dayLabel(today - 2, today))
        assertEquals("Wed 19 Nov 2025", Timeline.dayLabel(Timeline.dayNumber(at(utc, 2025, 11, 19), utc), today))
        assertEquals("Thu 1 Jan 1970", Timeline.dayLabel(0, today))
        assertEquals("November 2026", Timeline.monthLabel(today))
    }

    @Test fun photosAreGroupedByDay() {
        val now = at(utc, 2026, 11, 19, 18)
        val times = longArrayOf(
            at(utc, 2026, 11, 19, 17), at(utc, 2026, 11, 19, 9),
            at(utc, 2026, 11, 18, 23),
            at(utc, 2026, 10, 2, 8), at(utc, 2026, 10, 2, 7), at(utc, 2026, 10, 2, 6),
            at(utc, 2025, 10, 2, 6),
        )
        val s = Timeline.sections(times, byMonth = false, now = now, zone = utc)
        assertEquals(listOf("Today", "Yesterday", "Fri 2 Oct", "Thu 2 Oct 2025"), s.map { it.label })
        assertEquals(listOf(0, 2, 3, 6), s.map { it.start })
        assertEquals(listOf(2, 1, 3, 1), s.map { it.count })
        assertEquals(times.size, s.sumOf { it.count })
    }

    @Test fun photosAreGroupedByMonth() {
        val now = at(utc, 2026, 11, 19, 18)
        val times = longArrayOf(
            at(utc, 2026, 11, 19), at(utc, 2026, 11, 1), at(utc, 2026, 10, 31), at(utc, 2025, 11, 30),
        )
        val s = Timeline.sections(times, byMonth = true, now = now, zone = utc)
        assertEquals(listOf("November 2026", "October 2026", "November 2025"), s.map { it.label })
        assertEquals(listOf(2, 1, 1), s.map { it.count })
    }

    @Test fun oldestFirstGroupsTheSameWay() {
        val now = at(utc, 2026, 11, 19, 18)
        val times = longArrayOf(at(utc, 2025, 1, 1), at(utc, 2026, 11, 18, 8), at(utc, 2026, 11, 18, 9), at(utc, 2026, 11, 19))
        val s = Timeline.sections(times, byMonth = false, now = now, zone = utc)
        assertEquals(listOf("Wed 1 Jan 2025", "Yesterday", "Today"), s.map { it.label })
    }

    @Test fun nothingToGroup() {
        assertEquals(0, Timeline.sections(LongArray(0), false, 0L, utc).size)
    }

    @Test fun lengthsAndSizes() {
        assertEquals("0:07", Timeline.duration(7_000))
        assertEquals("3:07", Timeline.duration(187_400))
        assertEquals("1:02:45", Timeline.duration(3_765_000))
        assertEquals("0 KB", Timeline.sizeText(0))
        assertEquals("1 KB", Timeline.sizeText(10))
        assertEquals("3.4 MB", Timeline.sizeText((3.4 * 1024 * 1024).toLong()))
        assertEquals("2.0 GB", Timeline.sizeText(2L * 1024 * 1024 * 1024))
    }
}
