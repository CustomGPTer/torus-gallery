// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.io.ByteArrayOutputStream
import java.util.Locale

/** One line of an EXIF block: a numbered tag and its value, kept as the raw bytes. */
class ExifEntry(val tag: Int, val type: Int, val count: Int, val value: ByteArray)

/**
 * The camera's EXIF block (a small TIFF file inside the photo), read into its
 * four lists so each line can be judged and the block written out again with
 * only the lines that are allowed to stay.
 *
 * Pure Kotlin, no Android, so it is unit tested.
 */
class ExifData(
    val little: Boolean,
    val ifd0: List<ExifEntry>,
    val exif: List<ExifEntry>,
    val gps: List<ExifEntry>,
    val ifd1: List<ExifEntry>,
    /** The small preview picture some cameras tuck inside, if it is a JPEG. */
    val thumbnail: ByteArray?,
) {
    /** The kinds of information in this block, as [Cat] bits. */
    fun cats(): Int {
        var c = 0
        for (e in ifd0) c = c or catIfd0(e.tag)
        for (e in exif) c = c or catExif(e.tag)
        if (gps.isNotEmpty()) c = c or Cat.LOCATION
        // The satellites' clock is a date and time as much as the camera's is.
        if (gps.any { it.tag in GPS_WHEN }) c = c or Cat.DATE
        if (ifd1.isNotEmpty() || thumbnail != null) c = c or Cat.THUMBNAIL
        return c
    }

    fun findings(): List<Finding> {
        val out = ArrayList<Finding>()
        val c = cats()
        if (c and Cat.LOCATION != 0) out.add(Finding(Cat.LOCATION, position() ?: "GPS data"))
        if (c and Cat.DATE != 0) {
            val d = text(exif, 0x9003) ?: text(exif, 0x9004) ?: text(ifd0, 0x0132) ?: text(gps, 0x001D)
            out.add(Finding(Cat.DATE, d ?: "Date and time taken"))
        }
        if (c and Cat.DEVICE != 0) {
            val parts = listOfNotNull(text(ifd0, 0x010F), text(ifd0, 0x0110), text(ifd0, 0x0131))
            out.add(Finding(Cat.DEVICE, parts.joinToString(" · ").ifEmpty { "Make, model or software" }))
        }
        if (c and Cat.SETTINGS != 0) {
            val n = ifd0.count { catIfd0(it.tag) == Cat.SETTINGS } + exif.count { catExif(it.tag) == Cat.SETTINGS }
            out.add(Finding(Cat.SETTINGS, if (n == 1) "1 setting (lens, exposure, size)" else "$n settings (lens, exposure, size)"))
        }
        if (c and Cat.THUMBNAIL != 0) {
            out.add(Finding(Cat.THUMBNAIL, thumbnail?.let { "A small copy of the picture, ${1 + (it.size - 1).coerceAtLeast(0) / 1024} KB" } ?: "Preview block"))
        }
        if (c and Cat.SAMSUNG != 0) out.add(Finding(Cat.SAMSUNG, "Maker's notes"))
        if (c and Cat.OTHER != 0) {
            val n = ifd0.count { catIfd0(it.tag) == Cat.OTHER } + exif.count { catExif(it.tag) == Cat.OTHER }
            out.add(Finding(Cat.OTHER, if (n == 1) "1 other EXIF line" else "$n other EXIF lines"))
        }
        if (c and Cat.ROTATION != 0) out.add(Finding(Cat.ROTATION, "Rotation mark"))
        return out
    }

    private fun text(list: List<ExifEntry>, tag: Int): String? {
        val e = list.firstOrNull { it.tag == tag && it.type == 2 } ?: return null
        val s = String(e.value, Charsets.ISO_8859_1).substringBefore('\u0000').trim()
        return s.ifEmpty { null }
    }

    /** Latitude and longitude as plain numbers, when the GPS block has them. */
    private fun position(): String? {
        fun deg(tag: Int, refTag: Int): Double? {
            val v = gps.firstOrNull { it.tag == tag && it.type == 5 && it.count == 3 } ?: return null
            var d = 0.0
            var div = 1.0
            for (i in 0 until 3) {
                val num = Bin.u32(v.value, i * 8, little).toDouble()
                val den = Bin.u32(v.value, i * 8 + 4, little).toDouble()
                if (den == 0.0) return null
                d += num / den / div
                div *= 60.0
            }
            val ref = text(gps, refTag) ?: ""
            return if (ref == "S" || ref == "W") -d else d
        }
        val lat = deg(2, 1) ?: return null
        val lon = deg(4, 3) ?: return null
        return String.format(Locale.UK, "%.5f, %.5f", lat, lon)
    }

    /**
     * Writes the block out again with only what [p] allows. Returns null when
     * nothing at all is left, so no block is written.
     */
    fun rebuild(p: Policy): ByteArray? {
        val mask = p.mask
        // A rotation mark that says "already upright" tells a viewer nothing, so it is not carried over.
        val keep0 = ifd0.filter {
            val c = catIfd0(it.tag)
            c != Cat.OTHER && mask and c != 0 && !(it.tag == 0x0112 && uprightMark(it))
        }
        val keepExif = exif.filter { val c = catExif(it.tag); c != Cat.OTHER && c != 0 && mask and c != 0 }
        val keepGps = if (p.location) gps.filter { p.date || it.tag !in GPS_WHEN } else emptyList()
        val thumb = if (p.thumbnail) thumbnail else null
        val keep1 = if (thumb != null) ifd1.filter { it.tag != 0x0201 && it.tag != 0x0202 && it.tag != 0x0111 && it.tag != 0x0117 } else emptyList()
        if (keep0.isEmpty() && keepExif.isEmpty() && keepGps.isEmpty() && thumb == null) return null

        // Lines of each list, with places held for the pointers between lists.
        val l0 = ArrayList(keep0)
        if (keepExif.isNotEmpty()) l0.add(pointer(0x8769))
        if (keepGps.isNotEmpty()) l0.add(pointer(0x8825))
        l0.sortBy { it.tag }
        val lExif = keepExif.sortedBy { it.tag }
        val lGps = keepGps.sortedBy { it.tag }
        val l1 = ArrayList(keep1)
        if (thumb != null) {
            l1.add(pointer(0x0201))
            l1.add(pointer(0x0202))
        }
        l1.sortBy { it.tag }

        val off0 = 8
        val offExif = off0 + ifdSize(l0)
        val offGps = offExif + (if (lExif.isEmpty()) 0 else ifdSize(lExif))
        val off1 = offGps + (if (lGps.isEmpty()) 0 else ifdSize(lGps))
        val offThumb = off1 + (if (thumb == null) 0 else ifdSize(l1))
        val total = offThumb + (thumb?.size ?: 0)

        val out = ByteArray(total)
        if (little) {
            out[0] = 'I'.code.toByte(); out[1] = 'I'.code.toByte()
        } else {
            out[0] = 'M'.code.toByte(); out[1] = 'M'.code.toByte()
        }
        Bin.put16(out, 2, 42, little)
        Bin.put32(out, 4, off0.toLong(), little)

        val links = HashMap<Int, Long>()
        links[0x8769] = offExif.toLong()
        links[0x8825] = offGps.toLong()
        links[0x0201] = offThumb.toLong()
        links[0x0202] = (thumb?.size ?: 0).toLong()

        writeIfd(out, off0, l0, links, if (thumb != null) off1.toLong() else 0L)
        if (lExif.isNotEmpty()) writeIfd(out, offExif, lExif, links, 0L)
        if (lGps.isNotEmpty()) writeIfd(out, offGps, lGps, links, 0L)
        if (thumb != null) {
            writeIfd(out, off1, l1, links, 0L)
            System.arraycopy(thumb, 0, out, offThumb, thumb.size)
        }
        return out
    }

    private fun uprightMark(e: ExifEntry): Boolean =
        e.type == 3 && e.value.size >= 2 && Bin.u16(e.value, 0, little) == 1

    private fun pointer(tag: Int) = ExifEntry(tag, 4, 1, ByteArray(4))

    private fun ifdSize(list: List<ExifEntry>): Int {
        var n = 2 + 12 * list.size + 4
        for (e in list) if (e.value.size > 4) n += e.value.size + (e.value.size and 1)
        return n
    }

    private fun writeIfd(out: ByteArray, at: Int, list: List<ExifEntry>, links: Map<Int, Long>, next: Long) {
        Bin.put16(out, at, list.size, little)
        var data = at + 2 + 12 * list.size + 4
        var p = at + 2
        for (e in list) {
            Bin.put16(out, p, e.tag, little)
            Bin.put16(out, p + 2, e.type, little)
            Bin.put32(out, p + 4, e.count.toLong(), little)
            val isLink = (e.tag == 0x8769 || e.tag == 0x8825 || e.tag == 0x0201 || e.tag == 0x0202) &&
                e.type == 4 && e.count == 1 && links.containsKey(e.tag)
            when {
                isLink -> Bin.put32(out, p + 8, links.getValue(e.tag), little)
                e.value.size <= 4 -> System.arraycopy(e.value, 0, out, p + 8, e.value.size)
                else -> {
                    Bin.put32(out, p + 8, data.toLong(), little)
                    System.arraycopy(e.value, 0, out, data, e.value.size)
                    data += e.value.size + (e.value.size and 1)
                }
            }
            p += 12
        }
        Bin.put32(out, p, next, little)
    }

    companion object {
        private val TYPE_SIZE = intArrayOf(0, 1, 1, 2, 4, 8, 1, 1, 2, 4, 8, 4, 8, 4)

        /** A valid block with nothing in it, [len] bytes long (the rest is zeros). */
        fun emptyTiff(len: Int): ByteArray {
            val b = ByteArray(len)
            if (len >= 14) {
                b[0] = 'M'.code.toByte(); b[1] = 'M'.code.toByte()
                Bin.put16be(b, 2, 42)
                Bin.put32be(b, 4, 8)
            }
            return b
        }

        /** Reads the TIFF block that starts at [off] in [b] and is [len] long. Null when it is not one. */
        fun parse(b: ByteArray, off: Int = 0, len: Int = b.size - off): ExifData? {
            if (len < 8 || off < 0 || off + len > b.size) return null
            val little = when {
                b[off] == 'I'.code.toByte() && b[off + 1] == 'I'.code.toByte() -> true
                b[off] == 'M'.code.toByte() && b[off + 1] == 'M'.code.toByte() -> false
                else -> return null
            }
            if (Bin.u16(b, off + 2, little) != 42) return null
            val seen = HashSet<Long>()

            class Ifd(val entries: List<ExifEntry>, val next: Long)

            fun readIfd(at: Long): Ifd {
                if (at < 8 || at + 2 > len || !seen.add(at)) return Ifd(emptyList(), 0)
                val n = Bin.u16(b, off + at.toInt(), little)
                if (n > 1000 || at + 2 + 12L * n > len) return Ifd(emptyList(), 0)
                val list = ArrayList<ExifEntry>(n)
                var p = off + at.toInt() + 2
                for (i in 0 until n) {
                    val tag = Bin.u16(b, p, little)
                    val type = Bin.u16(b, p + 2, little)
                    val count = Bin.u32(b, p + 4, little)
                    val unit = if (type in 1..13) TYPE_SIZE[type] else 0
                    val size = unit * count
                    if (unit != 0 && count in 0..len.toLong() && size <= len) {
                        val value: ByteArray? = if (size <= 4) {
                            b.copyOfRange(p + 8, p + 8 + size.toInt())
                        } else {
                            val vo = Bin.u32(b, p + 8, little)
                            if (vo + size <= len) b.copyOfRange(off + vo.toInt(), off + (vo + size).toInt()) else null
                        }
                        if (value != null) list.add(ExifEntry(tag, type, count.toInt(), value))
                    }
                    p += 12
                }
                val nextAt = at + 2 + 12L * n
                val next = if (nextAt + 4 <= len) Bin.u32(b, off + nextAt.toInt(), little) else 0L
                return Ifd(list, next)
            }

            fun link(list: List<ExifEntry>, tag: Int): Long {
                val e = list.firstOrNull { it.tag == tag && (it.type == 4 || it.type == 13) && it.value.size >= 4 } ?: return 0
                return Bin.u32(e.value, 0, little)
            }

            val first = readIfd(Bin.u32(b, off + 4, little))
            val exifAt = link(first.entries, 0x8769)
            val gpsAt = link(first.entries, 0x8825)
            val exif = if (exifAt != 0L) readIfd(exifAt).entries else emptyList()
            val gps = if (gpsAt != 0L) readIfd(gpsAt).entries else emptyList()
            val second = if (first.next != 0L) readIfd(first.next).entries else emptyList()

            var thumb: ByteArray? = null
            val tAt = link(second, 0x0201)
            val tLen = link(second, 0x0202)
            if (tAt > 0 && tLen in 4..len.toLong() && tAt + tLen <= len) {
                val t = b.copyOfRange(off + tAt.toInt(), off + (tAt + tLen).toInt())
                if ((t[0].toInt() and 0xFF) == 0xFF && (t[1].toInt() and 0xFF) == 0xD8) thumb = t
            }
            return ExifData(
                little,
                first.entries.filter { it.tag != 0x8769 && it.tag != 0x8825 },
                exif.filter { it.tag != 0xA005 },
                gps,
                second,
                thumb,
            )
        }

        /** GPS time and GPS date. */
        private val GPS_WHEN = setOf(0x0007, 0x001D)
        private val DEVICE_0 = setOf(0x010F, 0x0110, 0x0131)
        private val SETTINGS_0 = setOf(
            0x0100, 0x0101, 0x0102, 0x0103, 0x0106, 0x0115, 0x011A, 0x011B, 0x011C, 0x0128, 0x0211, 0x0212, 0x0213, 0x0214,
        )
        private val DATE_EXIF = setOf(0x9003, 0x9004, 0x9010, 0x9011, 0x9012, 0x9290, 0x9291, 0x9292)
        private val DEVICE_EXIF = setOf(0xA433, 0xA434)
        private val SETTINGS_EXIF = setOf(
            0x829A, 0x829D, 0x8822, 0x8824, 0x8827, 0x8830, 0x8831, 0x8832, 0x8833, 0x8834, 0x8835,
            0x9000, 0x9101, 0x9102, 0x9201, 0x9202, 0x9203, 0x9204, 0x9205, 0x9206, 0x9207, 0x9208, 0x9209, 0x920A,
            0x9214, 0xA000, 0xA001, 0xA002, 0xA003, 0xA20B, 0xA20E, 0xA20F, 0xA210, 0xA214, 0xA215, 0xA217,
            0xA300, 0xA301, 0xA302, 0xA401, 0xA402, 0xA403, 0xA404, 0xA405, 0xA406, 0xA407, 0xA408, 0xA409,
            0xA40A, 0xA40B, 0xA40C, 0xA432, 0xA460, 0xA461, 0xA462, 0xA463, 0xA464, 0xA465,
        )

        /** Which kind of information a line of the main list is. */
        fun catIfd0(tag: Int): Int = when (tag) {
            0x0112 -> Cat.ROTATION
            0x0132 -> Cat.DATE
            in DEVICE_0 -> Cat.DEVICE
            in SETTINGS_0 -> Cat.SETTINGS
            else -> Cat.OTHER
        }

        /** Which kind of information a line of the camera list is. */
        fun catExif(tag: Int): Int = when (tag) {
            0x927C -> Cat.SAMSUNG
            in DATE_EXIF -> Cat.DATE
            in DEVICE_EXIF -> Cat.DEVICE
            in SETTINGS_EXIF -> Cat.SETTINGS
            else -> Cat.OTHER
        }

        /** "Exif\0\0" followed by the block, as it sits in a JPEG. */
        fun withHeader(tiff: ByteArray): ByteArray {
            val o = ByteArrayOutputStream(tiff.size + 6)
            o.write(byteArrayOf('E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0))
            o.write(tiff)
            return o.toByteArray()
        }
    }
}
