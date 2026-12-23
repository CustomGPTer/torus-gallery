// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jj.torusgallery.core.TestKit.ascii
import uk.jj.torusgallery.core.TestKit.be32
import uk.jj.torusgallery.core.TestKit.cat
import uk.jj.torusgallery.core.TestKit.seg
import uk.jj.torusgallery.core.TestKit.sef

/** Details that used to slip through the cleaning. */
class CleanFixesTest {
    private fun res(n: String) = javaClass.classLoader!!.getResourceAsStream(n)!!.readBytes()
    private fun cats(b: ByteArray, p: Policy? = null) = Media.inspect(ArraySrc(b), p).cats
    private val plain get() = Jpeg.clean(res("full.jpg"), Policy(colour = false, rotation = false))

    private fun box(type: String, body: ByteArray) = cat(be32(body.size + 8L), ascii(type), body)
    private fun be32(v: Long) = TestKit.be32(v)
    /** A small but whole video: when it was made in its header, and where in its user data. */
    private fun clip(): ByteArray {
        val mvhd = box("mvhd", cat(be32(0), be32(0xDEADBEEFL), be32(0xDEADBEEFL), ByteArray(88)))
        val udta = box("udta", box("\u00A9xyz", ascii("+51.5000-002.0000/")))
        return cat(box("ftyp", cat(ascii("isom"), be32(0), ascii("isom"))), box("moov", cat(mvhd, udta)), box("mdat", ascii("PICTURES-AND-SOUND")))
    }
    private fun xmp(inner: String) = seg(0xE1, ascii("http://ns.adobe.com/xap/1.0/\u0000$inner"))
    private fun head(body: String, attrs: String = "") = "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">" +
        "<rdf:Description xmlns:GCamera=\"http://ns.google.com/photos/1.0/camera/\" GCamera:MotionPhoto=\"1\"$attrs>$body</rdf:Description></rdf:RDF></x:xmpmeta>"

