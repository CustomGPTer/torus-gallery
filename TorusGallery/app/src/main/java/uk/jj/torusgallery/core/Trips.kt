// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

/** One photo for working out trips: when it was taken and where (NaN where it does not say). */
class TripPoint(val id: String, val time: Long, val lat: Double, val lon: Double) {
    val located: Boolean get() = !lat.isNaN() && !lon.isNaN()
}

/** A trip: the photos taken on it (by id), oldest first, and when it began and ended. */
class TripFound(val ids: List<String>, val start: Long, val end: Long, val awayIds: List<String>)

/**
 * Works out trips from where and when photos were taken. Home is the place with the most photos. A trip is a
 * run of photos taken well away from home, with no more than two days between them and no photo at home in
 * the middle. Photos that do not say where they were taken join the trip they fall within.
 */
object Trips {
    const val AWAY_KM = 60.0
    const val HOME_KM = 30.0
    const val MAX_GAP_MS = 2L * 24 * 3600 * 1000
    const val MIN_PHOTOS = 6
    private const val EDGE_MS = 3L * 3600 * 1000

    /** The middle of the area (about 50 km square) with the most photos, or null when none say where. */
    fun home(points: List<TripPoint>): Pair<Double, Double>? {
        val located = points.filter { it.located }
        if (located.isEmpty()) return null
        val best = located.groupBy { Math.round(it.lat * 2) to Math.round(it.lon * 2) }.maxByOrNull { it.value.size }!!.value
        return best.map { it.lat }.average() to best.map { it.lon }.average()
    }

    fun find(points: List<TripPoint>, home: Pair<Double, Double>? = home(points)): List<TripFound> {
        if (home == null) return emptyList()
        val located = points.filter { it.located }.sortedBy { it.time }
        val runs = ArrayList<List<TripPoint>>()
        var run = ArrayList<TripPoint>()
        fun close() {
            if (run.size >= MIN_PHOTOS) runs.add(run)
            run = ArrayList()
        }
        for (p in located) {
            val km = Geo.km(p.lat, p.lon, home.first, home.second)
            when {
                km <= HOME_KM -> close()
                km >= AWAY_KM -> {
                    if (run.isNotEmpty() && p.time - run.last().time > MAX_GAP_MS) close()
                    run.add(p)
                }
            }
        }
        close()
        val byTime = points.sortedBy { it.time }
        return runs.map { r ->
            val start = r.first().time - EDGE_MS
            val end = r.last().time + EDGE_MS
            val inside = byTime.filter { it.time in start..end && (!it.located || Geo.km(it.lat, it.lon, home.first, home.second) > HOME_KM) }
            TripFound(inside.map { it.id }, r.first().time, r.last().time, r.map { it.id })
        }.sortedByDescending { it.start }
    }
}
