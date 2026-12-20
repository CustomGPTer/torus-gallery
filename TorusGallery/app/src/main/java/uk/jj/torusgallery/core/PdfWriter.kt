// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.io.OutputStream

/** A picture ready to go into the report: JPEG bytes and its size in pixels. */
class PdfImage(val jpeg: ByteArray, val width: Int, val height: Int)

/** One photo's entry in the report. */
class PdfEntry(
    val name: String,
    val date: String,
    val tags: List<String>,
    val note: String,
)

/**
 * Writes the photo report as a PDF: A4, two photos to a page, each with its
 * name, date, tags and note underneath.
 *
 * The file is written directly (pictures go in as JPEG, untouched) so a
 * report of fifty photos stays a few megabytes. Pure Kotlin - no Android -
 * so it is unit tested and the output can be checked with ordinary PDF tools.
 */
class PdfWriter(private val out: OutputStream) {
    private var written = 0L
    private val offsets = ArrayList<Long>() // offsets[n-1] = where object n starts

    private fun raw(bytes: ByteArray) {
        out.write(bytes)
        written += bytes.size
    }

    private fun raw(s: String) = raw(s.toByteArray(Charsets.ISO_8859_1))

    private fun newId(): Int {
        offsets.add(-1L)
        return offsets.size
    }

    private fun begin(id: Int) {
        offsets[id - 1] = written
        raw("$id 0 obj\n")
    }

    private fun end() = raw("endobj\n")

    private fun obj(id: Int, body: String) {
        begin(id)
        raw(body)
        raw("\n")
        end()
    }

    private fun stream(id: Int, dict: String, data: ByteArray) {
        begin(id)
        raw("<< $dict /Length ${data.size} >>\nstream\n")
        raw(data)
        raw("\nendstream\n")
        end()
    }

    /**
     * Writes the whole report. [image] is asked for each photo in turn (so only
     * one is in memory at a time) and may return null if it cannot be read.
     */
    fun write(
        title: String,
        subtitle: String,
        entries: List<PdfEntry>,
        image: (Int) -> PdfImage?,
    ) {
        raw("%PDF-1.4\n")
        raw(byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))

        val catalog = newId()
        val pages = newId()
        val fontRegular = newId()
        val fontBold = newId()
        val info = newId()

