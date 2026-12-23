// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Writes tags and a note into a JPEG file, in the standard place other
 * programs read them from (an XMP block: dc:subject for tags, dc:description
 * and exif:UserComment for the note).
 *
 * Only the small header at the front of the file is changed. The picture
 * itself, and anything the camera adds after it (motion-photo video, HDR
 * gain map), is copied across byte for byte. If anything about the file looks
 * unusual the write is refused and the file is left as it was.
 *
 * Pure Kotlin - no Android - so it is unit tested.
 */
object XmpJpeg {
    private const val NS_MARK = "urn:lightbox:meta:1"
    private val XMP_HEADER = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.ISO_8859_1)
    private val EXIF_HEADER = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
    private val MPF_HEADER = "MPF\u0000".toByteArray(Charsets.ISO_8859_1)

    /** Largest header area that will be handled (camera files are far below this). */
    private const val MAX_HEADER = 16 * 1024 * 1024

    /** Largest XMP text that fits in one JPEG segment. */
    private const val MAX_XMP = 65533 - 29

    private class Seg(val marker: Int, val start: Int, val end: Int) {
        val payloadStart: Int get() = start + 4
    }

    private class Parsed(val header: ByteArray, val segs: List<Seg>)

    private val OWN_BLOCK = Regex(
        "\\s*<rdf:Description\\b[^>]*\\bxmlns:lightbox=\"" + Regex.escape(NS_MARK) + "\"[^>]*>.*?</rdf:Description>",
        RegexOption.DOT_MATCHES_ALL
    )

    fun isJpegName(name: String): Boolean = Naming.isJpegName(name)

    // ------------------------------------------------------------------ read

    private fun parse(raf: RandomAccessFile): Parsed? {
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
            // Start of the picture data: the header area ends here.
            if (m == 0xDA || m == 0xD9) break
            // Padding or stand-alone markers in the header area: leave such files alone.
            if (m <= 0x01 || m == 0xFF || (m in 0xD0..0xD7)) return null
            val hi = raf.read()
            val lo = raf.read()
            if (hi < 0 || lo < 0) return null
            val segLen = (hi shl 8) or lo
            if (segLen < 2) return null
            val end = pos + 2 + segLen
            if (end > len || end > MAX_HEADER) return null
            segs.add(Seg(m, pos.toInt(), end.toInt()))
            pos = end
        }
        val header = ByteArray(pos.toInt())
        raf.seek(0)
        raf.readFully(header)
        return Parsed(header, segs)
    }

    private fun startsWith(a: ByteArray, at: Int, prefix: ByteArray, limit: Int): Boolean {
        if (at + prefix.size > limit) return false
        for (i in prefix.indices) if (a[at + i] != prefix[i]) return false
        return true
    }

    private fun isXmp(p: Parsed, s: Seg) =
        s.marker == 0xE1 && startsWith(p.header, s.payloadStart, XMP_HEADER, s.end)

    private fun isExif(p: Parsed, s: Seg) =
        s.marker == 0xE1 && startsWith(p.header, s.payloadStart, EXIF_HEADER, s.end)

    private fun isMpf(p: Parsed, s: Seg) =
        s.marker == 0xE2 && startsWith(p.header, s.payloadStart, MPF_HEADER, s.end)

    private fun xmpText(p: Parsed, s: Seg): String =
        String(p.header, s.payloadStart + XMP_HEADER.size, s.end - s.payloadStart - XMP_HEADER.size, Charsets.UTF_8)

    /** The tags and note Torus Gallery wrote into this file, or null if there are none. */
    fun read(file: File): Pair<List<String>, String>? {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val p = parse(raf) ?: return null
                val seg = p.segs.firstOrNull { isXmp(p, it) } ?: return null
                val block = OWN_BLOCK.find(xmpText(p, seg))?.value ?: return null
                val tags = Regex("<dc:subject>.*?</dc:subject>", RegexOption.DOT_MATCHES_ALL).find(block)?.value
                    ?.let { Regex("<rdf:li[^>]*>(.*?)</rdf:li>", RegexOption.DOT_MATCHES_ALL).findAll(it) }
                    ?.map { unescape(it.groupValues[1]) }?.toList() ?: emptyList()
                val note = Regex("<dc:description>.*?<rdf:li[^>]*>(.*?)</rdf:li>", RegexOption.DOT_MATCHES_ALL)
                    .find(block)?.groupValues?.get(1)?.let { unescape(it) } ?: ""
                tags to note
            }
        } catch (e: Exception) {
            null
        }
    }

    /** The star rating Torus Gallery wrote into this file (1 to 5), or 0 if there is none. */
    fun readRating(file: File): Int {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val p = parse(raf) ?: return 0
                val seg = p.segs.firstOrNull { isXmp(p, it) } ?: return 0
                val block = OWN_BLOCK.find(xmpText(p, seg))?.value ?: return 0
                Regex("<xmp:Rating>(\\d)</xmp:Rating>").find(block)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            }
        } catch (e: Exception) {
            0
        }
    }

    // ----------------------------------------------------------------- write

    /**
     * Copies [src] to [dest] with [tags] and [note] written in. Returns false,
     * writing nothing useful, if the file is not a JPEG this can safely edit.
     * [dest] must be a different file from [src].
     */
    fun rewrite(src: File, dest: File, tags: List<String>, note: String, rating: Int = 0): Boolean {
        try {
            RandomAccessFile(src, "r").use { raf ->
                val p = parse(raf) ?: return false
                val xmpSeg = p.segs.firstOrNull { isXmp(p, it) }
                val mpfSeg = p.segs.firstOrNull { isMpf(p, it) }

                // Where a new XMP segment goes: straight after the JFIF / Exif segments.
                var insertAt = 2
                for (s in p.segs) {
                    if (s.marker == 0xE0 || isExif(p, s)) insertAt = s.end else break
                }
                // The camera's multi-picture index points forward from where it
                // sits. Anything added must go in front of it, never behind.
                if (mpfSeg != null) {
                    if (xmpSeg != null && xmpSeg.start > mpfSeg.start) return false
                    if (xmpSeg == null && insertAt > mpfSeg.start) return false
                }

                val existing = xmpSeg?.let { xmpText(p, it) }
                val merged = merge(existing, tags, note, rating) ?: return false
                if (existing == null && merged.isEmpty()) {
                    // Nothing to write and nothing there: plain copy.
                    src.copyTo(dest, overwrite = true)
                    return true
                }
                val xml = merged.toByteArray(Charsets.UTF_8)
                if (xml.size > MAX_XMP) return false

                val segLen = 2 + XMP_HEADER.size + xml.size
                val seg = ByteArrayOutputStream(segLen + 2)
                seg.write(0xFF)
                seg.write(0xE1)
                seg.write(segLen shr 8)
                seg.write(segLen and 0xFF)
                seg.write(XMP_HEADER)
                seg.write(xml)
                val newSeg = seg.toByteArray()

                val cutFrom = xmpSeg?.start ?: insertAt
                val cutTo = xmpSeg?.end ?: insertAt
                val delta = newSeg.size - (cutTo - cutFrom)

                val head = ByteArrayOutputStream(p.header.size + newSeg.size)
                head.write(p.header, 0, cutFrom)
                head.write(newSeg)
                head.write(p.header, cutTo, p.header.size - cutTo)
                val newHeader = head.toByteArray()

                if (mpfSeg != null && delta != 0) {
                    patchMpfPrimarySize(newHeader, mpfSeg.start + delta, mpfSeg.end + delta, delta)
                }

                FileOutputStream(dest).use { out ->
                    out.write(newHeader)
                    raf.seek(p.header.size.toLong())
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = raf.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                    out.fd.sync()
                }
                return dest.length() == src.length() + delta
            }
        } catch (e: Exception) {
            return false
        }
    }

    /**
     * The first entry in the camera's multi-picture index records how long the
     * main picture is. The main picture has just grown by [delta], so that
     * number is brought up to date. Anything unexpected and it is left alone.
     */
    private fun patchMpfPrimarySize(h: ByteArray, segStart: Int, segEnd: Int, delta: Int) {
        try {
            val base = segStart + 4 + MPF_HEADER.size
            if (base + 8 > segEnd) return
            val little = when {
                h[base] == 'I'.code.toByte() && h[base + 1] == 'I'.code.toByte() -> true
                h[base] == 'M'.code.toByte() && h[base + 1] == 'M'.code.toByte() -> false
                else -> return
            }
            fun u16(at: Int): Int {
                val a = h[at].toInt() and 0xFF
                val b = h[at + 1].toInt() and 0xFF
                return if (little) (b shl 8) or a else (a shl 8) or b
            }
            fun u32(at: Int): Long {
                var v = 0L
                for (i in 0 until 4) {
                    val byte = (h[at + i].toInt() and 0xFF).toLong()
                    v = if (little) v or (byte shl (8 * i)) else (v shl 8) or byte
                }
                return v
            }
            fun put32(at: Int, v: Long) {
                for (i in 0 until 4) {
                    val shift = if (little) 8 * i else 8 * (3 - i)
                    h[at + i] = ((v shr shift) and 0xFF).toByte()
                }
            }
            if (u16(base + 2) != 0x002A) return
            val ifd = base + u32(base + 4).toInt()
            if (ifd < base || ifd + 2 > segEnd) return
            val count = u16(ifd)
            for (i in 0 until count) {
                val e = ifd + 2 + i * 12
                if (e + 12 > segEnd) return
                if (u16(e) != 0xB002) continue
                val bytes = u32(e + 4)
                if (bytes < 16) return
                val entry = base + u32(e + 8).toInt()
                if (entry < base || entry + 16 > segEnd) return
                val size = u32(entry + 4)
                val offset = u32(entry + 8)
                if (offset != 0L || size <= 0L) return
                put32(entry + 4, size + delta)
                return
            }
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------------- xml

    private fun escape(s: String): String {
        val sb = StringBuilder(s.length + 16)
        for (c in s) {
            when {
                c == '&' -> sb.append("&amp;")
                c == '<' -> sb.append("&lt;")
                c == '>' -> sb.append("&gt;")
                c == '"' -> sb.append("&quot;")
                c == '\n' -> sb.append("&#10;")
                c < ' ' -> sb.append(' ')
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun unescape(s: String): String =
        s.replace("&#10;", "\n").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&amp;", "&")

    private fun block(tags: List<String>, note: String, rating: Int): String {
        if (tags.isEmpty() && note.isBlank() && rating <= 0) return ""
        val sb = StringBuilder()
        sb.append("\n<rdf:Description rdf:about=\"\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\"")
        sb.append(" xmlns:exif=\"http://ns.adobe.com/exif/1.0/\" xmlns:xmp=\"http://ns.adobe.com/xap/1.0/\"")
        sb.append(" xmlns:lightbox=\"").append(NS_MARK)
        sb.append("\" lightbox:v=\"1\">")
        // Stars, the way other photo programs read them: a number from 1 to 5.
        if (rating > 0) sb.append("<xmp:Rating>").append(rating.coerceIn(1, 5)).append("</xmp:Rating>")
        if (tags.isNotEmpty()) {
            sb.append("<dc:subject><rdf:Bag>")
            for (t in tags) sb.append("<rdf:li>").append(escape(t)).append("</rdf:li>")
            sb.append("</rdf:Bag></dc:subject>")
        }
        if (note.isNotBlank()) {
            val n = escape(note.trim())
            sb.append("<dc:description><rdf:Alt><rdf:li xml:lang=\"x-default\">").append(n)
            sb.append("</rdf:li></rdf:Alt></dc:description>")
            sb.append("<exif:UserComment><rdf:Alt><rdf:li xml:lang=\"x-default\">").append(n)
            sb.append("</rdf:li></rdf:Alt></exif:UserComment>")
        }
        sb.append("</rdf:Description>")
        return sb.toString()
    }

    /**
     * Puts Torus Gallery's block into the file's existing XMP text (keeping
     * everything the camera wrote), or makes a fresh one. Returns null if the
     * existing text is not in a shape this understands.
     */
    internal fun merge(existing: String?, tags: List<String>, note: String, rating: Int = 0): String? {
        val own = block(tags, note, rating)
        if (existing == null) {
            if (own.isEmpty()) return ""
            return "<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>" +
                "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">" +
                "<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">" +
                own + "\n</rdf:RDF></x:xmpmeta><?xpacket end=\"w\"?>"
        }
        var x = OWN_BLOCK.replace(existing, "")
        val close = x.lastIndexOf("</rdf:RDF>")
        if (close < 0) return null
        x = x.substring(0, close) + own.trimStart('\n').let { if (it.isEmpty()) "" else it + "\n" } + x.substring(close)
        if (x.toByteArray(Charsets.UTF_8).size > MAX_XMP) {
            // Cameras leave a run of blank padding at the very end for this purpose. Only that is used: spaces anywhere else are part of what somebody wrote.
            val end = x.lastIndexOf("<?xpacket end")
            if (end > 0) {
                val root = x.lastIndexOf('>', end - 1) + 1
                if (root > 0 && x.substring(root, end).isBlank()) x = x.substring(0, root) + "\n" + x.substring(end)
            }
        }
        return x
    }
}
