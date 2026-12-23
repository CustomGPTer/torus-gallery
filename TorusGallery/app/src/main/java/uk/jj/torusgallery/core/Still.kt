// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

/**
 * PNG pictures (screenshots, mostly). A PNG is a row of named chunks; the
 * picture chunks are copied across untouched and the information chunks left out.
 */
object Png {
    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val PICTURE = setOf(
        "IHDR", "PLTE", "IDAT", "IEND", "tRNS", "bKGD", "pHYs", "sBIT", "sPLT", "hIST", "acTL", "fcTL", "fdAT",
    )
    private val COLOUR = setOf("gAMA", "cHRM", "sRGB", "iCCP", "cICP", "mDCV", "cLLI")
    private val TEXT = setOf("tEXt", "zTXt", "iTXt")

    fun isPng(src: Src): Boolean = src.size >= 16 && src.bytes(0, 8).contentEquals(SIGNATURE)

    private class Chunk(val type: String, val start: Int, val dataLen: Int) {
        val total: Int get() = dataLen + 12
    }

    private fun chunks(d: ByteArray): Pair<List<Chunk>, Int> {
        val out = ArrayList<Chunk>()
        var pos = 8
        while (pos + 12 <= d.size) {
            val len = Bin.u32be(d, pos)
            if (len > d.size - pos - 12) throw BadFile("PNG is damaged.")
            val type = String(d, pos + 4, 4, Charsets.ISO_8859_1)
            out.add(Chunk(type, pos, len.toInt()))
            pos += len.toInt() + 12
            if (type == "IEND") break
        }
        if (out.none { it.type == "IEND" }) throw BadFile("PNG ends early.")
        return out to pos
    }

    fun inspect(src: Src): Report {
        val findings = ArrayList<Finding>()
        var cats = 0
        fun add(cat: Int, detail: String) {
            if (findings.none { it.cat == cat && it.detail == detail }) findings.add(Finding(cat, detail))
            cats = cats or cat
        }
        // Only the short head of each chunk is read, so a huge picture takes no more memory than a small one.
        var pos = 8L
        var ended = false
        while (!ended && pos + 12 <= src.size) {
            val len = src.u32be(pos)
            if (len > src.size - pos - 12) throw BadFile("PNG is damaged.")
            val at = pos + 8
            val type = src.ascii(pos + 4, 4)
            pos += len + 12
            when (type) {
                "IEND" -> ended = true
                in PICTURE -> {}
                in COLOUR -> add(Cat.COLOUR, "Colour profile")
                in TEXT -> add(Cat.OTHER, "Text notes (can hold software, dates, comments)")
                "tIME" -> add(Cat.DATE, "Date and time changed")
                "eXIf" -> {
                    val ex = if (len > EXIF_MOST) null else ExifData.parse(src.bytes(at, len.toInt()), 0, len.toInt())
                    if (ex == null || ex.cats() == 0) add(Cat.OTHER, "An EXIF block")
                    else for (f in ex.findings()) add(f.cat, f.detail)
                }
                else -> add(Cat.OTHER, "Another app's data block")
            }
        }
        if (!ended) throw BadFile("PNG ends early.")
        if (pos < src.size) add(Cat.OTHER, "Unknown data after the picture")
        return Report(true, cats, findings)
    }

    fun clean(d: ByteArray, p: Policy): ByteArray {
        val (list, _) = chunks(d)
        val out = ByteArrayOutputStream(d.size)
        out.write(SIGNATURE)
        for (c in list) {
            when (c.type) {
                in PICTURE -> out.write(d, c.start, c.total)
                in COLOUR -> if (p.colour) out.write(d, c.start, c.total)
                "tIME" -> if (p.date) out.write(d, c.start, c.total)
                "eXIf" -> ExifData.parse(d, c.start + 8, c.dataLen)?.rebuild(p)?.let { out.write(chunk("eXIf", it)) }
                else -> {}
            }
        }
        return out.toByteArray()
    }

    private fun chunk(type: String, data: ByteArray): ByteArray {
        val b = ByteArray(data.size + 12)
        Bin.put32be(b, 0, data.size.toLong())
        type.forEachIndexed { i, ch -> b[4 + i] = ch.code.toByte() }
        System.arraycopy(data, 0, b, 8, data.size)
        val crc = CRC32()
        crc.update(b, 4, data.size + 4)
        Bin.put32be(b, data.size + 8, crc.value)
        return b
    }
}

/** No real camera block comes near this. */
private const val EXIF_MOST = 8L * 1024 * 1024

/** WebP pictures: the same idea, with WebP's own chunk names. */
object Webp {
    private val PICTURE = setOf("VP8 ", "VP8L", "VP8X", "ALPH", "ANIM", "ANMF")

