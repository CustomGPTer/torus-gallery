// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.io.ByteArrayOutputStream
import java.io.File

/** Helpers shared by the tests: sample files, and builders for hand-made ones. */
object TestKit {
    fun res(name: String): ByteArray =
        TestKit::class.java.classLoader!!.getResourceAsStream(name)!!.use { it.readBytes() }

    /** Cleaned samples are also saved here so they can be checked with ordinary tools. */
    fun save(name: String, data: ByteArray): File {
        val dir = File("build/test-output")
        dir.mkdirs()
        return File(dir, name).also { it.writeBytes(data) }
    }

    fun cat(vararg parts: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        for (p in parts) o.write(p)
        return o.toByteArray()
    }

    fun ascii(s: String): ByteArray = s.toByteArray(Charsets.ISO_8859_1)

    fun be32(v: Long): ByteArray = ByteArray(4).also { Bin.put32be(it, 0, v) }
    fun be16(v: Int): ByteArray = ByteArray(2).also { Bin.put16be(it, 0, v) }
    fun le32(v: Long): ByteArray = ByteArray(4).also { Bin.put32le(it, 0, v) }
    fun le16(v: Int): ByteArray = byteArrayOf(v.toByte(), (v ushr 8).toByte())

    /** A box: size, four-letter name, contents. */
    fun box(type: String, vararg body: ByteArray): ByteArray {
        val b = cat(*body)
        return cat(be32(b.size + 8L), ascii(type), b)
    }

    /** A box whose contents start with a version byte and three flag bytes. */
    fun fullBox(type: String, version: Int, vararg body: ByteArray): ByteArray =
        box(type, byteArrayOf(version.toByte(), 0, 0, 0), *body)

    /** Samsung's end-of-file bundle holding the named blocks. */
    fun sef(blocks: List<Pair<String, ByteArray>>): ByteArray {
        val o = ByteArrayOutputStream()
        val starts = ArrayList<Int>()
        val sizes = ArrayList<Int>()
        for ((i, b) in blocks.withIndex()) {
            starts.add(o.size())
            val block = cat(le16(0), le16(0x0A30 + i), le32(b.first.length.toLong()), ascii(b.first), b.second)
            sizes.add(block.size)
            o.write(block)
        }
        val dirStart = o.size()
        val dir = ByteArrayOutputStream()
        dir.write(ascii("SEFH"))
        dir.write(le32(107))
        dir.write(le32(blocks.size.toLong()))
        for (i in blocks.indices) {
            dir.write(le16(0)); dir.write(le16(0x0A30 + i))
            dir.write(le32((dirStart - starts[i]).toLong()))
            dir.write(le32(sizes[i].toLong()))
        }
        o.write(dir.toByteArray())
        o.write(le32(dir.size().toLong()))
        o.write(ascii("SEFT"))
        return o.toByteArray()
    }

    /** A JPEG block: marker, length, contents. */
    fun seg(marker: Int, body: ByteArray): ByteArray =
        cat(byteArrayOf(0xFF.toByte(), marker.toByte()), be16(body.size + 2), body)

    /** The JPEG with extra blocks put in straight after its opening mark. */
    fun withSegments(jpeg: ByteArray, vararg segs: ByteArray): ByteArray =
        cat(jpeg.copyOfRange(0, 2), *segs, jpeg.copyOfRange(2, jpeg.size))

    /** The picture-data blocks of a JPEG, joined, to prove the picture was not touched. */
    fun pictureBytes(jpeg: ByteArray, start: Long = 0): ByteArray {
        val src = ArraySrc(jpeg)
        val img = Jpeg.parse(src, start)
        val o = ByteArrayOutputStream()
        for (p in img.pieces) {
            if (p.scan || Jpeg.kindOf(src, p) == Jpeg.Kind.PICTURE) o.write(jpeg, p.start.toInt(), p.len.toInt())
        }
        return o.toByteArray()
    }

    fun kinds(jpeg: ByteArray, start: Long = 0): List<Jpeg.Kind> {
        val src = ArraySrc(jpeg)
        return Jpeg.parse(src, start).pieces.filter { !it.scan }.map { Jpeg.kindOf(src, it) }.filter { it != Jpeg.Kind.PICTURE }
    }

    fun exifOf(jpeg: ByteArray): ExifData? {
        val src = ArraySrc(jpeg)
        val p = Jpeg.parse(src, 0).pieces.firstOrNull { !it.scan && Jpeg.kindOf(src, it) == Jpeg.Kind.EXIF } ?: return null
        return ExifData.parse(jpeg, p.start.toInt() + 10, p.len.toInt() - 10)
    }
}
