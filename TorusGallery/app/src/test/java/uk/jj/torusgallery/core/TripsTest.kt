// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TripsTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private var n = 0
    private fun at(time: Long, lat: Double, lon: Double) = TripPoint("p${n++}", time, lat, lon)
    private fun nowhere(time: Long) = TripPoint("p${n++}", time, Double.NaN, Double.NaN)

    // Home: Rochdale. Away: Paris, Lake District, Barcelona.
    private val home = 53.617 to -2.155
    private val paris = 48.857 to 2.352
    private val lakes = 54.43 to -3.03
    private val barca = 41.39 to 2.17

    @Test fun tripsAreRunsOfPhotosAwayFromHome() {
        val pts = ArrayList<TripPoint>()
        val t0 = 1_700_000_000_000L
        repeat(40) { pts.add(at(t0 + it * 6 * hour, home.first + (it % 5) * 0.01, home.second)) }
        // Paris for four days, with a video that does not say where it was.
        val paris0 = t0 + 20 * day
        repeat(12) { pts.add(at(paris0 + it * 8 * hour, paris.first, paris.second + it * 0.001)) }
        pts.add(nowhere(paris0 + 30 * hour))
        repeat(5) { pts.add(at(paris0 + 6 * day + it * hour, home.first, home.second)) }
        // A weekend in the Lakes: only four photos, too few to count.
        repeat(4) { pts.add(at(t0 + 40 * day + it * hour, lakes.first, lakes.second)) }
        // Barcelona twice, with a home photo between: two trips.
        repeat(7) { pts.add(at(t0 + 60 * day + it * hour, barca.first, barca.second)) }
        pts.add(at(t0 + 62 * day, home.first, home.second))
        repeat(8) { pts.add(at(t0 + 64 * day + it * hour, barca.first, barca.second)) }

        val h = Trips.home(pts)!!
        assertTrue(Geo.km(h.first, h.second, home.first, home.second) < 10)
        val trips = Trips.find(pts, h)
        assertEquals(3, trips.size)
        // Newest first: the second Barcelona trip, the first, then Paris with its unplaced video.
        assertEquals(8, trips[0].ids.size)
        assertEquals(7, trips[1].ids.size)
        assertEquals(13, trips[2].ids.size)
        assertEquals(12, trips[2].awayIds.size)
    }

    @Test fun aLongGapEndsATrip() {
        val t0 = 1_700_000_000_000L
        val pts = ArrayList<TripPoint>()
        repeat(30) { pts.add(at(t0 + it * hour, home.first, home.second)) }
        repeat(6) { pts.add(at(t0 + 10 * day + it * hour, paris.first, paris.second)) }
        repeat(6) { pts.add(at(t0 + 15 * day + it * hour, paris.first, paris.second)) }
        assertEquals(2, Trips.find(pts).size)
    }

    @Test fun noPlacesMeansNoTrips() {
        assertTrue(Trips.find(List(20) { nowhere(it * hour) }).isEmpty())
    }
}