    fun isWebp(src: Src): Boolean = src.size >= 16 && src.ascii(0, 4) == "RIFF" && src.ascii(8, 4) == "WEBP"

    private class Chunk(val type: String, val start: Int, val dataLen: Int) {
        val total: Int get() = 8 + dataLen + (dataLen and 1)
    }

    private fun chunks(d: ByteArray): Pair<List<Chunk>, Int> {
        val out = ArrayList<Chunk>()
        val riffEnd = minOf(d.size.toLong(), 8 + Bin.u32le(d, 4)).toInt()
        var pos = 12
        while (pos + 8 <= riffEnd) {
            val len = Bin.u32le(d, pos + 4)
            if (len > riffEnd - pos - 8) throw BadFile("WebP is damaged.")
            val c = Chunk(String(d, pos, 4, Charsets.ISO_8859_1), pos, len.toInt())
            out.add(c)
            pos += minOf(c.total, riffEnd - pos)
        }
        return out to riffEnd
    }

    private fun tiffAt(d: ByteArray, c: Chunk): Int =
        if (Bin.startsWith(d, c.start + 8, "Exif\u0000\u0000")) c.start + 14 else c.start + 8

    fun inspect(src: Src): Report {
        val findings = ArrayList<Finding>()
        var cats = 0
        fun add(cat: Int, detail: String) {
            if (findings.none { it.cat == cat && it.detail == detail }) findings.add(Finding(cat, detail))
            cats = cats or cat
        }
        val end = minOf(src.size, 8 + Bin.u32le(src.bytes(4, 4), 0))
        var pos = 12L
        while (pos + 8 <= end) {
            val len = Bin.u32le(src.bytes(pos + 4, 4), 0)
            if (len > end - pos - 8) throw BadFile("WebP is damaged.")
            val start = pos + 8
            val type = src.ascii(pos, 4)
            pos += minOf(8 + len + (len and 1), end - pos)
            when (type) {
                in PICTURE -> {}
                "ICCP" -> add(Cat.COLOUR, "Colour profile")
                "EXIF" -> {
                    val d = if (len > EXIF_MOST) ByteArray(0) else src.bytes(start, len.toInt())
                    val at = if (Bin.startsWith(d, 0, "Exif\u0000\u0000")) 6 else 0
                    val ex = if (d.isEmpty()) null else ExifData.parse(d, at, d.size - at)
                    if (ex == null || ex.cats() == 0) add(Cat.OTHER, "An EXIF block")
                    else for (f in ex.findings()) add(f.cat, f.detail)
                }
                "XMP " -> add(Cat.OTHER, "XMP data (can hold dates, software, edits)")
                else -> add(Cat.OTHER, "Another app's data block")
            }
        }
        if (end < src.size) add(Cat.OTHER, "Unknown data after the picture")
        return Report(true, cats, findings)
    }

    fun clean(d: ByteArray, p: Policy): ByteArray {
        val (list, _) = chunks(d)
        val body = ByteArrayOutputStream(d.size)
        var flagsAt = -1
        var hasIcc = false
        var hasExif = false
        for (c in list) {
            when (c.type) {
                "VP8X" -> {
                    flagsAt = body.size() + 8
                    body.write(d, c.start, c.total)
                }
                in PICTURE -> body.write(d, c.start, c.total)
                "ICCP" -> if (p.colour) {
                    body.write(d, c.start, c.total)
                    hasIcc = true
                }
                "EXIF" -> {
                    val at = tiffAt(d, c)
                    val tiff = ExifData.parse(d, at, c.start + 8 + c.dataLen - at)?.rebuild(p)
                    if (tiff != null) {
                        val head = ByteArray(8)
                        "EXIF".forEachIndexed { i, ch -> head[i] = ch.code.toByte() }
                        Bin.put32le(head, 4, tiff.size.toLong())
                        body.write(head)
                        body.write(tiff)
                        if (tiff.size and 1 == 1) body.write(0)
                        hasExif = true
                    }
                }
                else -> {}
            }
        }
        val b = body.toByteArray()
        if (flagsAt >= 0 && flagsAt < b.size) {
            var f = b[flagsAt].toInt() and 0xFF
            f = f and 0x04.inv()
            f = if (hasIcc) f or 0x20 else f and 0x20.inv()
            f = if (hasExif) f or 0x08 else f and 0x08.inv()
            b[flagsAt] = f.toByte()
        }
        val out = ByteArray(12 + b.size)
        "RIFF".forEachIndexed { i, ch -> out[i] = ch.code.toByte() }
        Bin.put32le(out, 4, (4 + b.size).toLong())
        "WEBP".forEachIndexed { i, ch -> out[8 + i] = ch.code.toByte() }
        System.arraycopy(b, 0, out, 12, b.size)
        return out
    }
}
