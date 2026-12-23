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
import org.junit.Test
import uk.jj.torusgallery.core.TestKit.ascii
import uk.jj.torusgallery.core.TestKit.cat
import uk.jj.torusgallery.core.TestKit.exifOf
import uk.jj.torusgallery.core.TestKit.kinds
import uk.jj.torusgallery.core.TestKit.pictureBytes
import uk.jj.torusgallery.core.TestKit.res
import uk.jj.torusgallery.core.TestKit.seg
import uk.jj.torusgallery.core.TestKit.sef

class JpegTest {
    private val full = res("full.jpg")
    private val default = Policy()

    private fun cats(b: ByteArray): Int = Jpeg.inspect(ArraySrc(b), null).cats

    @Test
    fun sampleReallyHoldsEverything() {
        val r = Jpeg.inspect(ArraySrc(full), null)
        val want = Cat.LOCATION or Cat.DATE or Cat.DEVICE or Cat.SETTINGS or Cat.THUMBNAIL or Cat.SAMSUNG or
            Cat.OTHER or Cat.ROTATION or Cat.COLOUR
        assertEquals(want, r.cats)
        assertTrue(r.findings.any { it.cat == Cat.LOCATION && it.detail.startsWith("53.48") })
        assertTrue(r.findings.any { it.cat == Cat.DEVICE && it.detail.contains("SM-S911B") })
        assertFalse(r.safeUnder(default))
    }

    @Test
    fun defaultLeavesOnlyRotationAndColour() {
        val out = Jpeg.clean(full, default)
        TestKit.save("full-default.jpg", out)
        assertEquals(Cat.ROTATION or Cat.COLOUR, cats(out))
        assertTrue(Jpeg.inspect(ArraySrc(out), default).safeUnder(default))
        assertArrayEquals(pictureBytes(full), pictureBytes(out))
        assertEquals(listOf(Jpeg.Kind.JFIF, Jpeg.Kind.EXIF, Jpeg.Kind.ICC), kinds(out))
        val ex = exifOf(out)!!
        assertEquals(listOf(0x0112), ex.ifd0.map { it.tag })
        assertTrue(ex.exif.isEmpty() && ex.gps.isEmpty() && ex.ifd1.isEmpty() && ex.thumbnail == null)
        // Nothing of the private text survives anywhere in the file.
        for (word in listOf("samsung", "SM-S911B", "2026:11:18", "secret", "MAKERNOTE", "kitchen", "Galaxy", "made by")) {
            assertEquals("found \"$word\"", -1, Bin.indexOf(out, word))
        }
        assertTrue(out.size < full.size)
    }

    @Test
    fun nothingPolicyLeavesNoBlocksAtAll() {
        val out = Jpeg.clean(full, Policy.NOTHING)
        TestKit.save("full-nothing.jpg", out)
        assertEquals(0, cats(out))
        assertEquals(listOf(Jpeg.Kind.JFIF), kinds(out))
        assertArrayEquals(pictureBytes(full), pictureBytes(out))
    }

    @Test
    fun uprightMarkIsNotCarried() {
        // Turn the sample's rotation mark into "already upright": then no EXIF block is needed at all.
        val at = Bin.indexOf(full, "Exif") + 6
        val ex = ExifData.parse(full, at, 60000)!!
        val upright = ExifData(ex.little, ex.ifd0.map { if (it.tag == 0x0112) ExifEntry(0x0112, 3, 1, byteArrayOf(1, 0)) else it }, ex.exif, ex.gps, ex.ifd1, ex.thumbnail)
        assertNull(upright.rebuild(default))
    }

