// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Gainmap
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import androidx.heifwriter.HeifWriter
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import uk.jj.torusgallery.core.ArraySrc
import uk.jj.torusgallery.core.Cat
import uk.jj.torusgallery.core.Jpeg
import uk.jj.torusgallery.core.Media
import uk.jj.torusgallery.core.Policy
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Run on a phone or emulator. Each test makes a file with Android's own
 * encoder (an HDR photo, a HEIC photo, a video with a location), cleans it
 * with Torus Gallery, and then asks Android to read the result back: the picture
 * must be the same and the information must be gone.
 */
@RunWith(AndroidJUnit4::class)
class DeviceFormatsTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val dir: File by lazy { File(inst.targetContext.cacheDir, "formats").apply { mkdirs() } }
    private val default = Policy()

    private fun asset(name: String): ByteArray = inst.context.assets.open(name).use { it.readBytes() }

    private fun picture(w: Int, h: Int, seed: Int): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(20 + seed, 40, 90))
        val p = Paint()
        for (i in 0 until w step 16) {
            p.color = Color.rgb((i * 3 + seed) % 256, (i * 7) % 256, 255 - i % 256)
            p.strokeWidth = 9f
            c.drawLine(i.toFloat(), 0f, (w - i).toFloat(), h.toFloat(), p)
        }
        return b
    }

    /** What a camera adds, written with Android's own EXIF writer. */
    private fun addCameraDetails(f: File) {
        val ex = ExifInterface(f)
        ex.setLatLong(53.4831, -2.2446)
        ex.setAttribute(ExifInterface.TAG_MAKE, "samsung")
        ex.setAttribute(ExifInterface.TAG_MODEL, "SM-S911B")
        ex.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:11:18 06:26:12")
        ex.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
        ex.saveAttributes()
    }

    private fun assertNothingPrivate(f: File) {
        val ex = ExifInterface(f)
        assertNull(ex.latLong)
        assertNull(ex.getAttribute(ExifInterface.TAG_MAKE))
        assertNull(ex.getAttribute(ExifInterface.TAG_MODEL))
        assertNull(ex.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertNull(ex.getAttribute(ExifInterface.TAG_GPS_DATESTAMP))
    }

    @Test
    fun hdrPhotoKeepsItsHdrLayer() {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        val base = picture(640, 480, 10)
        val gain = Gainmap(picture(160, 120, 90))
        gain.setRatioMax(4f, 4f, 4f)
        gain.setDisplayRatioForFullHdr(4f)
        base.gainmap = gain
        val shot = File(dir, "hdr.jpg")
        shot.outputStream().use { assertTrue(base.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
        assertTrue("Android did not write an HDR photo", BitmapFactory.decodeFile(shot.path).hasGainmap())

        // Straight from the encoder.
        checkHdr(shot, "hdr-clean.jpg")

        // And with a camera's details added on top, if Android's EXIF writer keeps the layer.
        val withDetails = File(dir, "hdr-details.jpg")
        shot.copyTo(withDetails, overwrite = true)
        addCameraDetails(withDetails)
        if (BitmapFactory.decodeFile(withDetails.path).hasGainmap()) {
            assertNotNull(ExifInterface(withDetails).latLong)
            val out = checkHdr(withDetails, "hdr-details-clean.jpg")
            assertNothingPrivate(out)
            assertEquals(ExifInterface.ORIENTATION_ROTATE_90, ExifInterface(out).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0))
        }

        // Colour and HDR switched off: the layer goes, the picture stays.
        val flat = File(dir, "hdr-flat.jpg")
        flat.writeBytes(Jpeg.clean(shot.readBytes(), Policy.NOTHING))
        val flatBitmap = BitmapFactory.decodeFile(flat.path)
        assertFalse(flatBitmap.hasGainmap())
        assertTrue(BitmapFactory.decodeFile(shot.path).sameAs(flatBitmap))
        assertEquals(0, Media.inspect(flat, null).cats)
    }

    private fun checkHdr(shot: File, name: String): File {
        val before = BitmapFactory.decodeFile(shot.path)
        val out = File(dir, name)
        out.writeBytes(Jpeg.clean(shot.readBytes(), default))
        val after = BitmapFactory.decodeFile(out.path)
        assertTrue("picture changed", before.sameAs(after))
        assertTrue("Android no longer sees the HDR layer", after.hasGainmap())
        val a = before.gainmap!!
        val b = after.gainmap!!
        assertTrue("HDR layer changed", a.gainmapContents.sameAs(b.gainmapContents))
        assertArrayEquals(a.ratioMax, b.ratioMax, 0.0001f)
        assertArrayEquals(a.ratioMin, b.ratioMin, 0.0001f)
        assertArrayEquals(a.gamma, b.gamma, 0.0001f)
        assertEquals(a.displayRatioForFullHdr, b.displayRatioForFullHdr, 0.0001f)
        val report = Media.inspect(out, null)
        assertTrue("not safe: " + report.findings.joinToString { Cat.label(it.cat) + " " + it.detail }, report.safeUnder(default))
        return out
    }

    @Test
    fun heicPhotoFromAndroidsEncoder() {
        val shot = File(dir, "shot.heic")
        val bitmap = picture(640, 480, 30)
        val full = asset("full.jpg")
        val src = ArraySrc(full)
        val piece = Jpeg.parse(src, 0).pieces.first { !it.scan && Jpeg.kindOf(src, it) == Jpeg.Kind.EXIF }
        val exif = full.copyOfRange(piece.start.toInt() + 4, (piece.start + piece.len).toInt())
        try {
            val w = HeifWriter.Builder(shot.path, 640, 480, HeifWriter.INPUT_MODE_BITMAP).setQuality(90).setMaxImages(1).build()
            w.start()
            w.addBitmap(bitmap)
            w.addExifData(0, exif, 0, exif.size)
            w.stop(120_000)
            w.close()
        } catch (e: Exception) {
            assumeNoException("this device cannot make a HEIC photo", e)
        }
        val before = BitmapFactory.decodeFile(shot.path)
        assertNotNull(before)
        assumeTrue("Android's EXIF reader does not see the details in the HEIC it made", ExifInterface(shot).latLong != null)
        val found = Media.inspect(shot, null)
        assertTrue(found.cats and Cat.LOCATION != 0)
        assertTrue(found.cats and Cat.DEVICE != 0)

        val out = File(dir, "shot-clean.heic")
        out.delete()
        Media.clean(shot, out, default)
        assertEquals(shot.length(), out.length())
        val after = BitmapFactory.decodeFile(out.path)
        assertNotNull(after)
        assertTrue("picture changed", before.sameAs(after))
        assertNothingPrivate(out)
        val report = Media.inspect(out, null)
        assertTrue("not safe: " + report.findings.joinToString { Cat.label(it.cat) + " " + it.detail }, report.safeUnder(default))
    }

    @Test
    fun videoFromAndroidsMuxer() {
        val source = File(dir, "source.mp4")
        source.writeBytes(asset("real.mp4"))
        val shot = File(dir, "shot.mp4")
        shot.delete()
        // Re-wrap the sample video with Android's own MP4 writer, giving it a place like a camera does.
        val ex = MediaExtractor()
        ex.setDataSource(source.path)
        val muxer = MediaMuxer(shot.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer.setLocation(53.4831f, -2.2446f)
        val map = HashMap<Int, Int>()
        for (i in 0 until ex.trackCount) {
            ex.selectTrack(i)
            map[i] = muxer.addTrack(ex.getTrackFormat(i))
        }
        muxer.start()
        val buf = ByteBuffer.allocate(1 shl 20)
        val info = MediaCodec.BufferInfo()
        while (true) {
            val n = ex.readSampleData(buf, 0)
            if (n < 0) break
            info.set(0, n, ex.sampleTime, ex.sampleFlags)
            muxer.writeSampleData(map.getValue(ex.sampleTrackIndex), buf, info)
            ex.advance()
        }
        muxer.stop()
        muxer.release()
        ex.release()

        assumeTrue("Android did not record the place", location(shot) != null)
        val found = Media.inspect(shot, null)
        assertTrue(found.cats and Cat.LOCATION != 0)
        val samplesBefore = samples(shot)
        val lengthBefore = duration(shot)

        val edits = Media.planInPlace(shot, default)!!
        assertFalse(edits.isEmpty)
        edits.applyTo(shot)

        assertNull(location(shot))
        assertEquals(lengthBefore, duration(shot))
        assertEquals(samplesBefore, samples(shot))
        val report = Media.inspect(shot, null)
        assertEquals(report.findings.joinToString { Cat.label(it.cat) + " " + it.detail }, 0, report.cats)
    }

    private fun location(f: File): String? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(f.path)
            return r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)
        } finally {
            r.release()
        }
    }

    private fun duration(f: File): String? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(f.path)
            return r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
        } finally {
            r.release()
        }
    }

    /** A fingerprint of every video and sound sample, with its time, as Android reads them. */
    private fun samples(f: File): String {
        val ex = MediaExtractor()
        ex.setDataSource(f.path)
        for (i in 0 until ex.trackCount) ex.selectTrack(i)
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteBuffer.allocate(1 shl 20)
        var count = 0
        while (true) {
            buf.clear()
            val n = ex.readSampleData(buf, 0)
            if (n < 0) break
            val bytes = ByteArray(n)
            buf.position(0)
            buf.get(bytes, 0, n)
            md.update(bytes)
            md.update(("${ex.sampleTrackIndex}:${ex.sampleTime}").toByteArray())
            count++
            ex.advance()
        }
        ex.release()
        return count.toString() + ":" + md.digest().joinToString("") { "%02x".format(it) }
    }
}
