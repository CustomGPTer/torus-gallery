// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/** Something bytes can be read from at any position: a file on the phone, or bytes in memory. */
abstract class Src : Closeable {
    abstract val size: Long

    /** Fills [dst] from [pos]. Throws [BadFile] when the file is too short. */
    abstract fun read(pos: Long, dst: ByteArray, off: Int, len: Int)

    fun bytes(pos: Long, len: Int): ByteArray {
        if (len < 0 || pos < 0 || pos + len > size) throw BadFile("File is cut short.")
        val b = ByteArray(len)
        read(pos, b, 0, len)
        return b
    }

    /** Up to [len] bytes from [pos]; fewer when the file ends first. */
    fun bytesUpTo(pos: Long, len: Int): ByteArray {
        if (pos >= size) return ByteArray(0)
        return bytes(pos, minOf(len.toLong(), size - pos).toInt())
    }

    fun u8(pos: Long): Int = bytes(pos, 1)[0].toInt() and 0xFF
    fun u16be(pos: Long): Int = Bin.u16be(bytes(pos, 2), 0)
    fun u32be(pos: Long): Long = Bin.u32be(bytes(pos, 4), 0)
    fun u64be(pos: Long): Long = Bin.u64be(bytes(pos, 8), 0)
    fun ascii(pos: Long, len: Int): String = String(bytes(pos, len), Charsets.ISO_8859_1)

    override fun close() {}
}

class ArraySrc(private val data: ByteArray) : Src() {
    override val size: Long get() = data.size.toLong()
    override fun read(pos: Long, dst: ByteArray, off: Int, len: Int) {
        if (pos < 0 || pos + len > data.size) throw BadFile("File is cut short.")
        System.arraycopy(data, pos.toInt(), dst, off, len)
    }
}

class FileSrc(file: File) : Src() {
    private val raf = RandomAccessFile(file, "r")
    override val size: Long = raf.length()

    // One small window is kept so the many short reads of a header cost one disk read.
    private val win = ByteArray(WINDOW)
    private var winPos = -1L
    private var winLen = 0

    override fun read(pos: Long, dst: ByteArray, off: Int, len: Int) {
        if (pos < 0 || pos + len > size) throw BadFile("File is cut short.")
        if (len > WINDOW / 2) {
            raf.seek(pos)
            raf.readFully(dst, off, len)
            return
        }
        if (winPos < 0 || pos < winPos || pos + len > winPos + winLen) {
            winPos = pos
            winLen = minOf(WINDOW.toLong(), size - pos).toInt()
            raf.seek(pos)
            raf.readFully(win, 0, winLen)
        }
        System.arraycopy(win, (pos - winPos).toInt(), dst, off, len)
    }

    override fun close() {
        try {
            raf.close()
        } catch (_: Exception) {
        }
    }

    private companion object {
        const val WINDOW = 128 * 1024
    }
}

/** Reading and writing numbers in byte arrays. */
object Bin {
    fun u16be(b: ByteArray, o: Int): Int = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
    fun u16le(b: ByteArray, o: Int): Int = ((b[o + 1].toInt() and 0xFF) shl 8) or (b[o].toInt() and 0xFF)
    fun u32be(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xFF) shl 24) or ((b[o + 1].toLong() and 0xFF) shl 16) or
            ((b[o + 2].toLong() and 0xFF) shl 8) or (b[o + 3].toLong() and 0xFF)
    fun u32le(b: ByteArray, o: Int): Long =
        ((b[o + 3].toLong() and 0xFF) shl 24) or ((b[o + 2].toLong() and 0xFF) shl 16) or
            ((b[o + 1].toLong() and 0xFF) shl 8) or (b[o].toLong() and 0xFF)
    fun u64be(b: ByteArray, o: Int): Long = (u32be(b, o) shl 32) or u32be(b, o + 4)

    fun u16(b: ByteArray, o: Int, little: Boolean): Int = if (little) u16le(b, o) else u16be(b, o)
    fun u32(b: ByteArray, o: Int, little: Boolean): Long = if (little) u32le(b, o) else u32be(b, o)

    fun put16be(b: ByteArray, o: Int, v: Int) {
        b[o] = (v ushr 8).toByte()
        b[o + 1] = v.toByte()
    }

    fun put32be(b: ByteArray, o: Int, v: Long) {
        b[o] = (v ushr 24).toByte()
        b[o + 1] = (v ushr 16).toByte()
        b[o + 2] = (v ushr 8).toByte()
        b[o + 3] = v.toByte()
    }

    fun put32le(b: ByteArray, o: Int, v: Long) {
        b[o + 3] = (v ushr 24).toByte()
        b[o + 2] = (v ushr 16).toByte()
        b[o + 1] = (v ushr 8).toByte()
        b[o] = v.toByte()
    }

    fun put16(b: ByteArray, o: Int, v: Int, little: Boolean) {
        if (little) {
            b[o] = v.toByte()
            b[o + 1] = (v ushr 8).toByte()
        } else put16be(b, o, v)
    }

    fun put32(b: ByteArray, o: Int, v: Long, little: Boolean) {
        if (little) put32le(b, o, v) else put32be(b, o, v)
    }

    fun startsWith(b: ByteArray, o: Int, s: String): Boolean {
        if (o < 0 || o + s.length > b.size) return false
        for (i in s.indices) if (b[o + i] != s[i].code.toByte()) return false
        return true
    }

    /** First position of [s] in [b] at or after [from], or -1. */
    fun indexOf(b: ByteArray, s: String, from: Int = 0, to: Int = b.size): Int {
        val n = s.length
        if (n == 0) return from
        val first = s[0].code.toByte()
        var i = from
        val last = minOf(to, b.size) - n
        while (i <= last) {
            if (b[i] == first && startsWith(b, i, s)) return i
            i++
        }
        return -1
    }

    fun isAllZero(b: ByteArray, from: Int = 0, to: Int = b.size): Boolean {
        for (i in from until to) if (b[i] != 0.toByte()) return false
        return true
    }
}
