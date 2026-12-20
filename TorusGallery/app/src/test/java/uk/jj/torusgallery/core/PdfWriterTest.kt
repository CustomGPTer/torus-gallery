// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class PdfWriterTest {
    private fun image(name: String, w: Int, h: Int) =
        PdfImage(javaClass.classLoader!!.getResourceAsStream(name)!!.readBytes(), w, h)

    private fun sample(n: Int): ByteArray {
        val entries = (0 until n).map { i ->
            PdfEntry(
                name = "Kitchen_20261117_0608${10 + i}_00${i + 1}.jpg",
                date = "17 Nov 2026, 06:08",
                tags = if (i % 2 == 0) listOf("snagging", "before", "north wall") else emptyList(),
                note = when (i % 3) {
                    0 -> "Crack running from the window reveal down to the skirting (about 1.2 m). " +
                        "Needs raking out and filling before the decorators are back on Thursday. " +
                        "Photo taken before any making good – see also the two close-ups that follow. " +
                        "Cost £45 est. “quoted” text and brackets (like these) and a back\\slash. " +
                        "And a lot more words so that this note runs past the room there is for it on the page " +
                        "and has to be cut short with dots at the end of the last line that fits in the space."
                    1 -> ""
                    else -> "Short note."
                },
            )
        }
        val out = ByteArrayOutputStream()
        PdfWriter(out).write("Kitchen refit", "$n photos  ·  17 Nov 2026  ·  Report made 17 Nov 2026, 10:40", entries) { i ->
            when (i % 4) {
                0 -> image("plain.jpg", 640, 480)
                1 -> image("tall.jpg", 480, 640)
                2 -> image("camera_xmp.jpg", 640, 480)
                else -> null // a picture that could not be read
            }
        }
        return out.toByteArray()
    }

    @Test fun writesAWellFormedFile() {
        val pdf = sample(5)
        val text = String(pdf, Charsets.ISO_8859_1)
        assertTrue(text.startsWith("%PDF-1.4"))
        assertTrue(text.trimEnd().endsWith("%%EOF"))
        assertEquals("three pages for five photos", 3, Regex("/Type /Page\\b").findAll(text).count())
        assertTrue(text.contains("/Count 3"))
        // Every "where each part starts" entry really does point at the start of that part.
        val xrefAt = Regex("startxref\\n(\\d+)").find(text)!!.groupValues[1].toInt()
        assertTrue(text.substring(xrefAt).startsWith("xref\n"))
        val lines = text.substring(xrefAt).lines()
        val count = lines[1].split(' ')[1].toInt()
        for (n in 1 until count) {
            val off = lines[2 + n].substring(0, 10).toInt()
            assertTrue("part $n", text.substring(off).startsWith("$n 0 obj"))
        }
        // Kept for looking at with ordinary PDF tools.
        File("build/test-output").mkdirs()
        File("build/test-output/sample-report.pdf").writeBytes(pdf)
    }

    @Test fun emptyReportStillHasAPage() {
        val text = String(sample(0), Charsets.ISO_8859_1)
        assertEquals(1, Regex("/Type /Page\\b").findAll(text).count())
    }

    @Test fun textIsEscaped() {
        assertEquals("(a \\(b\\) \\\\ c)", PdfWriter.pdfString("a (b) \\ c"))
        assertEquals("(\\243 5 \\226 ok ?)", PdfWriter.pdfString("£ 5 – ok 中"))
    }

    @Test fun wrapping() {
        val long = "word ".repeat(200).trim()
        val lines = PdfWriter.wrap(long, 9f, 300f, 3)
        assertEquals(3, lines.size)
        for (l in lines) assertTrue(PdfWriter.width(l, 9f, false) <= 300f)
        assertTrue(lines.last().endsWith("..."))
        assertEquals(listOf("short"), PdfWriter.wrap("short", 9f, 300f, 3))
        assertEquals(emptyList<String>(), PdfWriter.wrap("anything", 9f, 300f, 0))
        val two = PdfWriter.wrap("one two", 9f, 300f, 1)
        assertEquals(listOf("one two"), two)
        assertTrue(PdfWriter.fit("a very long file name indeed.jpg", 9f, 60f, true).endsWith("..."))
    }
}