    @Test fun aPreviewInsideTheJfifBlockGoes() {
        val thumb = ByteArray(3 * 4 * 4) { 77 }
        val jfif = seg(0xE0, cat(ascii("JFIF\u0000"), byteArrayOf(1, 1, 0, 0, 1, 0, 1, 4, 4), thumb))
        val bare = Jpeg.parse(ArraySrc(plain), 0).pieces.filter { Jpeg.kindOf(ArraySrc(plain), it) != Jpeg.Kind.JFIF }
        val shot = cat(ascii("").let { byteArrayOf(0xFF.toByte(), 0xD8.toByte()) }, jfif, *bare.map { plain.copyOfRange(it.start.toInt(), (it.start + it.len).toInt()) }.toTypedArray(), byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        assertTrue(cats(shot) and Cat.THUMBNAIL != 0)
        val out = Jpeg.clean(shot, Policy())
        assertEquals(0, cats(out) and Cat.THUMBNAIL)
        assertEquals(-1, Bin.indexOf(out, "MMMMMM"))
        assertTrue(Bin.indexOf(Jpeg.clean(shot, Policy(thumbnail = true)), "MMMMMM") > 0)
    }

    @Test fun wordsHiddenInMotionNotesAreFound() {
        for (bad in listOf(head("<!-- home of J Smith -->"), head("Taken at home"), head("", " GCamera:Owner=\"J Smith\""), head("", " GCamera:MicroVideo=\"J Smith\""), head("", " GCamera:MicroVideo=\"1731911172000\""))) {
            val shot = TestKit.withSegments(plain, xmp(bad))
            assertTrue(bad, cats(shot) and Cat.OTHER != 0)
            assertFalse(Media.inspect(ArraySrc(shot), Policy()).safeUnder(Policy()))
            assertEquals(0, cats(Jpeg.clean(shot, Policy())) and Cat.OTHER)
        }
        assertEquals(0, cats(TestKit.withSegments(plain, xmp(head("")))) and Cat.OTHER)
    }

    @Test fun aClipStaysFindableWhenItsNotesAreCleaned() {
        val c = clip()
        val list = "<Container:Directory xmlns:Container=\"http://ns.google.com/photos/1.0/container/\" xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\"><rdf:Seq>" +
            "<rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Mime=\"image/jpeg\" Item:Semantic=\"Primary\"/></rdf:li>" +
            "<rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Mime=\"video/mp4\" Item:Semantic=\"MotionPhoto\" Item:Length=\"${c.size}\"/></rdf:li></rdf:Seq></Container:Directory><!-- J Smith -->"
        val shot = cat(TestKit.withSegments(plain, xmp(head(list))), c)
        val p = Policy(motion = true)
        val out = Jpeg.clean(shot, p)
        assertTrue(Bin.indexOf(out, "Item:Length=\"${c.size}\"") > 0)
        assertEquals(-1, Bin.indexOf(out, "Smith"))
        assertTrue(Bin.indexOf(out, "PICTURES-AND-SOUND") > 0)
        assertTrue(Jpeg.inspect(ArraySrc(out), p).safeUnder(p))
    }

    @Test fun aClipKeptLosesItsOwnDateAndPlace() {
        val c = clip()
        val shot = cat(plain, c)
        assertTrue(cats(shot) and Cat.MOTION != 0)
        assertTrue(cats(shot) and Cat.LOCATION != 0)
        assertTrue(cats(shot) and Cat.DATE != 0)
        val p = Policy(motion = true)
        val out = Jpeg.clean(shot, p)
        assertEquals(shot.size, out.size)
        assertEquals(-1, Bin.indexOf(out, "+51.5"))
        assertTrue(Bin.indexOf(out, "PICTURES-AND-SOUND") > 0)
        assertEquals(Cat.MOTION, cats(out))
        assertTrue(Jpeg.inspect(ArraySrc(out), p).safeUnder(p))
    }

    @Test fun samsungsExtrasAloneNeverBringTheClip() {
        val shot = cat(plain, sef(listOf("MotionPhoto_Data" to clip(), "Image_UTC_Data" to ascii("1731911172000"))))
        val p = Policy(samsung = true)
        val out = Jpeg.clean(shot, p)
        assertTrue(Bin.indexOf(out, "1731911172000") > 0)
        assertEquals(-1, Bin.indexOf(out, "PICTURES-AND-SOUND"))
        assertTrue(Jpeg.inspect(ArraySrc(out), p).safeUnder(p))
    }

    @Test fun theAlbumOfMotionPhotosHearsOfOneThatIsNotSafe() {
        val shot = cat(res("full.jpg"), sef(listOf("MotionPhoto_Data" to clip())))
        val r = Jpeg.inspect(ArraySrc(shot), Policy())
        assertFalse(r.complete)
        assertTrue(r.cats and Cat.MOTION != 0)
    }

    @Test fun satelliteTimeCountsAsADate() {
        fun e(tag: Int, type: Int, count: Int, v: ByteArray) = ExifEntry(tag, type, count, v)
        val gps = listOf(
            e(1, 2, 2, ascii("N\u0000")), e(2, 5, 3, ByteArray(24) { 1 }), e(3, 2, 2, ascii("W\u0000")), e(4, 5, 3, ByteArray(24) { 1 }),
            e(7, 5, 3, ByteArray(24) { 1 }), e(0x1D, 2, 11, ascii("2026:11:17\u0000")),
        )
        val ex = ExifData(true, emptyList(), emptyList(), gps, emptyList(), null)
        assertTrue(ex.cats() and Cat.DATE != 0)
        val kept = ExifData.parse(ex.rebuild(Policy(location = true))!!, 0)
        assertNotNull(kept)
        assertEquals(Cat.LOCATION, kept!!.cats())
        assertEquals(listOf(1, 2, 3, 4), kept.gps.map { it.tag })
        assertEquals(6, ExifData.parse(ex.rebuild(Policy(location = true, date = true))!!, 0)!!.gps.size)
    }

    @Test fun aHugePngIsLookedAtWithoutBeingReadWhole() {
        // Pretends to be 1 GB of picture data; asking for all of it at once would fail.
        val start = cat(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A), be32(13), ascii("IHDR"), ByteArray(17), be32(1_000_000_000), ascii("IDAT"))
        val end = cat(ByteArray(4), be32(5), ascii("tEXt"), ascii("hello"), ByteArray(4), be32(0), ascii("IEND"), ByteArray(4))
        val src = object : Src() {
            override val size = start.size + 1_000_000_000L + end.size
            override fun read(pos: Long, dst: ByteArray, off: Int, len: Int) {
                assertTrue(len < 1 shl 20)
                for (i in 0 until len) {
                    val at = pos + i
                    dst[off + i] = if (at < start.size) start[at.toInt()] else if (at >= size - end.size) end[(at - (size - end.size)).toInt()] else 0
                }
            }
        }
        val r = Png.inspect(src)
        assertEquals(Cat.OTHER, r.cats)
        assertArrayEquals(ascii("IHDR"), src.bytes(12, 4))
    }
}