    @Test
    fun eachSwitchKeepsItsOwnKindOnly() {
        val before = exifOf(full)!!
        fun keep(p: Policy, cat: Int): ByteArray {
            val out = Jpeg.clean(full, p)
            assertEquals(cat or Cat.ROTATION or Cat.COLOUR, cats(out))
            assertTrue(Jpeg.inspect(ArraySrc(out), p).safeUnder(p))
            assertFalse(Jpeg.inspect(ArraySrc(out), default).safeUnder(default))
            assertArrayEquals(pictureBytes(full), pictureBytes(out))
            return out
        }
        val loc = exifOf(keep(Policy(location = true), Cat.LOCATION))!!
        // The satellites' time and date are a date: they go with the date switch, not the place.
        val place = before.gps.filter { it.tag != 0x07 && it.tag != 0x1D }
        assertEquals(before.gps.size - 2, place.size)
        assertEquals(place.map { it.tag }, loc.gps.map { it.tag })
        for (e in place) assertArrayEquals(e.value, loc.gps.first { it.tag == e.tag }.value)

        val date = exifOf(keep(Policy(date = true), Cat.DATE))!!
        assertEquals(listOf(0x0112, 0x0132), date.ifd0.map { it.tag })
        assertEquals(listOf(0x9003, 0x9004, 0x9010, 0x9291), date.exif.map { it.tag })

        val dev = exifOf(keep(Policy(device = true), Cat.DEVICE))!!
        assertEquals(listOf(0x010F, 0x0110, 0x0112, 0x0131), dev.ifd0.map { it.tag })
        assertEquals(listOf(0xA434), dev.exif.map { it.tag })

        val set = exifOf(keep(Policy(settings = true), Cat.SETTINGS))!!
        assertTrue(set.exif.map { it.tag }.containsAll(listOf(0x829A, 0x829D, 0x8827, 0x920A)))
        assertFalse(set.exif.any { it.tag == 0x9286 || it.tag == 0xA420 || it.tag == 0x927C })

        val th = exifOf(keep(Policy(thumbnail = true), Cat.THUMBNAIL))!!
        assertArrayEquals(before.thumbnail, th.thumbnail)

        val sam = exifOf(keep(Policy(samsung = true), Cat.SAMSUNG))!!
        assertArrayEquals(before.exif.first { it.tag == 0x927C }.value, sam.exif.first { it.tag == 0x927C }.value)
    }

    @Test
    fun ownerCommentAndSerialAreNeverKept() {
        val all = Policy(true, true, true, true, true, true, true, true, true)
        val out = Jpeg.clean(full, all)
        val ex = exifOf(out)!!
        assertFalse(ex.ifd0.any { it.tag == 0x013B || it.tag == 0x8298 || it.tag == 0x010E })
        assertFalse(ex.exif.any { it.tag == 0x9286 || it.tag == 0xA420 })
        assertEquals(-1, Bin.indexOf(out, "secret comment"))
        assertEquals(0, cats(out) and Cat.OTHER)
    }

    @Test
    fun progressiveBigEndianPicture() {
        val prog = res("progressive.jpg")
        assertTrue(Jpeg.parse(ArraySrc(prog), 0).pieces.count { it.scan } > 1)
        val out = Jpeg.clean(prog, default)
        TestKit.save("progressive-default.jpg", out)
        assertEquals(Cat.ROTATION, cats(out))
        assertArrayEquals(pictureBytes(prog), pictureBytes(out))
        assertFalse(exifOf(out)!!.little)
    }

    @Test
    fun cleaningTwiceChangesNothing() {
        val once = Jpeg.clean(full, default)
        assertArrayEquals(once, Jpeg.clean(once, default))
    }

    @Test
    fun earlyStopOnAFileThatIsPlainlyNotClean() {
        val r = Jpeg.inspect(ArraySrc(full), default)
        assertFalse(r.complete)
        assertFalse(r.safeUnder(default))
        assertTrue(r.cats and Cat.LOCATION != 0)
    }

