// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jj.torusgallery.core.TestKit.ascii
import uk.jj.torusgallery.core.TestKit.be16
import uk.jj.torusgallery.core.TestKit.be32
import uk.jj.torusgallery.core.TestKit.box
import uk.jj.torusgallery.core.TestKit.cat
import uk.jj.torusgallery.core.TestKit.fullBox
import uk.jj.torusgallery.core.TestKit.res
import uk.jj.torusgallery.core.TestKit.sef

/** HEIC photos and MP4 videos: both are files made of boxes, cleaned where they sit. */
class BoxFilesTest {
    private val default = Policy()

    // ------------------------------------------------------------------ HEIC

    private class Heic(val bytes: ByteArray, val pictureAt: Int, val pictureLen: Int, val tailAt: Int)

    /** A hand-built HEIC: a picture item, an EXIF item, an XMP item, then a motion clip and Samsung's bundle. */
    private fun heic(withTail: Boolean = true, version: Int = 1): Heic {
        val picture = ByteArray(5000) { (it * 31 + 7).toByte() }
        val tiff = res("full.jpg").let { j ->
            val at = Bin.indexOf(j, "Exif") + 6
            val len = Bin.u16be(j, at - 8) - 8
            j.copyOfRange(at, at + len)
        }
        val exif = cat(be32(6), ascii("Exif\u0000\u0000"), tiff)
        val xmp = ascii(
            "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">" +
                "<rdf:Description xmlns:xmp=\"http://ns.adobe.com/xap/1.0/\" xmp:CreatorTool=\"Galaxy S23\"/></rdf:RDF></x:xmpmeta>"
        )
        val ftyp = box("ftyp", ascii("heic"), be32(0), ascii("mif1"), ascii("heic"))
        val hdlr = fullBox("hdlr", 0, be32(0), ascii("pict"), ByteArray(12), byteArrayOf(0))
        val pitm = fullBox("pitm", 0, be16(1))
        val iinf = fullBox(
            "iinf", 0, be16(3),
            fullBox("infe", 2, be16(1), be16(0), ascii("hvc1"), byteArrayOf(0)),
            fullBox("infe", 2, be16(2), be16(0), ascii("Exif"), byteArrayOf(0)),
            fullBox("infe", 2, be16(3), be16(0), ascii("mime"), byteArrayOf(0), ascii("application/rdf+xml\u0000")),
        )
        val iprp = box(
            "iprp",
            box("ipco", box("colr", ascii("prof"), ByteArray(40) { 9 }), fullBox("irot", 0)),
        )

        fun iloc(base: Int): ByteArray {
            fun item(id: Int, off: Int, len: Int) =
                cat(be16(id), if (version >= 1) be16(0) else ByteArray(0), be16(0), be16(1), be32(off.toLong()), be32(len.toLong()))
            return fullBox(
                "iloc", version, byteArrayOf(0x44, 0x00), be16(3),
                item(1, base, picture.size),
                item(2, base + picture.size, exif.size),
                item(3, base + picture.size + exif.size, xmp.size),
            )
        }

        fun meta(base: Int) = fullBox("meta", 0, hdlr, pitm, iinf, iloc(base), iprp)
        val mdatBody = ftyp.size + meta(0).size + 8
        val mdat = box("mdat", picture, exif, xmp)
        val head = cat(ftyp, meta(mdatBody), mdat)
        val clip = box("mpvd", ascii("ftypmp42-MOTION-CLIP-BYTES"))
        val bundle = sef(listOf("MotionPhoto_Data" to ascii("x"), "Image_UTC_Data" to ascii("1731911172000")))
        val all = if (withTail) cat(head, clip, bundle) else head
        return Heic(all, mdatBody, picture.size, head.size)
    }

    @Test
    fun heicIsRecognised() {
        val h = heic()
        assertEquals(MediaKind.HEIF, Media.kind(ArraySrc(h.bytes)))
        val r = Media.inspect(ArraySrc(h.bytes), null)
        val want = Cat.LOCATION or Cat.DATE or Cat.DEVICE or Cat.SETTINGS or Cat.THUMBNAIL or Cat.SAMSUNG or
            Cat.OTHER or Cat.ROTATION or Cat.COLOUR or Cat.MOTION
        assertEquals(want, r.cats)
    }

