// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.util.Locale
import java.util.TimeZone

/**
 * Groups photos by the day or month they were taken, for the headings in the
 * photo grid. Pure arithmetic, no calendar objects, so tens of thousands of
 * photos are grouped in a blink.
 */
object Timeline {
    private const val DAY_MS = 86_400_000L
    private val MONTHS = arrayOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December",
    )
    private val DAYS = arrayOf("Thu", "Fri", "Sat", "Sun", "Mon", "Tue", "Wed") // 1 Jan 1970 was a Thursday

    /** Whole days since 1 January 1970, counted on the phone's own clock. */
    fun dayNumber(time: Long, zone: TimeZone): Long = Math.floorDiv(time + zone.getOffset(time), DAY_MS)

    /** Year, month (1-12) and day of the month for a day number. */
    fun civil(dayNumber: Long): IntArray {
        val z = dayNumber + 719468
        val era = Math.floorDiv(z, 146097L)
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
        val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
        val y = (yoe + era * 400 + (if (m <= 2) 1 else 0)).toInt()
        return intArrayOf(y, m, d)
    }

    /** A number that is the same for every day in one month. */
    fun monthNumber(dayNumber: Long): Int {
        val c = civil(dayNumber)
        return c[0] * 12 + (c[1] - 1)
    }

    fun monthName(month: Int): String = MONTHS[(month - 1).coerceIn(0, 11)]

    fun monthLabel(dayNumber: Long): String {
        val c = civil(dayNumber)
        return MONTHS[c[1] - 1] + " " + c[0]
    }

    /** "Today", "Yesterday", "Wed 18 Nov", or with the year when it is not this year. */
    fun dayLabel(dayNumber: Long, today: Long): String {
        if (dayNumber == today) return "Today"
        if (dayNumber == today - 1) return "Yesterday"
        val c = civil(dayNumber)
        val wd = DAYS[Math.floorMod(dayNumber, 7L).toInt()]
        val base = wd + " " + c[2] + " " + MONTHS[c[1] - 1].substring(0, 3)
        return if (c[0] == civil(today)[0]) base else base + " " + c[0]
    }

    /** One heading and the run of photos under it. */
    class Section(val label: String, val start: Int, val count: Int, val dayNumber: Long)

    /**
     * Splits a list of photo times (newest first) into runs that share a day,
     * or a month when [byMonth] is set.
     */
    fun sections(times: LongArray, byMonth: Boolean, now: Long, zone: TimeZone): List<Section> {
        if (times.isEmpty()) return emptyList()
        val today = dayNumber(now, zone)
        val out = ArrayList<Section>()
        var start = 0
        var startDay = dayNumber(times[0], zone)
        var key = if (byMonth) monthNumber(startDay).toLong() else startDay
        fun close(end: Int) {
            val label = if (byMonth) monthLabel(startDay) else dayLabel(startDay, today)
            out.add(Section(label, start, end - start, startDay))
        }
        for (i in 1 until times.size) {
            val d = dayNumber(times[i], zone)
            val k = if (byMonth) monthNumber(d).toLong() else d
            if (k != key) {
                close(i)
                start = i
                startDay = d
                key = k
            }
        }
        close(times.size)
        return out
    }

    /** "3:07" or "1:02:45" for a video's length. */
    fun duration(ms: Long): String {
        val s = (ms + 500) / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec)
        else String.format(Locale.ROOT, "%d:%02d", m, sec)
    }

    fun sizeText(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> String.format(Locale.UK, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
        bytes >= 1024L * 1024 -> String.format(Locale.UK, "%.1f MB", bytes / (1024.0 * 1024))
        bytes <= 0 -> "0 KB"
        else -> "${1 + (bytes - 1) / 1024} KB"
    }
}