        obj(fontRegular, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
        obj(fontBold, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>")

        val pageCount = maxOf(1, (entries.size + PER_PAGE - 1) / PER_PAGE)
        val pageIds = ArrayList<Int>()

        for (p in 0 until pageCount) {
            val c = StringBuilder()
            val xobjects = StringBuilder()

            // Header band
            c.text(MARGIN, PAGE_H - MARGIN - 14f, title, 14f, bold = true, maxWidth = CONTENT_W - 90f)
            c.textRight(PAGE_W - MARGIN, PAGE_H - MARGIN - 12f, "Page ${p + 1} of $pageCount", 9f, grey = true)
            if (subtitle.isNotEmpty()) {
                c.text(MARGIN, PAGE_H - MARGIN - 29f, subtitle, 9f, grey = true, maxWidth = CONTENT_W)
            }
            c.append("0.8 G 0.6 w ${f(MARGIN)} ${f(PAGE_H - MARGIN - HEADER_H + 6f)} m ")
                .append("${f(PAGE_W - MARGIN)} ${f(PAGE_H - MARGIN - HEADER_H + 6f)} l S\n")

            for (slot in 0 until PER_PAGE) {
                val index = p * PER_PAGE + slot
                if (index >= entries.size) break
                val e = entries[index]
                val slotTop = PAGE_H - MARGIN - HEADER_H - slot * SLOT_H
                val boxTop = slotTop - 8f
                val boxBottom = boxTop - IMAGE_H

                val img = try { image(index) } catch (ex: Exception) { null }
                if (img != null && img.width > 0 && img.height > 0) {
                    val id = newId()
                    stream(
                        id,
                        "/Type /XObject /Subtype /Image /Width ${img.width} /Height ${img.height} " +
                            "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode",
                        img.jpeg
                    )
                    val scale = minOf(CONTENT_W / img.width, IMAGE_H / img.height)
                    val w = img.width * scale
                    val h = img.height * scale
                    val x = MARGIN + (CONTENT_W - w) / 2f
                    val y = boxBottom + (IMAGE_H - h) / 2f
                    val name = "Im$slot"
                    xobjects.append("/$name $id 0 R ")
                    c.append("q ${f(w)} 0 0 ${f(h)} ${f(x)} ${f(y)} cm /$name Do Q\n")
                } else {
                    c.append("0.93 g ${f(MARGIN)} ${f(boxBottom)} ${f(CONTENT_W)} ${f(IMAGE_H)} re f\n")
                    c.text(MARGIN + 12f, boxBottom + IMAGE_H / 2f, "This picture could not be added.", 9f, grey = true)
                }

                // Caption
                var y = boxBottom - 14f
                c.text(MARGIN, y, e.name, 9.5f, bold = true, maxWidth = CONTENT_W - 150f)
                c.textRight(PAGE_W - MARGIN, y, e.date, 9f, grey = true)
                y -= LINE
                var linesLeft = CAPTION_LINES
                if (e.tags.isNotEmpty()) {
                    for (line in wrap("Tags: " + e.tags.joinToString(", "), 9f, CONTENT_W, 2)) {
                        c.text(MARGIN, y, line, 9f)
                        y -= LINE
                        linesLeft--
                    }
                }
                if (e.note.isNotBlank()) {
                    for (line in wrap(e.note.trim(), 9f, CONTENT_W, linesLeft)) {
                        c.text(MARGIN, y, line, 9f)
                        y -= LINE
                    }
                }
            }

            val content = newId()
            stream(content, "", c.toString().toByteArray(Charsets.ISO_8859_1))
            val page = newId()
            obj(
                page,
                "<< /Type /Page /Parent $pages 0 R /MediaBox [0 0 ${f(PAGE_W)} ${f(PAGE_H)}] " +
                    "/Resources << /Font << /F1 $fontRegular 0 R /F2 $fontBold 0 R >> " +
                    "/XObject << $xobjects>> >> /Contents $content 0 R >>"
            )
            pageIds.add(page)
        }

        obj(pages, "<< /Type /Pages /Count ${pageIds.size} /Kids [${pageIds.joinToString(" ") { "$it 0 R" }}] >>")
        obj(catalog, "<< /Type /Catalog /Pages $pages 0 R >>")
        obj(info, "<< /Title ${pdfString(title)} /Producer (Torus Gallery) >>")

        val xref = written
        val sb = StringBuilder()
        sb.append("xref\n0 ${offsets.size + 1}\n")
        sb.append("0000000000 65535 f \n")
        for (o in offsets) sb.append(String.format(java.util.Locale.ROOT, "%010d 00000 n \n", o))
        sb.append("trailer\n<< /Size ${offsets.size + 1} /Root $catalog 0 R /Info $info 0 R >>\n")
        sb.append("startxref\n$xref\n%%EOF\n")
        raw(sb.toString())
        out.flush()
    }

    // ------------------------------------------------------------ text helpers

    private fun StringBuilder.text(
        x: Float, y: Float, s: String, size: Float,
        bold: Boolean = false, grey: Boolean = false, maxWidth: Float = Float.MAX_VALUE,
    ): StringBuilder {
        val shown = fit(s, size, maxWidth, bold)
        append(if (grey) "0.42 g " else "0.1 g ")
        append("BT /").append(if (bold) "F2" else "F1").append(' ').append(f(size)).append(" Tf ")
        append(f(x)).append(' ').append(f(y)).append(" Td ").append(pdfString(shown)).append(" Tj ET\n")
        return this
    }

    private fun StringBuilder.textRight(x: Float, y: Float, s: String, size: Float, grey: Boolean = false) =
        text(x - width(s, size, false), y, s, size, grey = grey)

    companion object {
        const val PAGE_W = 595.28f
        const val PAGE_H = 841.89f
        const val MARGIN = 36f
        const val CONTENT_W = PAGE_W - 2 * MARGIN
        const val HEADER_H = 44f
        const val PER_PAGE = 2
        const val SLOT_H = (PAGE_H - 2 * MARGIN - HEADER_H) / PER_PAGE
        const val LINE = 11.5f
        const val CAPTION_LINES = 5
        /** Height left for the picture once the caption has its room. */
        const val IMAGE_H = SLOT_H - 8f - 14f - (CAPTION_LINES + 1) * LINE - 6f

        private fun f(v: Float): String {
            val s = String.format(java.util.Locale.ROOT, "%.2f", v)
            return s.trimEnd('0').trimEnd('.').ifEmpty { "0" }
        }

        // Widths of the standard Helvetica letters, in thousandths of the type size.
        private val WIDTHS = intArrayOf(
            278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278, // space .. /
            556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556, // 0 .. ?
            1015, 667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778, // @ .. O
            667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278, 278, 278, 469, 556, // P .. _
            333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556, // ` .. o
            556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584,      // p .. ~
        )

        /** Width of [s] in points at [size]. Bold is a little wider. */
        fun width(s: String, size: Float, bold: Boolean): Float {
            var w = 0
            for (ch in s) {
                val b = winAnsi(ch)
                w += if (b in 32..126) WIDTHS[b - 32] else 556
            }
            return w * size / 1000f * (if (bold) 1.08f else 1f)
        }

        /** Cuts [s] with "..." so it fits [maxWidth]. */
        fun fit(s: String, size: Float, maxWidth: Float, bold: Boolean): String {
            val clean = s.replace('\n', ' ').replace('\r', ' ')
            if (width(clean, size, bold) <= maxWidth) return clean
            var end = clean.length
            while (end > 1 && width(clean.substring(0, end) + "...", size, bold) > maxWidth) end--
            return clean.substring(0, end).trimEnd() + "..."
        }

        /** Breaks [s] into at most [maxLines] lines no wider than [maxWidth]. */
        fun wrap(s: String, size: Float, maxWidth: Float, maxLines: Int): List<String> {
            if (maxLines <= 0) return emptyList()
            val words = s.replace('\r', ' ').replace('\n', ' ').split(' ').filter { it.isNotEmpty() }
            val lines = ArrayList<String>()
            var line = ""
            var i = 0
            while (i < words.size) {
                val w = words[i]
                val candidate = if (line.isEmpty()) w else "$line $w"
                if (width(candidate, size, false) <= maxWidth) {
                    line = candidate
                    i++
                } else if (line.isEmpty()) {
                    // One very long word: cut it.
                    lines.add(fit(w, size, maxWidth, false))
                    i++
                } else {
                    lines.add(line)
                    line = ""
                }
                if (lines.size == maxLines) break
            }
            if (lines.size < maxLines && line.isNotEmpty()) {
                lines.add(line)
            } else if (i < words.size || (lines.size == maxLines && line.isNotEmpty())) {
                // Text left over: mark the last line as cut short.
                val last = lines[lines.size - 1]
                lines[lines.size - 1] = fit("$last ...", size, maxWidth, false).let {
                    if (it.endsWith("...")) it else "$it..."
                }
            }
            return lines
        }

        /** The byte a character has in the PDF's standard Western letter set, or '?'. */
        fun winAnsi(ch: Char): Int {
            val c = ch.code
            if (c in 32..126 || c in 160..255) return c
            return when (ch) {
                '€' -> 0x80; '‚' -> 0x82; 'ƒ' -> 0x83; '„' -> 0x84
                '…' -> 0x85; '†' -> 0x86; '‡' -> 0x87; 'ˆ' -> 0x88
                '‰' -> 0x89; 'Š' -> 0x8A; '‹' -> 0x8B; 'Œ' -> 0x8C
                'Ž' -> 0x8E; '‘' -> 0x91; '’' -> 0x92; '“' -> 0x93
                '”' -> 0x94; '•' -> 0x95; '–' -> 0x96; '—' -> 0x97
                '˜' -> 0x98; '™' -> 0x99; 'š' -> 0x9A; '›' -> 0x9B
                'œ' -> 0x9C; 'ž' -> 0x9E; 'Ÿ' -> 0x9F
                '\t', '\n', '\r' -> 32
                else -> '?'.code
            }
        }

        /** Text as a PDF string: brackets escaped, anything non-ASCII written as a code. */
        fun pdfString(s: String): String {
            val sb = StringBuilder("(")
            for (ch in s) {
                val b = winAnsi(ch)
                when {
                    b == '('.code || b == ')'.code || b == '\\'.code -> sb.append('\\').append(b.toChar())
                    b in 32..126 -> sb.append(b.toChar())
                    else -> sb.append('\\').append(String.format(java.util.Locale.ROOT, "%03o", b))
                }
            }
            return sb.append(')').toString()
        }
    }
}