    @Test
    fun heicCleanedInPlace() {
        for (version in listOf(0, 1)) {
            val h = heic(version = version)
            val out = Heif.plan(ArraySrc(h.bytes), default).applyTo(h.bytes)
            // The clip and Samsung's bundle are cut off; nothing before them has moved.
            assertEquals(h.tailAt, out.size)
            assertArrayEquals(
                h.bytes.copyOfRange(h.pictureAt, h.pictureAt + h.pictureLen),
                out.copyOfRange(h.pictureAt, h.pictureAt + h.pictureLen),
            )
            assertArrayEquals(h.bytes.copyOfRange(0, h.pictureAt), out.copyOfRange(0, h.pictureAt))
            val r = Media.inspect(ArraySrc(out), null)
            assertEquals(Cat.ROTATION or Cat.COLOUR, r.cats)
            assertTrue(r.safeUnder(default))
            for (word in listOf("samsung", "SM-S911B", "2026:11:18", "secret", "MAKERNOTE", "Galaxy", "1731911172000", "MOTION-CLIP")) {
                assertEquals("found \"$word\"", -1, Bin.indexOf(out, word))
            }
            // Cleaning again finds nothing to do.
            assertTrue(Heif.plan(ArraySrc(out), default).isEmpty)
        }
    }

    @Test
    fun heicKeepsWhatIsAllowed() {
        val h = heic()
        val p = Policy(location = true, motion = true)
        val out = Heif.plan(ArraySrc(h.bytes), p).applyTo(h.bytes)
        assertEquals(h.bytes.size, out.size)
        val r = Media.inspect(ArraySrc(out), null)
        assertEquals(Cat.LOCATION or Cat.MOTION or Cat.ROTATION or Cat.COLOUR, r.cats)
        assertTrue(r.safeUnder(p))
        assertFalse(r.safeUnder(default))
        assertTrue(r.findings.any { it.cat == Cat.LOCATION && it.detail.startsWith("53.48") })
    }

    @Test
    fun heicWithNoTailKeepsItsLength() {
        val h = heic(withTail = false)
        val out = Heif.plan(ArraySrc(h.bytes), default).applyTo(h.bytes)
        assertEquals(h.bytes.size, out.size)
        assertEquals(Cat.ROTATION or Cat.COLOUR, Media.inspect(ArraySrc(out), null).cats)
    }

    // ------------------------------------------------------------------- MP4

    private val stamp = be32(3_900_000_000L)

    private fun video(moovFirst: Boolean): Triple<ByteArray, Int, Int> {
        val sound = ByteArray(3000) { (it * 13 + 1).toByte() }
        val mdat = box("mdat", sound)
        fun trak(kind: String) = box(
            "trak",
            fullBox("tkhd", 0, stamp, stamp, be32(1), ByteArray(60)),
            box(
                "mdia",
                fullBox("mdhd", 0, stamp, stamp, be32(1000), be32(5000), ByteArray(4)),
                fullBox("hdlr", 0, be32(0), ascii(kind), ByteArray(12), ascii("Handler\u0000")),
            ),
            box("udta", box("name", ascii("Front camera"))),
        )
        val udta = box(
            "udta",
            box("©xyz", be16(18), be16(0x15C7), ascii("+53.4831-002.2446/")),
            box("smta", ByteArray(4), box("mdln", ascii("SM-S911B"))),
            box("auth", ascii("Jon Jackson")),
            ByteArray(4),
        )
        val meta = box("meta", box("keys", ascii("com.apple.quicktime.location.ISO6709 com.android.model")), box("ilst", ascii("+53.4831 SM-S911B")))
        val moov = box("moov", fullBox("mvhd", 0, stamp, stamp, be32(1000), be32(5000), ByteArray(80)), trak("vide"), trak("soun"), udta, meta)
        val ftyp = box("ftyp", ascii("mp42"), be32(0), ascii("isom"), ascii("mp42"))
        val uuid = box("uuid", ByteArray(16) { 5 }, ascii("<x:xmpmeta>edited in SomeApp</x:xmpmeta>"))
        val free = box("free", ascii("left over from an earlier save"))
        val body = if (moovFirst) cat(ftyp, moov, free, mdat, uuid) else cat(ftyp, free, mdat, moov, uuid)
        val all = cat(body, sef(listOf("Image_UTC_Data" to ascii("1731911172000"))))
        val mdatAt = Bin.indexOf(all, "mdat") + 4
        return Triple(all, mdatAt, body.size)
    }

