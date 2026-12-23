// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The map arithmetic, and the map files that ship inside the app. */
class GeoTest {
    private fun asset(name: String) = File("src/main/assets/map/$name").readBytes()

    @Test fun theMapSquareAndBack() {
        assertEquals(0.5, Geo.x(0.0), 1e-12)
        assertEquals(0.5, Geo.y(0.0), 1e-12)
        assertEquals(0.0, Geo.x(-180.0), 1e-12)
        assertTrue(Geo.y(60.0) < Geo.y(50.0))
        for (lat in listOf(-70.0, -33.9, 0.0, 51.5, 53.48, 78.2)) assertEquals(lat, Geo.lat(Geo.y(lat)), 1e-9)
        for (lon in listOf(-179.0, -2.24, 0.0, 139.7)) assertEquals(lon, Geo.lon(Geo.x(lon)), 1e-9)
        // Past 85 degrees the map stops.
        assertEquals(Geo.y(85.0), Geo.y(89.9), 1e-12)
    }

    @Test fun distancesOnTheGround() {
        // Manchester to London is about 262 km in a straight line.
        assertEquals(262.0, Geo.km(53.4808, -2.2426, 51.5074, -0.1278), 3.0)
        assertEquals(0.0, Geo.km(10.0, 10.0, 10.0, 10.0), 1e-9)
        // A quarter of the way round the world.
        assertEquals(10007.5, Geo.km(0.0, 0.0, 0.0, 90.0), 1.0)
    }

    @Test fun coordinatesWorthKeeping() {
        assertTrue(Geo.usable(53.48, -2.24))
        assertTrue(!Geo.usable(0.0, 0.0))
        assertTrue(!Geo.usable(Double.NaN, 1.0))
        assertTrue(!Geo.usable(91.0, 0.0))
        assertEquals("53.4810, -2.2374", Geo.text(53.48095, -2.23743))
    }

    @Test fun fittingAViewRoundSomePoints() {
        val (cx, cy, world) = Geo.fit(listOf(53.48 to -2.24, 51.51 to -0.13), 1000, 800, 1000.0, 5_000_000.0)
        assertEquals((Geo.x(-2.24) + Geo.x(-0.13)) / 2, cx, 1e-9)
        assertEquals((Geo.y(53.48) + Geo.y(51.51)) / 2, cy, 1e-9)
        // Both points are inside the picture, with room to spare.
        for ((lat, lon) in listOf(53.48 to -2.24, 51.51 to -0.13)) {
            val sx = (Geo.x(lon) - cx) * world + 500
            val sy = (Geo.y(lat) - cy) * world + 400
            assertTrue(sx in 100.0..900.0 && sy in 80.0..720.0)
        }
        // One point alone zooms right in, but no further than allowed.
        assertEquals(5_000_000.0, Geo.fit(listOf(53.48 to -2.24), 1000, 800, 1000.0, 5_000_000.0).third, 1e-6)
        assertEquals(1000.0, Geo.fit(emptyList(), 1000, 800, 1000.0, 5_000_000.0).third, 1e-6)
    }

    @Test fun theTownsListNamesWhereAPhotoWasTaken() {
        val g = Gazetteer.read(asset("towns.bin"))
        assertTrue(g.towns.size > 20000)
        // Biggest first.
        assertTrue(g.towns.zipWithNext().all { (a, b) -> a.population >= b.population })
        fun at(lat: Double, lon: Double) = g.nearest(lat, lon).let { if (it < 0) null else g.towns[it] }
        assertEquals("Rochdale", at(53.6177, -2.1552)!!.name)
        assertEquals("GB", at(53.6177, -2.1552)!!.country)
        assertEquals("Manchester", at(53.4795, -2.2451)!!.name)
        assertEquals("London", at(51.5033, -0.1196)!!.name)
        assertEquals("Paris", at(48.8584, 2.2945)!!.name)
        assertEquals("Macclesfield", at(53.2587, -2.1271)!!.name)
        // Britain and Ireland go down to small places.
        assertTrue(g.towns.count { it.country == "GB" } > 3000)
        // The middle of the Atlantic, and the far side of the date line, are near nothing.
        assertEquals(-1, g.nearest(40.0, -40.0))
        assertEquals(-1, g.nearest(-60.0, 179.9))
        // Something broken reads as an empty list, not a crash.
        assertEquals(0, Gazetteer.read(ByteArray(3)).towns.size)
    }

    @Test fun theOutlinesComeInThreeLevelsOfDetail() {
        val rough = Land.read(asset("land_110.bin"))
        val mid = Land.read(asset("land_50.bin"))
        val fine = Land.read(asset("land_10.bin"))
        assertTrue(rough.rings.size in 200..400)
        assertTrue(mid.rings.size > rough.rings.size && fine.rings.size > mid.rings.size)
        assertTrue(fine.points > 400_000)
        for (land in listOf(rough, mid, fine)) {
            for (i in land.rings.indices) {
                val b = land.boxes[i]
                assertTrue(b[0] <= b[2] && b[1] <= b[3])
                assertTrue(b[0] >= -0.001f && b[2] <= 1.001f && b[1] >= 0f && b[3] <= 1f)
                // Every point of an outline lies inside its own box.
                val pts = land.rings[i]
                var j = 0
                while (j < pts.size) {
                    assertTrue(pts[j] >= b[0] - 1e-4f && pts[j] <= b[2] + 1e-4f && pts[j + 1] >= b[1] - 1e-4f && pts[j + 1] <= b[3] + 1e-4f)
                    j += 2
                }
            }
        }
        assertEquals(0, Land.read(ByteArray(2)).rings.size)
    }

    @Test fun packedNumbers() {
        val p = Packed(byteArrayOf(0x00, 0x7F, 0x80.toByte(), 0x01, 0x01, 0x02, 0x03))
        assertEquals(0L, p.varint())
        assertEquals(127L, p.varint())
        assertEquals(128L, p.varint())
        assertEquals(-1L, p.signed())
        assertEquals(1L, p.signed())
        assertEquals(-2L, p.signed())
        assertTrue(p.done)
    }

    @Test fun everyPlaceFitsEvenOnAWideScreen() {
        val points = listOf(64.1 to -21.9, -33.9 to 151.2, -34.6 to -58.4)
        for ((w, h) in listOf(1080 to 1600, 2400 to 700)) {
            val (cx, cy, world) = Geo.fit(points, w, h, 1.0, 1e12)
            for ((la, lo) in points) {
                assertTrue(kotlin.math.abs(Geo.x(lo) - cx) * world <= w / 2.0)
                assertTrue(kotlin.math.abs(Geo.y(la) - cy) * world <= h / 2.0)
            }
        }
    }
}
