// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.io.File
import java.io.RandomAccessFile

/**
 * Finds the short video tucked inside a motion photo. Samsung and Google both
 * put an ordinary MP4 after the picture; this looks for where it starts (its
 * "ftyp" box) and walks its boxes to find where it ends, so anything the
 * camera adds after the video is left out.
 */
object Motion {
    /** Where the video sits in the file: first byte and length. Null when there is none. */
    class Clip(val start: Long, val length: Long)

    private val FTYP = byteArrayOf('f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())

    fun clip(file: File): Clip? = try {
        RandomAccessFile(file, "r").use { raf ->
            val len = raf.length()
            if (len < 64) return null
            raf.seek(0)
            if (raf.read() != 0xFF || raf.read() != 0xD8) return null
            var from = 2L
            while (true) {
                val at = find(raf, FTYP, from, len)
                if (at < 0) return null
                val start = at - 4
                if (start > 2) {
                    val end = walk(raf, start, len)
                    // A real video has at least its "ftyp" box and two more (the index and the pictures).
                    if (end != null) return Clip(start, end - start)
                }
                from = at + 4
            }
            @Suppress("UNREACHABLE_CODE")
            null
        }
    } catch (e: Exception) {
        null
    }

    private fun find(raf: RandomAccessFile, needle: ByteArray, from: Long, len: Long): Long {
        val buf = ByteArray(1 shl 16)
        var pos = from
        while (pos < len) {
            raf.seek(pos)
            val n = raf.read(buf)
            if (n <= 0) return -1
            var i = 0
            while (i <= n - needle.size) {
                if (buf[i] == needle[0] && buf[i + 1] == needle[1] && buf[i + 2] == needle[2] && buf[i + 3] == needle[3]) return pos + i
                i++
            }
            if (n < needle.size) return -1
            // Step back a little so a match split across two reads is still seen.
            pos += n - (needle.size - 1)
        }
        return -1
    }

    private fun plain(b: Int): Boolean = b in 0x20..0x7E

    private val WHOLE = setOf("mdat", "moov", "moof", "free", "skip", "wide", "meta", "uuid", "mfra")

    /** Follows the video's boxes from [start]; returns where they end, or null if this is not a video. */
    private fun walk(raf: RandomAccessFile, start: Long, len: Long): Long? {
        var pos = start
        var boxes = 0
        var sawMoov = false
        val head = ByteArray(16)
        while (pos + 8 <= len) {
            raf.seek(pos)
            raf.readFully(head, 0, 8)
            var size = ((head[0].toLong() and 0xFF) shl 24) or ((head[1].toLong() and 0xFF) shl 16) or
                ((head[2].toLong() and 0xFF) shl 8) or (head[3].toLong() and 0xFF)
            val named = plain(head[4].toInt()) && plain(head[5].toInt()) && plain(head[6].toInt()) && plain(head[7].toInt())
            if (!named) break
            if (size == 1L) {
                if (pos + 16 > len) break
                raf.readFully(head, 8, 8)
                size = 0
                for (i in 8 until 16) size = (size shl 8) or (head[i].toLong() and 0xFF)
            } else if (size == 0L) {
                size = len - pos
            }
            if (size < 8) break
            if (pos + size > len) {
                // A real video box that runs off the end of the file means the video was cut short: no use.
                // Anything else is just whatever the camera wrote after the video.
                val name = String(head, 4, 4, Charsets.ISO_8859_1)
                if (name in WHOLE) return null
                break
            }
            if (head[4] == 'm'.code.toByte() && head[5] == 'o'.code.toByte() && head[6] == 'o'.code.toByte() && head[7] == 'v'.code.toByte()) sawMoov = true
            pos += size
            boxes++
        }
        return if (boxes >= 2 && sawMoov) pos else null
    }
}
