// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class StampTest {
    @get:Rule val tmp = TemporaryFolder()

    private val london = TimeZone.getTimeZone("Europe/London")

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        Calendar.getInstance(london).apply { clear(); set(y, mo - 1, d, h, mi, 12) }.timeInMillis

    private fun resource(name: String): File {
        val f = tmp.newFile(name)
        javaClass.classLoader!!.getResourceAsStream(name)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
        return f
    }

    // ------------------------------------------------------------------ text

    @Test fun timeReadsLikeTheSamsungWatermark() {
        assertEquals("18 November 2026 5:56 am", Stamp.timeText(at(2026, 11, 18, 5, 56), false, london, Locale.UK))
    }

    @Test fun afternoonMidnightAndNoon() {
        assertEquals("3 July 2026 4:05 pm", Stamp.timeText(at(2026, 7, 3, 16, 5), false, london, Locale.UK))
        assertEquals("1 January 2027 12:00 am", Stamp.timeText(at(2027, 1, 1, 0, 0), false, london, Locale.UK))
        assertEquals("1 January 2027 12:30 pm", Stamp.timeText(at(2027, 1, 1, 12, 30), false, london, Locale.UK))
    }

    @Test fun twentyFourHourClock() {
        assertEquals("18 November 2026 05:56", Stamp.timeText(at(2026, 11, 18, 5, 56), true, london, Locale.UK))
        assertEquals("3 July 2026 16:05", Stamp.timeText(at(2026, 7, 3, 16, 5), true, london, Locale.UK))
    }

    @Test fun cameraTimeIsRead() {
        assertEquals(at(2026, 11, 18, 5, 56), Stamp.exifTime("2026:11:18 05:56:12", london))
        // What the camera wrote is the clock on the wall, so it prints back the same.
        assertEquals(
            "18 November 2026 5:56 am",
            Stamp.timeText(Stamp.exifTime("2026:11:18 05:56:12", london)!!, false, london, Locale.UK),
        )
    }

    @Test fun badCameraTimesAreRefused() {
        assertNull(Stamp.exifTime(null, london))
        assertNull(Stamp.exifTime("", london))
        assertNull(Stamp.exifTime("0000:00:00 00:00:00", london))
        assertNull(Stamp.exifTime("2026:13:40 05:56:12", london))
        assertNull(Stamp.exifTime("not a date at all!!", london))
    }

    @Test fun coordinatesToFivePlaces() {
        assertEquals("53.48012, -2.24310", Stamp.coordsText(53.480123, -2.243099))
        assertEquals("-33.85678, 151.21530", Stamp.coordsText(-33.856784, 151.215297))
    }

    @Test fun whichLinesArePrinted() {
        val here = doubleArrayOf(53.480123, -2.243099)
        assertEquals(listOf("T", "53.48012, -2.24310"), Stamp.lines("T", here, true, true))
        assertEquals(listOf("T"), Stamp.lines("T", here, true, false))
        assertEquals(listOf("53.48012, -2.24310"), Stamp.lines(null, here, false, true))
        // No location in the photo: the time only, or nothing at all.
        assertEquals(listOf("T"), Stamp.lines("T", null, true, true))
        assertEquals(emptyList<String>(), Stamp.lines(null, null, false, true))
        // A location of exactly 0, 0 is an empty reading, not a place.
        assertEquals(listOf("T"), Stamp.lines("T", doubleArrayOf(0.0, 0.0), true, true))
        assertEquals(emptyList<String>(), Stamp.lines("T", here, false, false))
    }

    // ---------------------------------------------------------------- layout

    @Test fun sizeAndPlaceMatchTheSamsungSample() {
        // The sample photo was 1450 x 2576: letters 43.5 high, starting 91 in,
        // sitting on a line 113.5 up from the bottom.
        val l = Stamp.layout(1450, 2576, 1)
        assertEquals(43.5f, l.textSize, 0.3f)
        assertEquals(91f, l.x, 0.6f)
        assertEquals(2462.5f, l.baselines[0], 0.6f)
    }

    @Test fun secondLineGoesUnderneathAndStaysOnThePhoto() {
        val l = Stamp.layout(1450, 2576, 2)
        assertEquals(2462.5f, l.baselines[0], 0.6f)
        assertTrue(l.baselines[1] > l.baselines[0] + l.textSize)
        // Room left under the second line for letters with tails.
        assertTrue(l.baselines[1] + l.textSize * 0.3f < 2576f)
    }

    @Test fun scalesWithThePhotoAndGoesByTheShorterSide() {
        val small = Stamp.layout(1450, 2576, 1)
        val big = Stamp.layout(2900, 5152, 1)
        assertEquals(small.textSize * 2, big.textSize, 0.01f)
        assertEquals(small.x * 2, big.x, 0.01f)
        val wide = Stamp.layout(2576, 1450, 1)
        assertEquals(small.textSize, wide.textSize, 0.01f)
        assertEquals(small.x, wide.x, 0.01f)
        assertEquals(1450 - 113.5f, wide.baselines[0], 0.6f)
    }

    private fun map(v: FloatArray, x: Float, y: Float) =
        Pair(v[0] * x + v[2] * y + v[4], v[1] * x + v[3] * y + v[5])

    @Test fun turnedPhotosAreStampedTheRightWayUp() {
        val w = 400
        val h = 300
        // Stored upright: nothing changes.
        assertEquals(Pair(10f, 20f), map(Stamp.toStored(1, w, h), 10f, 20f))
        // Upside down: the shown bottom-left is the stored top-right.
        assertEquals(Pair(400f, 0f), map(Stamp.toStored(3, w, h), 0f, 300f))
        // Stored on its side, shown 300 wide by 400 high after a clockwise turn:
        // the shown top-left is the stored bottom-left, the shown bottom-left the stored bottom-right.
        assertEquals(Pair(0f, 300f), map(Stamp.toStored(6, w, h), 0f, 0f))
        assertEquals(Pair(400f, 300f), map(Stamp.toStored(6, w, h), 0f, 400f))
        // The other way round.
        assertEquals(Pair(400f, 0f), map(Stamp.toStored(8, w, h), 0f, 0f))
        assertEquals(Pair(0f, 0f), map(Stamp.toStored(8, w, h), 0f, 400f))
        // Mirrored ones.
        assertEquals(Pair(400f, 300f), map(Stamp.toStored(2, w, h), 0f, 300f))
        assertEquals(Pair(0f, 0f), map(Stamp.toStored(4, w, h), 0f, 300f))
        assertEquals(Pair(400f, 0f), map(Stamp.toStored(5, w, h), 0f, 400f))
        assertEquals(Pair(0f, 300f), map(Stamp.toStored(7, w, h), 0f, 400f))
        assertTrue(Stamp.sideways(6) && Stamp.sideways(8) && Stamp.sideways(5) && Stamp.sideways(7))
        assertFalse(Stamp.sideways(1) || Stamp.sideways(3) || Stamp.sideways(2) || Stamp.sideways(4))
    }

    /** Every turn keeps every corner of the shown photo on a corner of the stored picture. */
    @Test fun everyTurnKeepsThePhotoInsideItsFrame() {
        val w = 400
        val h = 300
        for (o in 1..8) {
            val sw = if (Stamp.sideways(o)) h else w
            val sh = if (Stamp.sideways(o)) w else h
            val v = Stamp.toStored(o, w, h)
            val seen = HashSet<Pair<Float, Float>>()
            for ((x, y) in listOf(0f to 0f, sw.toFloat() to 0f, 0f to sh.toFloat(), sw.toFloat() to sh.toFloat())) {
                val p = map(v, x, y)
                assertTrue("turn $o", (p.first == 0f || p.first == w.toFloat()) && (p.second == 0f || p.second == h.toFloat()))
                seen.add(p)
            }
            assertEquals("turn $o", 4, seen.size)
        }
    }

    // ------------------------------------------------------------ JPEG files

    @Test fun ordinaryPhotoIsNotAMotionPhoto() {
        assertFalse(Stamp.isMotionPhoto(resource("plain.jpg")))
        assertFalse(Stamp.isMotionPhoto(resource("tall.jpg")))
    }

    @Test fun standInCameraMotionPhotoIsSpotted() {
        // This test picture carries the camera's own "this is a motion photo" note.
        assertTrue(Stamp.isMotionPhoto(resource("camera_xmp.jpg")))
    }

    @Test fun samsungMotionPhotoIsSpotted() {
        val f = resource("plain.jpg")
        f.appendBytes(ByteArray(300_000) { 7 } + "MotionPhoto_Data".toByteArray() + ByteArray(5000) { 9 } + "SEFT".toByteArray())
        assertTrue(Stamp.isMotionPhoto(f))
    }

    @Test fun motionMarkSplitAcrossTwoReadsIsStillSpotted() {
        // Put the mark across every boundary near the 64 KB read size.
        for (shift in 0..20) {
            val f = tmp.newFile("split$shift.jpg")
            val lead = (1 shl 16) - 10 + shift - 4
            f.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()) + ByteArray(lead) { 1 } +
                "MotionPhoto_Data".toByteArray() + ByteArray(100) { 2 })
            assertTrue("shift $shift", Stamp.isMotionPhoto(f))
        }
    }

    @Test fun googleMotionPhotoIsSpotted() {
        val f = resource("plain.jpg")
        f.appendBytes("<x GCamera:MotionPhoto=\"1\" />".toByteArray())
        assertTrue(Stamp.isMotionPhoto(f))
    }

    @Test fun aFileThatCannotBeReadIsLeftAlone() {
        assertTrue(Stamp.isMotionPhoto(File(tmp.root, "missing.jpg")))
    }

    private fun exifSeg(payload: ByteArray): ByteArray {
        val body = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + payload
        val len = body.size + 2
        return byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len shr 8).toByte(), len.toByte()) + body
    }

    private fun withSegAfterSoi(jpeg: ByteArray, seg: ByteArray): ByteArray =
        jpeg.copyOfRange(0, 2) + seg + jpeg.copyOfRange(2, jpeg.size)

    @Test fun cameraDetailsAreFoundWhole() {
        val plain = resource("plain.jpg").readBytes()
        val seg = exifSeg("II*\u0000 camera details".toByteArray(Charsets.ISO_8859_1))
        val f = tmp.newFile("cam.jpg")
        f.writeBytes(withSegAfterSoi(plain, seg))
        assertArrayEquals(seg, Stamp.exifBlock(f))
    }

    @Test fun photoWithoutDetailsGivesNone() {
        val plain = resource("plain.jpg")
        // The test picture has no camera details of its own.
        assertNull(Stamp.exifBlock(plain))
        assertNull(Stamp.exifBlock(File(tmp.root, "missing.jpg")))
        val junk = tmp.newFile("junk.jpg")
        junk.writeBytes("this is not a picture".toByteArray())
        assertNull(Stamp.exifBlock(junk))
    }

    @Test fun cameraDetailsGoBackOnTheFront() {
        val fresh = resource("plain.jpg")
        val freshBytes = fresh.readBytes()
        val seg = exifSeg(ByteArray(900) { (it % 251).toByte() })
        val out = File(tmp.root, "out.jpg")
        assertTrue(Stamp.withExif(fresh, seg, out))
        val b = out.readBytes()
        // Start of picture, then the camera's details, then the fresh picture untouched.
        assertArrayEquals(freshBytes.copyOfRange(0, 2), b.copyOfRange(0, 2))
        assertArrayEquals(seg, b.copyOfRange(2, 2 + seg.size))
        assertArrayEquals(freshBytes.copyOfRange(2, freshBytes.size), b.copyOfRange(2 + seg.size, b.size))
        assertArrayEquals(seg, Stamp.exifBlock(out))
    }

    @Test fun freshPicturesOwnDetailsGiveWayToTheCameras() {
        val plain = resource("plain.jpg").readBytes()
        val own = exifSeg("fresh".toByteArray())
        val fresh = tmp.newFile("fresh.jpg")
        fresh.writeBytes(withSegAfterSoi(plain, own))
        val cam = exifSeg("camera".toByteArray())
        val out = File(tmp.root, "out2.jpg")
        assertTrue(Stamp.withExif(fresh, cam, out))
        assertArrayEquals(withSegAfterSoi(plain, cam), out.readBytes())
    }

    @Test fun noCameraDetailsMeansAStraightCopy() {
        val plain = resource("plain.jpg").readBytes()
        val own = exifSeg("fresh".toByteArray())
        val fresh = tmp.newFile("fresh3.jpg")
        fresh.writeBytes(withSegAfterSoi(plain, own))
        val out = File(tmp.root, "out3.jpg")
        assertTrue(Stamp.withExif(fresh, null, out))
        assertArrayEquals(fresh.readBytes(), out.readBytes())
    }

    @Test fun somethingThatIsNotAPictureIsRefused() {
        val junk = tmp.newFile("junk2.jpg")
        junk.writeBytes("this is not a picture".toByteArray())
        val out = File(tmp.root, "out4.jpg")
        assertFalse(Stamp.withExif(junk, exifSeg("camera".toByteArray()), out))
        assertFalse(out.exists())
    }

    @Test fun pictureDataAfterTheHeaderIsCarriedByteForByte() {
        // An HDR photo keeps a second small picture after the first; it must come through whole.
        val plain = resource("plain.jpg").readBytes()
        val extra = ByteArrayOutputStream().apply { write(plain); write(plain); write(ByteArray(70_000) { 3 }) }.toByteArray()
        val fresh = tmp.newFile("two.jpg")
        fresh.writeBytes(extra)
        val cam = exifSeg("camera".toByteArray())
        val out = File(tmp.root, "out5.jpg")
        assertTrue(Stamp.withExif(fresh, cam, out))
        assertArrayEquals(withSegAfterSoi(extra, cam), out.readBytes())
        assertNotNull(Stamp.exifBlock(out))
    }
}