    @Test
    fun videoCleanedInPlace() {
        for (moovFirst in listOf(true, false)) {
            val (v, mdatAt, bodyLen) = video(moovFirst)
            assertEquals(MediaKind.VIDEO, Media.kind(ArraySrc(v)))
            val before = Media.inspect(ArraySrc(v), null)
            assertEquals(Cat.LOCATION or Cat.DATE or Cat.OTHER or Cat.SAMSUNG, before.cats)

            val out = Mp4.plan(ArraySrc(v), default).applyTo(v)
            assertEquals(bodyLen, out.size)
            assertArrayEquals(v.copyOfRange(mdatAt, mdatAt + 3000), out.copyOfRange(mdatAt, mdatAt + 3000))
            val after = Media.inspect(ArraySrc(out), null)
            assertEquals(0, after.cats)
            assertTrue(after.safeUnder(Policy.NOTHING))
            for (word in listOf("53.4831", "SM-S911B", "Jon Jackson", "SomeApp", "left over", "Front camera", "1731911172000")) {
                assertEquals("found \"$word\"", -1, Bin.indexOf(out, word))
            }
            // Every box is still the size it was, so nothing the video relies on has moved.
            val a = Boxes.list(ArraySrc(v), 0, bodyLen.toLong()).boxes
            val b = Boxes.list(ArraySrc(out), 0, out.size.toLong()).boxes
            assertEquals(a.map { it.size }, b.map { it.size })
            assertTrue(Mp4.plan(ArraySrc(out), default).isEmpty)
        }
    }

    @Test
    fun videoKeepsPlaceAndTimeWhenAllowed() {
        val (v, _, _) = video(false)
        val p = Policy(location = true, date = true)
        val out = Mp4.plan(ArraySrc(v), p).applyTo(v)
        val r = Media.inspect(ArraySrc(out), null)
        assertEquals(Cat.LOCATION or Cat.DATE, r.cats)
        assertTrue(Bin.indexOf(out, "+53.4831-002.2446/") > 0)
        assertEquals(-1, Bin.indexOf(out, "SM-S911B"))
        assertEquals(-1, Bin.indexOf(out, "Jon Jackson"))
    }

    @Test
    fun extraDataTrackIsReportedNotHidden() {
        val (v, _, _) = video(false)
        val at = Bin.indexOf(v, "soun")
        "meta".forEachIndexed { i, c -> v[at + i] = c.code.toByte() }
        val out = Mp4.plan(ArraySrc(v), default).applyTo(v)
        val r = Media.inspect(ArraySrc(out), null)
        assertEquals(Cat.OTHER, r.cats)
        assertFalse(r.safeUnder(default))
    }

    @Test
    fun realVideosFromAnEncoder() {
        for (name in listOf("real.mp4", "fast.mp4")) {
            val v = res(name)
            val before = Media.inspect(ArraySrc(v), null)
            assertTrue(before.cats and Cat.DATE != 0)
            assertTrue(before.cats and Cat.OTHER != 0)
            val out = Mp4.plan(ArraySrc(v), default).applyTo(v)
            TestKit.save(name.replace(".mp4", "-default.mp4"), out)
            assertEquals(v.size, out.size)
            assertEquals(0, Media.inspect(ArraySrc(out), null).cats)
            for (word in listOf("53.4831", "samsung", "SM-S911B", "secret")) assertEquals(-1, Bin.indexOf(out, word))
        }
    }

    // ----------------------------------------------------------- PNG and WebP

    @Test
    fun pngCleaned() {
        val png = res("shot.png")
        val before = Media.inspect(ArraySrc(png), null)
        assertTrue(before.cats and Cat.OTHER != 0)
        assertTrue(before.cats and Cat.LOCATION != 0)
        val out = Png.clean(png, default)
        TestKit.save("shot-default.png", out)
        assertEquals(Cat.ROTATION or Cat.COLOUR, Media.inspect(ArraySrc(out), null).cats)
        assertEquals(-1, Bin.indexOf(out, "Samsung Capture"))
        assertEquals(-1, Bin.indexOf(out, "SM-S911B"))
        assertEquals(0, Media.inspect(ArraySrc(Png.clean(png, Policy.NOTHING)), null).cats)
        assertArrayEquals(out, Png.clean(out, default))
    }

    @Test
    fun webpCleaned() {
        val webp = res("pic.webp")
        val before = Media.inspect(ArraySrc(webp), null)
        assertTrue(before.cats and Cat.OTHER != 0)
        assertTrue(before.cats and Cat.DEVICE != 0)
        val out = Webp.clean(webp, default)
        TestKit.save("pic-default.webp", out)
        assertEquals(Cat.ROTATION or Cat.COLOUR, Media.inspect(ArraySrc(out), null).cats)
        assertEquals(-1, Bin.indexOf(out, "SM-S911B"))
        assertEquals(-1, Bin.indexOf(out, "kitchen"))
        assertEquals(out.size.toLong(), 8 + Bin.u32le(out, 4))
        assertEquals(0, Media.inspect(ArraySrc(Webp.clean(webp, Policy.NOTHING)), null).cats)
        assertArrayEquals(out, Webp.clean(out, default))
    }

    @Test
    fun otherKindsAreLeftAlone() {
        assertEquals(MediaKind.UNKNOWN, Media.kind(ArraySrc(ascii("GIF89a and then some more bytes"))))
        assertFalse(Media.inspect(ArraySrc(ascii("II*\u0000 a raw file, say, with more bytes")), null).supported)
    }
}
