// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * The date-and-time stamp printed onto a photo as it is filed: what it says,
 * where it goes and how big it is, plus the JPEG file handling around it.
 *
 * The size and position copy the Samsung camera's own watermark. They were
 * measured from a Samsung photo 1450 pixels wide: Roboto Bold 43.5 pixels
 * high, starting 91 pixels in from the left, sitting on a line 113.5 pixels
 * up from the bottom, plain white with no shadow. Everything is kept as a
 * share of the photo's shorter side so it scales with the photo.
 *
 * Pure Kotlin - no Android - so it is unit tested.
 */
object Stamp {
    /** Letter size, as a share of the photo's shorter side. */
    const val TEXT_SIZE = 0.0300f
    /** Gap from the left edge to the start of the text. */
    const val LEFT = 0.0628f
    /** Height of the first line's baseline above the bottom edge. */
    const val BASELINE_UP = 0.0783f
    /** Distance from one line down to the next, as a multiple of the letter size. */
    const val LINE_STEP = 1.22f

    /** Photos bigger than this (in pixels) are left unstamped: too big to redraw safely on a phone. */
    const val MAX_PIXELS = 60_000_000L

    // ------------------------------------------------------------------ text

    /** "18 November 2026 5:56 am", or "18 November 2026 05:56" on a phone set to the 24-hour clock. */
    fun timeText(
        time: Long,
        hour24: Boolean,
        zone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.getDefault(),
    ): String {
        val day = SimpleDateFormat("d MMMM yyyy", locale).apply { timeZone = zone }.format(Date(time))
        val clock = if (hour24) {
            SimpleDateFormat("HH:mm", locale).apply { timeZone = zone }.format(Date(time))
        } else {
            val hm = SimpleDateFormat("h:mm", locale).apply { timeZone = zone }.format(Date(time))
            val pm = SimpleDateFormat("H", Locale.ROOT).apply { timeZone = zone }.format(Date(time)).toInt() >= 12
            hm + (if (pm) " pm" else " am")
        }
        return "$day $clock"
    }

