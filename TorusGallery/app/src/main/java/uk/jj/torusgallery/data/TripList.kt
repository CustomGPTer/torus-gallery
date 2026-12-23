// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import uk.jj.torusgallery.core.TripPoint
import uk.jj.torusgallery.core.Trips
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** A trip, ready to show: its name ("Paris, June 2025"), its photos newest first, and the one on its card. */
class Trip(val title: String, val items: List<MediaItem>, val cover: MediaItem, /** Its own: the first photo taken away, which is in no other trip. */ val id: String = cover.path)

/** Trips worked out from where photos were taken (read by [Places]). Nothing is stored; it is worked out when shown. */
object TripList {
    fun find(all: List<MediaItem>): List<Trip> {
        val byPath = all.associateBy { it.path }
        val points = all.map { m ->
            val s = Places.of(m)
            TripPoint(m.path, m.time, s?.lat ?: Double.NaN, s?.lon ?: Double.NaN)
        }
        val home = Trips.home(points) ?: return emptyList()
        return Trips.find(points, home).mapNotNull { t ->
            val items = t.ids.mapNotNull { byPath[it] }.sortedByDescending { it.time }
            if (items.isEmpty()) return@mapNotNull null
            val away = t.awayIds.mapNotNull { byPath[it] }
            val place = away.mapNotNull { Places.name(it) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: "A trip"
            val town = place.substringBefore(',').trim()
            Trip("$town, ${span(t.start, t.end)}", items, away.getOrElse(away.size / 2) { items.first() }, t.awayIds.first())
        }
    }

    /** "June 2025", "June to July 2025", "December 2025 to January 2026". */
    internal fun span(start: Long, end: Long): String {
        val a = Calendar.getInstance().apply { timeInMillis = start }
        val b = Calendar.getInstance().apply { timeInMillis = end }
        val month = SimpleDateFormat("MMMM", Locale.UK)
        val monthYear = SimpleDateFormat("MMMM yyyy", Locale.UK)
        return when {
            a.get(Calendar.YEAR) != b.get(Calendar.YEAR) -> monthYear.format(a.time) + " to " + monthYear.format(b.time)
            a.get(Calendar.MONTH) != b.get(Calendar.MONTH) -> month.format(a.time) + " to " + monthYear.format(b.time)
            else -> monthYear.format(a.time)
        }
    }
}