    @Test
    fun samsungBundleAndMotionClip() {
        val clip = cat(TestKit.be32(24), ascii("ftypmp42"), ByteArray(12), ascii("VIDEO-DATA-VIDEO-DATA"))
        val tail = sef(listOf("MotionPhoto_Data" to clip, "Image_UTC_Data" to ascii("1731911172000")))
        val shot = cat(full, tail)
        assertTrue(cats(shot) and Cat.MOTION != 0)

        // Default: the clip and Samsung's time stamp both go.
        val out = Jpeg.clean(shot, default)
        assertArrayEquals(Jpeg.clean(full, default), out)
        assertEquals(-1, Bin.indexOf(out, "1731911172000"))

        // Clip allowed: it stays exactly where and as it was, and Samsung's time stamp is wiped where it sits.
        val p = Policy(motion = true)
        val kept = Jpeg.clean(shot, p)
        val after = kept.copyOfRange(kept.size - tail.size, kept.size)
        assertEquals(-1, Bin.indexOf(kept, "1731911172000"))
        assertArrayEquals(tail, after.also { ascii("1731911172000").copyInto(it, Bin.indexOf(tail, "1731911172000")) })
        assertEquals(Cat.MOTION or Cat.ROTATION or Cat.COLOUR, cats(kept))
        assertTrue(Jpeg.inspect(ArraySrc(kept), p).safeUnder(p))
        assertArrayEquals(pictureBytes(full), pictureBytes(kept))

        // A bundle with no clip in it is Samsung's data, not a motion photo.
        val plain = cat(full, sef(listOf("Image_UTC_Data" to ascii("1731911172000"))))
        assertTrue(cats(plain) and Cat.SAMSUNG != 0)
        assertEquals(0, cats(plain) and Cat.MOTION)
        assertArrayEquals(Jpeg.clean(full, default), Jpeg.clean(plain, Policy(motion = true)))
    }

    @Test
    fun unknownDataAfterThePictureGoes() {
        val shot = cat(full, ascii("some other app left this here"))
        assertTrue(cats(shot) and Cat.OTHER != 0)
        assertArrayEquals(Jpeg.clean(full, default), Jpeg.clean(shot, default))
    }

    private fun hdrShot(): Pair<ByteArray, ByteArray> {
        val gainXmp = "http://ns.adobe.com/xap/1.0/\u0000<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF " +
            "xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\"><rdf:Description " +
            "xmlns:hdrgm=\"http://ns.adobe.com/hdr-gain-map/1.0/\" hdrgm:Version=\"1.0\" hdrgm:GainMapMax=\"2.5\"/>" +
            "</rdf:RDF></x:xmpmeta>"
        val gain = TestKit.withSegments(
            res("gain.jpg"),
            seg(0xE1, cat(ascii("Exif\u0000\u0000"), ascii("II*\u0000"), TestKit.le32(8), TestKit.le16(0), TestKit.le32(0))),
            seg(0xE1, gainXmp.toByteArray()),
        )
        val depth = res("tiny.jpg")
        return cat(full, gain, ByteArray(6), depth) to gain
    }

    @Test
    fun hdrLayerIsKeptAndFoundAgain() {
        val (shot, gain) = hdrShot()
        val before = Jpeg.inspect(ArraySrc(shot), null)
        assertTrue(before.cats and Cat.SAMSUNG != 0)

        val out = Jpeg.clean(shot, default)
        TestKit.save("hdr-default.jpg", out)
        assertEquals(Cat.ROTATION or Cat.COLOUR, cats(out))
        assertTrue(Jpeg.inspect(ArraySrc(out), default).safeUnder(default))
        assertArrayEquals(pictureBytes(full), pictureBytes(out))
        assertEquals(listOf(Jpeg.Kind.JFIF, Jpeg.Kind.EXIF, Jpeg.Kind.XMP, Jpeg.Kind.MPF, Jpeg.Kind.ICC), kinds(out))

        // Follow the picture index the way a viewer would, and land on the HDR layer.
        val src = ArraySrc(out)
        val img = Jpeg.parse(src, 0)
        val mpf = img.pieces.first { !it.scan && Jpeg.kindOf(src, it) == Jpeg.Kind.MPF }
        val base = mpf.start.toInt() + 8
        assertEquals("MM", String(out, base, 2))
        val entries = base + 50
        assertEquals(img.end, Bin.u32be(out, entries + 4))
        val gainLen = Bin.u32be(out, entries + 20)
        val gainAt = base + Bin.u32be(out, entries + 24)
        assertEquals(img.end, gainAt)
        assertEquals(out.size.toLong(), gainAt + gainLen)
        assertArrayEquals(pictureBytes(gain), pictureBytes(out, gainAt))
        // The layer keeps its own HDR note and loses its EXIF block.
        assertEquals(listOf(Jpeg.Kind.XMP, Jpeg.Kind.JFIF), kinds(out, gainAt))
        assertTrue(String(out).contains("Item:Length=\"$gainLen\""))

        // The extra picture (a depth map, say) is gone.
        assertEquals(2, countPictures(out))
    }