    /** The time the camera wrote into the photo ("2026:11:18 05:56:12"), as a clock time in [zone]. */
    fun exifTime(value: String?, zone: TimeZone = TimeZone.getDefault()): Long? {
        val v = value?.trim() ?: return null
        if (v.length < 19 || v.startsWith("0000")) return null
        return try {
            val f = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.ROOT)
            f.timeZone = zone
            f.isLenient = false
            f.parse(v.substring(0, 19))?.time
        } catch (_: Exception) {
            null
        }
    }

    /** "53.48012, -2.24310" */
    fun coordsText(lat: Double, lon: Double): String =
        String.format(Locale.ROOT, "%.5f, %.5f", lat, lon)

    /** The lines to print, top to bottom. Empty when there is nothing to print. */
    fun lines(timeText: String?, latLong: DoubleArray?, wantTime: Boolean, wantCoords: Boolean): List<String> {
        val out = ArrayList<String>(2)
        if (wantTime && !timeText.isNullOrEmpty()) out.add(timeText)
        if (wantCoords && latLong != null && latLong.size == 2 &&
            !(latLong[0] == 0.0 && latLong[1] == 0.0) &&
            latLong[0] in -90.0..90.0 && latLong[1] in -180.0..180.0
        ) {
            out.add(coordsText(latLong[0], latLong[1]))
        }
        return out
    }

    // ---------------------------------------------------------------- layout

    /**
     * Where the text goes on a photo as it is looked at ([shownW] by [shownH]):
     * the letter size, the left edge of the text and each line's baseline.
     * The first line sits exactly where the Samsung camera puts its own;
     * a second line goes underneath it.
     */
    class Layout(val textSize: Float, val x: Float, val baselines: FloatArray)

    fun layout(shownW: Int, shownH: Int, lineCount: Int): Layout {
        val short = minOf(shownW, shownH).toFloat()
        val size = short * TEXT_SIZE
        val first = shownH - short * BASELINE_UP
        val ys = FloatArray(lineCount) { first + it * size * LINE_STEP }
        return Layout(size, short * LEFT, ys)
    }

    /** True when the picture is stored on its side (its EXIF turn is a quarter turn). */
    fun sideways(orientation: Int): Boolean = orientation in 5..8

    /**
     * A photo can be stored turned or mirrored, with a note in the file saying
     * how to show it (EXIF orientation 1 to 8). This gives the numbers that
     * carry a point on the photo as shown to the same point in the stored
     * picture ([storedW] by [storedH]):
     *     storedX = a*x + c*y + e        storedY = b*x + d*y + f
     * returned as [a, b, c, d, e, f].
     */
    fun toStored(orientation: Int, storedW: Int, storedH: Int): FloatArray {
        val w = storedW.toFloat()
        val h = storedH.toFloat()
        return when (orientation) {
            2 -> floatArrayOf(-1f, 0f, 0f, 1f, w, 0f)      // mirrored left-right
            3 -> floatArrayOf(-1f, 0f, 0f, -1f, w, h)     // upside down
            4 -> floatArrayOf(1f, 0f, 0f, -1f, 0f, h)      // mirrored top-bottom
            5 -> floatArrayOf(0f, 1f, 1f, 0f, 0f, 0f)      // mirrored, then on its side
            6 -> floatArrayOf(0f, -1f, 1f, 0f, 0f, h)      // quarter turn clockwise to show
            7 -> floatArrayOf(0f, -1f, -1f, 0f, w, h)     // mirrored, then on its other side
            8 -> floatArrayOf(0f, 1f, -1f, 0f, w, 0f)      // quarter turn anticlockwise to show
            else -> floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f)
        }
    }

    // ------------------------------------------------------------ JPEG files

    private val EXIF_HEADER = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
    private val MOTION_MARKS = listOf(
        "MotionPhoto_Data", "MotionPhoto=\"1\"", "MicroVideo=\"1\"", "MotionPhoto>1<", "MicroVideo>1<",
    ).map { it.toByteArray(Charsets.ISO_8859_1) }

    /**
     * True when the file is a motion photo (a still with a video clip tucked
     * inside it). Samsung marks these with "MotionPhoto_Data" near the end of
     * the file; Google's way of marking them is looked for as well.
     */
    fun isMotionPhoto(file: File): Boolean {
        return try {
            BufferedInputStream(FileInputStream(file), 1 shl 16).use { input ->
                val longest = MOTION_MARKS.maxOf { it.size }
                val buf = ByteArray(1 shl 16)
                var keep = 0
                while (true) {
                    val n = input.read(buf, keep, buf.size - keep)
                    if (n < 0) break
                    val len = keep + n
                    for (m in MOTION_MARKS) if (indexOf(buf, len, m) >= 0) return true
                    // Carry the tail over so a mark split across two reads is still seen.
                    keep = minOf(longest - 1, len)
                    System.arraycopy(buf, len - keep, buf, 0, keep)
                }
                false
            }
        } catch (_: Exception) {
            // Cannot tell: treat it as one, so the file is left alone.
            true
        }
    }

    private fun indexOf(hay: ByteArray, len: Int, needle: ByteArray): Int {
        val first = needle[0]
        var i = 0
        val last = len - needle.size
        outer@ while (i <= last) {
            if (hay[i] != first) { i++; continue }
            for (j in 1 until needle.size) if (hay[i + j] != needle[j]) { i++; continue@outer }
            return i
        }
        return -1
    }

    private class Seg(val marker: Int, val start: Long, val end: Long)

    /** The header segments of a JPEG, up to where the picture data starts. Null if it is not a plain JPEG. */
    private fun headerSegs(raf: RandomAccessFile): List<Seg>? {
        val len = raf.length()
        if (len < 4) return null
        raf.seek(0)
        if (raf.read() != 0xFF || raf.read() != 0xD8) return null
        val segs = ArrayList<Seg>()
        var pos = 2L
        while (true) {
            if (pos + 4 > len) return null
            raf.seek(pos)
            if (raf.read() != 0xFF) return null
            val m = raf.read()
            if (m == 0xDA || m == 0xD9) break
            if (m <= 0x01 || m == 0xFF || (m in 0xD0..0xD7)) return null
            val hi = raf.read()
            val lo = raf.read()
            if (hi < 0 || lo < 0) return null
            val segLen = (hi shl 8) or lo
            if (segLen < 2) return null
            val end = pos + 2 + segLen
            if (end > len) return null
            segs.add(Seg(m, pos, end))
            pos = end
        }
        return segs
    }

    private fun isExif(raf: RandomAccessFile, s: Seg): Boolean {
        if (s.marker != 0xE1 || s.end - s.start < 4 + EXIF_HEADER.size) return false
        val head = ByteArray(EXIF_HEADER.size)
        raf.seek(s.start + 4)
        raf.readFully(head)
        return head.contentEquals(EXIF_HEADER)
    }

    /**
     * The block at the front of a camera photo that holds its details: when
     * and where it was taken, the camera, which way up it is. Returned whole,
     * exactly as the camera wrote it. Null when the photo has none.
     */
    fun exifBlock(file: File): ByteArray? {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val segs = headerSegs(raf) ?: return null
                val s = segs.firstOrNull { isExif(raf, it) } ?: return null
                val out = ByteArray((s.end - s.start).toInt())
                raf.seek(s.start)
                raf.readFully(out)
                out
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Builds the finished stamped photo: the freshly drawn picture in [fresh]
     * with the camera's own details block ([exif], from [exifBlock]) put back
     * at the front, so the date, place and camera stay with the photo. Any
     * details block the fresh picture carries is dropped in favour of the
     * camera's. Returns false, writing nothing useful, if [fresh] is not a
     * JPEG.
     */
    fun withExif(fresh: File, exif: ByteArray?, dest: File): Boolean {
        return try {
            RandomAccessFile(fresh, "r").use { raf ->
                val segs = headerSegs(raf) ?: return false
                BufferedOutputStream(FileOutputStream(dest), 1 shl 16).use { out ->
                    out.write(0xFF)
                    out.write(0xD8)
                    if (exif != null) out.write(exif)
                    val buf = ByteArray(1 shl 16)
                    fun copy(from: Long, to: Long) {
                        raf.seek(from)
                        var left = to - from
                        while (left > 0) {
                            val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (n < 0) throw java.io.EOFException()
                            out.write(buf, 0, n)
                            left -= n
                        }
                    }
                    var pos = 2L
                    for (s in segs) {
                        if (exif != null && isExif(raf, s)) {
                            copy(pos, s.start)
                            pos = s.end
                        }
                    }
                    copy(pos, raf.length())
                }
            }
            true
        } catch (_: Exception) {
            dest.delete()
            false
        }
    }
}
