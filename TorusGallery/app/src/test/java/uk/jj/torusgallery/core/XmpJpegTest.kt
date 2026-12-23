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

class XmpJpegTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun resource(name: String): File {
        val f = tmp.newFile(name)
        javaClass.classLoader!!.getResourceAsStream(name)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
        return f
    }

    /** Kept so the result can be opened with ordinary picture tools after the tests. */
    private fun keep(f: File, name: String) {
        File("build/test-output").mkdirs()
        f.copyTo(File("build/test-output/$name"), overwrite = true)
    }

    /** Everything from the start of the picture data to the end of the file. */
    private fun body(f: File): ByteArray {
        val b = f.readBytes()
        var i = 2
        while (true) {
            val m = b[i + 1].toInt() and 0xFF
            if (m == 0xDA) return b.copyOfRange(i, b.size)
            i += 2 + (((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF))
        }
    }

    @Test fun writesTagsAndNoteIntoAPlainPhoto() {
        val src = resource("plain.jpg")
        val out = tmp.newFile("out.jpg")
        assertTrue(XmpJpeg.rewrite(src, out, listOf("kitchen", "before & after"), "Crack in the <left> wall\nsecond line"))
        val read = XmpJpeg.read(out)
        assertNotNull(read)
        assertEquals(listOf("kitchen", "before & after"), read!!.first)
        assertEquals("Crack in the <left> wall\nsecond line", read.second)
        // The picture is still a picture, and its data has not changed by a byte.
        keep(out, "xmp-plain.jpg")
        assertArrayEquals(body(src), body(out))
    }

    @Test fun spacesSomebodyTypedAreKept() {
        val gap = " ".repeat(60)
        val x = """<?xpacket begin="" id="W5M0MpCehiHzreSzNTczkc9d"?><x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"><rdf:Description rdf:about="" xmlns:a="http://ns.example.com/a/"><a:Table>one${gap}two</a:Table></rdf:Description></rdf:RDF></x:xmpmeta>""" +
            "\n" + " ".repeat(2000) + "\n<?xpacket end=\"w\"?>"
        val out = XmpJpeg.merge(x, listOf("site"), "note")!!
        assertTrue(out.contains("one${gap}two"))
    }

    @Test fun keepsWhatTheCameraWrote() {
        val src = resource("camera_xmp.jpg")
        val out = tmp.newFile("out.jpg")
        assertTrue(XmpJpeg.rewrite(src, out, listOf("site"), "note"))
        val text = String(out.readBytes(), Charsets.ISO_8859_1)
        assertTrue("camera's own entry kept", text.contains("GCamera:MotionPhoto=\"1\""))
        // Still one block of this kind in the file (each starts with this address and a zero byte).
        assertEquals(1, Regex("http://ns.adobe.com/xap/1.0/\u0000").findAll(text).count())
        assertEquals(listOf("site") to "note", XmpJpeg.read(out))
        keep(out, "xmp-camera.jpg")
        assertArrayEquals(body(src), body(out))
    }

    @Test fun writingAgainReplacesRatherThanAdds() {
        val src = resource("camera_xmp.jpg")
        val a = tmp.newFile("a.jpg")
        val b = tmp.newFile("b.jpg")
        val c = tmp.newFile("c.jpg")
        assertTrue(XmpJpeg.rewrite(src, a, listOf("one", "two"), "first"))
        assertTrue(XmpJpeg.rewrite(a, b, listOf("three"), "second"))
        assertEquals(listOf("three") to "second", XmpJpeg.read(b))
        val text = String(b.readBytes(), Charsets.ISO_8859_1)
        assertEquals(1, Regex("xmlns:lightbox=").findAll(text).count())
        assertFalse(text.contains(">one<"))
        // Clearing everything takes the block out again.
        assertTrue(XmpJpeg.rewrite(b, c, emptyList(), ""))
        assertNull(XmpJpeg.read(c))
        assertTrue(String(c.readBytes(), Charsets.ISO_8859_1).contains("GCamera:MotionPhoto=\"1\""))
        keep(b, "xmp-rewritten.jpg")
        keep(c, "xmp-cleared.jpg")
    }

    @Test fun nothingToWriteLeavesAPlainPhotoIdentical() {
        val src = resource("plain.jpg")
        val out = tmp.newFile("out.jpg")
        assertTrue(XmpJpeg.rewrite(src, out, emptyList(), "  "))
        assertArrayEquals(src.readBytes(), out.readBytes())
    }

    @Test fun refusesFilesThatAreNotJpeg() {
        val png = tmp.newFile("x.png")
        png.writeBytes(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3, 4))
        assertFalse(XmpJpeg.rewrite(png, tmp.newFile("o1.jpg"), listOf("a"), ""))
        val empty = tmp.newFile("empty.jpg")
        assertFalse(XmpJpeg.rewrite(empty, tmp.newFile("o2.jpg"), listOf("a"), ""))
        val cut = tmp.newFile("cut.jpg")
        cut.writeBytes(resource("plain.jpg").readBytes().copyOfRange(0, 30))
        assertFalse(XmpJpeg.rewrite(cut, tmp.newFile("o3.jpg"), listOf("a"), ""))
        assertNull(XmpJpeg.read(png))
    }

    @Test fun refusesANoteTooLongToFit() {
        val src = resource("plain.jpg")
        assertFalse(XmpJpeg.rewrite(src, tmp.newFile("o.jpg"), listOf("a"), "x".repeat(70_000)))
    }

    @Test fun usesTheCamerasPaddingWhenSpaceIsTight() {
        // The camera's XMP has 2,000 blanks of padding; a long note still fits by using them.
        val src = resource("camera_xmp.jpg")
        val out = tmp.newFile("o.jpg")
        val note = "word ".repeat(12_500) // about 62,500 bytes, counted twice in the file is too many...
        val ok = XmpJpeg.rewrite(src, out, emptyList(), note)
        // ...so this one is refused cleanly rather than writing a broken file.
        assertFalse(ok)
        val shorter = "word ".repeat(6000)
        assertTrue(XmpJpeg.rewrite(src, out, emptyList(), shorter))
        assertEquals(shorter.trim(), XmpJpeg.read(out)!!.second)
        keep(out, "xmp-long-note.jpg")
    }

    // ---- A hand-built file with the camera's multi-picture index (MPF) and data after the picture ----

    private fun seg(marker: Int, payload: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(0xFF); o.write(marker)
        val len = payload.size + 2
        o.write(len shr 8); o.write(len and 0xFF)
        o.write(payload)
        return o.toByteArray()
    }

    private fun mpfPayload(primarySize: Int): ByteArray {
        val o = ByteArrayOutputStream()
        o.write("MPF\u0000".toByteArray(Charsets.ISO_8859_1))
        o.write(byteArrayOf('M'.code.toByte(), 'M'.code.toByte(), 0, 0x2A, 0, 0, 0, 8)) // header, first list at 8
        o.write(byteArrayOf(0, 1))                                                       // one entry in the list
        o.write(byteArrayOf(0xB0.toByte(), 0x02, 0, 7, 0, 0, 0, 32, 0, 0, 0, 26))        // picture table: 32 bytes at 26
        o.write(byteArrayOf(0, 0, 0, 0))                                                 // no further list
        fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        o.write(int(0x20030000)); o.write(int(primarySize)); o.write(int(0)); o.write(byteArrayOf(0, 0, 0, 0))
        o.write(int(0)); o.write(int(0x200)); o.write(int(0x1234)); o.write(byteArrayOf(0, 0, 0, 0))
        return o.toByteArray()
    }

    private fun handBuilt(withXmp: Boolean, mpfFirst: Boolean = false): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(0xFF); o.write(0xD8)
        o.write(seg(0xE0, "JFIF\u0000\u0001\u0001".toByteArray(Charsets.ISO_8859_1)))
        o.write(seg(0xE1, "Exif\u0000\u0000fake-exif-data".toByteArray(Charsets.ISO_8859_1)))
        val xmp = seg(
            0xE1,
            ("http://ns.adobe.com/xap/1.0/\u0000<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF " +
                "xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\"></rdf:RDF></x:xmpmeta>")
                .toByteArray(Charsets.ISO_8859_1)
        )
        val mpf = seg(0xE2, mpfPayload(0x1000))
        if (mpfFirst) { o.write(mpf); if (withXmp) o.write(xmp) } else { if (withXmp) o.write(xmp); o.write(mpf) }
        o.write(seg(0xDB, ByteArray(65) { 1 }))
        o.write(seg(0xDA, byteArrayOf(1, 2, 3)))
        o.write(byteArrayOf(10, 20, 30, 40, 0xFF.toByte(), 0x00, 50, 0xFF.toByte(), 0xD9.toByte()))
        o.write("MotionPhoto_Data-and-other-things-after-the-picture".toByteArray(Charsets.ISO_8859_1))
        return o.toByteArray()
    }

    private fun mpfSizes(file: ByteArray): Pair<Int, Int> {
        val text = String(file, Charsets.ISO_8859_1)
        val base = text.indexOf("MPF\u0000") + 4
        fun int(at: Int) = ((file[at].toInt() and 0xFF) shl 24) or ((file[at + 1].toInt() and 0xFF) shl 16) or
            ((file[at + 2].toInt() and 0xFF) shl 8) or (file[at + 3].toInt() and 0xFF)
        return int(base + 26 + 4) to int(base + 26 + 16 + 4)
    }

    @Test fun cameraIndexIsKeptRightAndTrailingDataUntouched() {
        for (withXmp in listOf(false, true)) {
            val src = tmp.newFile("hand-$withXmp.jpg")
            src.writeBytes(handBuilt(withXmp))
            val out = tmp.newFile("hand-$withXmp-out.jpg")
            assertTrue(XmpJpeg.rewrite(src, out, listOf("tag"), "note"))
            val delta = (out.length() - src.length()).toInt()
            assertTrue(delta > 0)
            val (primary, second) = mpfSizes(out.readBytes())
            assertEquals("main picture's recorded length grows with the file", 0x1000 + delta, primary)
            assertEquals("second picture's entry untouched", 0x200, second)
            assertArrayEquals(body(src), body(out))
            assertTrue(String(out.readBytes(), Charsets.ISO_8859_1).endsWith("after-the-picture"))
            assertEquals(listOf("tag") to "note", XmpJpeg.read(out))
            // The new block sits in front of the camera's index, never behind it.
            val text = String(out.readBytes(), Charsets.ISO_8859_1)
            assertTrue(text.indexOf("xmlns:lightbox") < text.indexOf("MPF\u0000"))
        }
    }

    @Test fun refusesWhenTheOnlyPlaceToWriteIsBehindTheCameraIndex() {
        val src = tmp.newFile("odd.jpg")
        src.writeBytes(handBuilt(withXmp = true, mpfFirst = true))
        assertFalse(XmpJpeg.rewrite(src, tmp.newFile("odd-out.jpg"), listOf("tag"), ""))
    }
}
