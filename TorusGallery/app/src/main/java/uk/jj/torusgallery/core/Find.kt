// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.util.Locale
import java.util.TimeZone

/**
 * Search matching. Every word typed has to be found somewhere: in the file's
 * name, its album's name, its tags or note, the words or things in the
 * picture, or the month or year it was taken ("nov 2025").
 */
object Find {
    private val MONTHS = listOf(
        "january", "february", "march", "april", "may", "june",
        "july", "august", "september", "october", "november", "december",
    )

    fun words(text: String): List<String> =
        text.lowercase(Locale.ROOT).split(Regex("[\\s,]+")).filter { it.isNotEmpty() }

    /** 1-12 when [word] is a month's name or its first three letters or more, else 0. */
    fun monthOf(word: String): Int {
        if (word.length < 3) return 0
        for ((i, m) in MONTHS.withIndex()) if (m.startsWith(word)) return i + 1
        return 0
    }

    private fun yearOf(word: String): Int =
        if (word.length == 4 && word.all { it.isDigit() }) word.toInt().takeIf { it in 1990..2100 } ?: 0 else 0

    /**
     * [extra] is everything else known about the photo, already lower-case:
     * its tags and note, the words read in the picture, the things seen in it.
     */
    fun matches(words: List<String>, name: String, album: String, time: Long, zone: TimeZone, extra: String = ""): Boolean {
        if (words.isEmpty()) return true
        val n = name.lowercase(Locale.ROOT)
        val a = album.lowercase(Locale.ROOT)
        var civil: IntArray? = null
        for (w in words) {
            if (n.contains(w) || a.contains(w)) continue
            if (extra.isNotEmpty() && extra.contains(w)) continue
            val c = civil ?: Timeline.civil(Timeline.dayNumber(time, zone)).also { civil = it }
            val m = monthOf(w)
            if (m != 0 && m == c[1]) continue
            val y = yearOf(w)
            if (y != 0 && y == c[0]) continue
            return false
        }
        return true
    }
}
