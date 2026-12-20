// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

class MotionTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun box(type: String, body: ByteArray): ByteArray {
        val size = 8 + body.size
        return byteArrayOf((size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte()) +
            type.toByteArray(Charsets.ISO_8859_1) + body
    }

    private fun video(): ByteArray =
        box("ftyp", "mp42\u0000\u0000\u0000\u0000mp42isom".toByteArray(Charsets.ISO_8859_1)) +
            box("moov", ByteArray(300) { (it * 7).toByte() }) +
            box("mdat", ByteArray(5000) { (it * 13).toByte() })

    private fun still(): ByteArray = javaClass.classLoader!!.getResourceAsStream("tiny.jpg")!!.readBytes()

    private fun write(name: String, vararg parts: ByteArray): File {
        val out = ByteArrayOutputStream()
        for (p in parts) out.write(p)
        return tmp.newFile(name).apply { writeBytes(out.toByteArray()) }
    }

    @Test fun anOrdinaryPhotoHasNoClip() {
        assertNull(Motion.clip(write("plain.jpg", still())))
        assertNull(Motion.clip(write("empty.jpg", ByteArray(0))))
        assertNull(Motion.clip(write("not.jpg", "hello world, this is not a picture at all, not even close to one.....".toByteArray())))
    }

    @Test fun theVideoIsFoundAndWhatFollowsItIsLeftOut() {
        val jpg = still()
        val mp4 = video()
        val samsungName = "MotionPhoto_Data".toByteArray()
        // Samsung's layout: the picture, a name, the video, then its own index ending "SEFT".
        val tail = ByteArray(40) { 3 } + "SEFH".toByteArray() + ByteArray(24) { 9 } + "SEFT".toByteArray()
        val f = write("motion.jpg", jpg, samsungName, mp4, tail)
        val clip = Motion.clip(f)!!
        assertEquals((jpg.size + samsungName.size).toLong(), clip.start)
        assertEquals(mp4.size.toLong(), clip.length)
        val bytes = f.readBytes().copyOfRange(clip.start.toInt(), (clip.start + clip.length).toInt())
        assertArrayEquals(mp4, bytes)
    }

    @Test fun googlesLayoutWithTheVideoAtTheVeryEnd() {
        val jpg = still()
        val mp4 = video()
        val clip = Motion.clip(write("pxl.jpg", jpg, mp4))!!
        assertEquals(jpg.size.toLong(), clip.start)
        assertEquals(mp4.size.toLong(), clip.length)
    }

    @Test fun theWordFtypInsideAPictureIsNotMistakenForAVideo() {
        // Four letters that happen to spell "ftyp", with nothing video-like after them.
        val f = write("odd.jpg", still(), "....ftyp".toByteArray(), ByteArray(200) { 0x7F })
        assertNull(Motion.clip(f))
        // A cut-off video (its last box runs past the end of the file) is refused too.
        val cut = video().let { it.copyOf(it.size - 100) }
        assertNull(Motion.clip(write("cut.jpg", still(), cut)))
    }
}