    @Test
    fun hdrLayerGoesWhenColourIsNotAllowed() {
        val (shot, _) = hdrShot()
        val out = Jpeg.clean(shot, Policy.NOTHING)
        assertEquals(0, cats(out))
        assertEquals(1, countPictures(out))
    }

    @Test
    fun samsungExtrasKeepTheTailAndTheIndexStillPoints() {
        val (shot, gain) = hdrShot()
        // Give the sample a picture index like the camera writes, pointing at the HDR layer.
        val mpfBody = ByteArray(86)
        "MPF\u0000MM".forEachIndexed { i, c -> mpfBody[i] = c.code.toByte() }
        Bin.put16be(mpfBody, 6, 42); Bin.put32be(mpfBody, 8, 8); Bin.put16be(mpfBody, 12, 1)
        Bin.put16be(mpfBody, 14, 0xB002); Bin.put16be(mpfBody, 16, 7); Bin.put32be(mpfBody, 18, 32); Bin.put32be(mpfBody, 22, 50)
        val withIndex = TestKit.withSegments(shot, seg(0xE2, mpfBody))
        val base = 2 + 8
        val gainAt = Bin.indexOf(withIndex, "hdrgm:Version").let { hit ->
            var i = hit
            while (!(withIndex[i] == 0xFF.toByte() && withIndex[i + 1] == 0xD8.toByte())) i--
            i
        }
        Bin.put32be(withIndex, base + 50 + 16 + 4, gain.size.toLong())
        Bin.put32be(withIndex, base + 50 + 16 + 8, (gainAt - base).toLong())

        val p = Policy(samsung = true)
        val out = Jpeg.clean(withIndex, p)
        val src = ArraySrc(out)
        val img = Jpeg.parse(src, 0)
        val mpf = img.pieces.first { !it.scan && Jpeg.kindOf(src, it) == Jpeg.Kind.MPF }
        val newBase = mpf.start.toInt() + 8
        val newGainAt = newBase + Bin.u32be(out, newBase + 50 + 16 + 8).toInt()
        assertEquals(0xFF.toByte(), out[newGainAt]); assertEquals(0xD8.toByte(), out[newGainAt + 1])
        // The HDR layer is where it was, with the picture untouched and only its own EXIF block wiped.
        val kept = out.copyOfRange(newGainAt, newGainAt + gain.size)
        assertArrayEquals(pictureBytes(gain), pictureBytes(kept))
        assertEquals(-1, Bin.indexOf(kept, "Exif"))
        assertEquals(img.end, Bin.u32be(out, newBase + 50 + 4))
        assertEquals(3, countPictures(out))
        assertEquals(-1, Bin.indexOf(out, "2026:11:18"))
    }

    private fun countPictures(b: ByteArray): Int {
        val src = ArraySrc(b)
        return 1 + Jpeg.extras(src, Jpeg.parse(src, 0).end).count { it is Jpeg.Embedded }
    }

    @Test
    fun brokenFilesAreRefusedNotMangled() {
        for (bad in listOf(full.copyOf(5000), ascii("not a jpeg at all"), full.copyOfRange(0, 2))) {
            try {
                Jpeg.clean(bad, default)
                throw AssertionError("should have been refused")
            } catch (e: BadFile) {
            }
        }
        assertNotNull(Jpeg.clean(res("tiny.jpg"), default))
    }
}
