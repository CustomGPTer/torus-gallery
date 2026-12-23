// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.io.File
import java.io.RandomAccessFile

/**
 * HEIC photos and MP4 videos are both built from "boxes": a size, a
 * four-letter name, then the contents, which may be more boxes.
 */
class Box(val type: String, val start: Long, val headerLen: Int, val size: Long) {
    val body: Long get() = start + headerLen
    val end: Long get() = start + size
    val bodyLen: Long get() = size - headerLen
}

object Boxes {
    /**
     * The boxes between [from] and [to]. Stops at the first thing that is not
     * a sound box; [junkFrom] then says where that was (or -1).
     */
    class Listing(val boxes: List<Box>, val junkFrom: Long)

    fun list(src: Src, from: Long, to: Long): Listing {
        val out = ArrayList<Box>()
        var pos = from
        while (pos < to) {
            if (pos + 8 > to) return Listing(out, pos)
            val head = src.bytes(pos, 8)
            var size = Bin.u32be(head, 0)
            var header = 8
            for (i in 4 until 8) {
                val c = head[i].toInt() and 0xFF
                if (c < 0x20) return Listing(out, pos)
            }
            val type = String(head, 4, 4, Charsets.ISO_8859_1)
            if (size == 1L) {
                if (pos + 16 > to) return Listing(out, pos)
                size = src.u64be(pos + 8)
                header = 16
            } else if (size == 0L) {
                size = to - pos
            }
            if (size < header || pos + size > to) return Listing(out, pos)
            out.add(Box(type, pos, header, size))
            pos += size
        }
        return Listing(out, -1)
    }

    fun children(src: Src, parent: Box, skip: Int = 0): List<Box> =
        list(src, parent.body + skip, parent.end).boxes

    /** True when every byte from [from] to [to] is zero. */
    fun allZero(src: Src, from: Long, to: Long): Boolean {
        var pos = from
        while (pos < to) {
            val n = minOf(65536L, to - pos).toInt()
            if (!Bin.isAllZero(src.bytes(pos, n))) return false
            pos += n
        }
        return true
    }
}

/** One change to make to a file in place: new bytes at a position, or a run of zeros. */
class Patch private constructor(val pos: Long, val data: ByteArray?, val zeros: Long) {
    fun movedBy(n: Long) = Patch(pos + n, data, zeros)

    companion object {
        fun bytes(pos: Long, data: ByteArray) = Patch(pos, data, 0)
        fun zeros(pos: Long, len: Long) = Patch(pos, null, len)

        /** Turns a box into empty space: renamed "free", contents wiped. */
        fun blank(b: Box): List<Patch> = listOf(
            bytes(b.start + 4, "free".toByteArray(Charsets.ISO_8859_1)),
            zeros(b.body, b.bodyLen),
        )
    }
}

/** A set of in-place changes, and the length to cut the file to (-1 leaves it). */
class Edits(val patches: List<Patch>, val newLength: Long) {
    val isEmpty: Boolean get() = patches.isEmpty() && newLength < 0

    fun applyTo(file: File) {
        RandomAccessFile(file, "rw").use { raf ->
            val blank = ByteArray(65536)
            for (p in patches) {
                raf.seek(p.pos)
                if (p.data != null) raf.write(p.data)
                else {
                    var left = p.zeros
                    while (left > 0) {
                        val n = minOf(left, blank.size.toLong()).toInt()
                        raf.write(blank, 0, n)
                        left -= n
                    }
                }
            }
            if (newLength >= 0 && newLength < raf.length()) raf.setLength(newLength)
        }
    }

    /**
     * The changes that would put [file] back exactly as it is now, read before
     * [applyTo] is called. Null when that would mean holding more than
     * [maxBytes] in memory.
     */
    fun undoFor(file: File, maxBytes: Long): Edits? {
        var total = 0L
        for (p in patches) total += p.data?.size?.toLong() ?: p.zeros
        val len = file.length()
        if (newLength in 0 until len) total += len - newLength
        if (total > maxBytes) return null
        val back = ArrayList<Patch>()
        RandomAccessFile(file, "r").use { raf ->
            fun read(pos: Long, n: Long) {
                if (n <= 0 || pos >= len) return
                val b = ByteArray(minOf(n, len - pos).toInt())
                raf.seek(pos)
                raf.readFully(b)
                back.add(Patch.bytes(pos, b))
            }
            for (p in patches) read(p.pos, p.data?.size?.toLong() ?: p.zeros)
            if (newLength in 0 until len) read(newLength, len - newLength)
        }
        return Edits(back, -1)
    }

    /** The same changes made to bytes in memory (used by the tests). */
    fun applyTo(data: ByteArray): ByteArray {
        val out = if (newLength in 0 until data.size) data.copyOf(newLength.toInt()) else data.copyOf()
        for (p in patches) {
            if (p.data != null) System.arraycopy(p.data, 0, out, p.pos.toInt(), p.data.size)
            else java.util.Arrays.fill(out, p.pos.toInt(), (p.pos + p.zeros).toInt(), 0.toByte())
        }
        return out
    }
}
