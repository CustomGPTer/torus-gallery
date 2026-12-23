// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

/**
 * HEIC (and AVIF) photos. The picture is never moved or re-made: the blocks
 * that hold information are wiped where they sit, so every position the file
 * relies on stays true, and anything tacked on after the picture is cut off.
 *
 * Pure Kotlin, no Android, so it is unit tested.
 */
object Heif {
    private val BRANDS = setOf("heic", "heix", "hevc", "hevx", "heim", "heis", "mif1", "msf1", "avif", "avis", "miaf")
    private val TAIL = setOf("mpvd", "free", "skip")

    fun isHeif(src: Src): Boolean {
        if (src.size < 16 || src.ascii(4, 4) != "ftyp") return false
        val len = minOf(src.u32be(0), 256L, src.size).toInt()
        if (len < 16) return false
        val b = src.bytes(0, len)
        if (String(b, 8, 4, Charsets.ISO_8859_1) in BRANDS) return true
        var o = 16
        while (o + 4 <= len) {
            if (String(b, o, 4, Charsets.ISO_8859_1) in BRANDS) return true
            o += 4
        }
        return false
    }

    private class Item(val id: Long, val type: String, val contentType: String)
    private class Extent(val pos: Long, val len: Long)

    class Result(val report: Report, val edits: Edits)

    fun inspect(src: Src): Report = analyse(src, null).report

    /** The changes that take out everything [p] does not allow. */
    fun plan(src: Src, p: Policy): Edits = analyse(src, p).edits

    private fun analyse(src: Src, p: Policy?): Result {
        val findings = ArrayList<Finding>()
        var cats = 0
        val patches = ArrayList<Patch>()
        fun add(cat: Int, detail: String) {
            if (findings.none { it.cat == cat && it.detail == detail }) findings.add(Finding(cat, detail))
            cats = cats or cat
        }

        val top = Boxes.list(src, 0, src.size)
        val meta = top.boxes.firstOrNull { it.type == "meta" } ?: throw BadFile("Not a HEIC picture.")
        val kids = Boxes.children(src, meta, 4)
        val idat = kids.firstOrNull { it.type == "idat" }
        val items = kids.firstOrNull { it.type == "iinf" }?.let { readItems(src, it) } ?: emptyList()
        val places = kids.firstOrNull { it.type == "iloc" }?.let { readPlaces(src, it, idat?.body ?: -1) } ?: emptyMap()

        // Rotation and colour are part of how a HEIC picture is built and cannot be taken out.
        kids.firstOrNull { it.type == "iprp" }?.let { iprp ->
            Boxes.children(src, iprp).firstOrNull { it.type == "ipco" }?.let { ipco ->
                for (prop in Boxes.children(src, ipco)) {
                    when (prop.type) {
                        "irot", "imir" -> add(Cat.ROTATION, "Rotation mark")
                        "colr" -> if (prop.bodyLen >= 4) {
                            val kind = src.ascii(prop.body, 4)
                            if (kind == "prof" || kind == "rICC") add(Cat.COLOUR, "Colour profile")
                        }
                    }
                }
            }
        }

        var furthest = 0L
        for (list in places.values) for (e in list ?: emptyList()) furthest = maxOf(furthest, e.pos + e.len)

        for (item in items) {
            val isExif = item.type == "Exif"
            val isXmp = item.type == "mime" && (item.contentType.contains("rdf+xml") || item.contentType.contains("xmp"))
            val isOther = !isExif && !isXmp && (item.type == "mime" || item.type == "uri ")
            if (!isExif && !isXmp && !isOther) continue
            val ext = places[item.id]
            val total = ext?.sumOf { it.len } ?: 0L
            if (ext == null || ext.isEmpty() || total <= 0 || total > 16L * 1024 * 1024 ||
                ext.any { it.pos < 0 || it.len < 0 || it.pos + it.len > src.size }
            ) {
                add(Cat.OTHER, "An information block that cannot be reached")
                continue
            }
            val old = ByteArray(total.toInt())
            var o = 0
            for (e in ext) {
                src.read(e.pos, old, o, e.len.toInt())
                o += e.len.toInt()
            }
            val new: ByteArray = when {
                isExif -> {
                    val at = if (old.size >= 4) 4 + Bin.u32be(old, 0) else Long.MAX_VALUE
                    val ex = if (at < old.size) ExifData.parse(old, at.toInt(), old.size - at.toInt()) else null
                    if (ex != null) for (f in ex.findings()) add(f.cat, f.detail)
                    else if (!Bin.isAllZero(old, minOf(4, old.size))) add(Cat.OTHER, "An EXIF block that cannot be read")
                    if (p == null) old
                    else if (at >= old.size) ByteArray(old.size)
                    else {
                        val room = old.size - at.toInt()
                        val tiff = ex?.rebuild(p)?.takeIf { it.size <= room }
                            ?: ex?.rebuild(p.copy(thumbnail = false))?.takeIf { it.size <= room }
                        val out = old.copyOf()
                        java.util.Arrays.fill(out, at.toInt(), out.size, 0.toByte())
                        val fill = tiff ?: ExifData.emptyTiff(room)
                        System.arraycopy(fill, 0, out, at.toInt(), fill.size)
                        out
                    }
                }
                isXmp -> {
                    val blank = old.all { it == 0x20.toByte() || it == 0.toByte() || it == 0x0A.toByte() }
                    val gain = !blank && Bin.indexOf(old, "hdrgm:") >= 0 && Jpeg.xmpIsPlain(old)
                    when {
                        blank -> old
                        gain -> {
                            add(Cat.COLOUR, "HDR brightness layer")
                            if (p == null || p.colour) old else ByteArray(old.size) { 0x20 }
                        }
                        else -> {
                            add(Cat.OTHER, "XMP data (can hold dates, software, edits)")
                            if (p == null) old else ByteArray(old.size) { 0x20 }
                        }
                    }
                }
                else -> {
                    if (!Bin.isAllZero(old)) add(Cat.OTHER, "Another information block")
                    if (p == null) old else ByteArray(old.size)
                }
            }
            if (p != null && !new.contentEquals(old)) {
                var from = 0
                for (e in ext) {
                    patches.add(Patch.bytes(e.pos, new.copyOfRange(from, from + e.len.toInt())))
                    from += e.len.toInt()
                }
            }
        }

        // Loose boxes that hold no picture.
        for (b in top.boxes) {
            when (b.type) {
                "uuid" -> {
                    add(Cat.OTHER, "Another app's data block")
                    if (p != null) patches.addAll(Patch.blank(b))
                }
                "free", "skip" -> if (!Boxes.allZero(src, b.body, b.end)) {
                    add(Cat.OTHER, "Left-over data in unused space")
                    if (p != null) patches.add(Patch.zeros(b.body, b.bodyLen))
                }
            }
        }

        // What is tacked on after the picture: a motion clip, Samsung's data, or anything else.
        var cut = if (top.junkFrom >= 0) top.junkFrom else src.size
        var i = top.boxes.size - 1
        var clipBox = false
        while (i >= 0 && top.boxes[i].type in TAIL && top.boxes[i].end == cut) {
            if (top.boxes[i].type == "mpvd") clipBox = true
            cut = top.boxes[i].start
            i--
        }
        val hasTail = clipBox || top.junkFrom >= 0
        var newLength = -1L
        if (hasTail) {
            // The clip's own box, when it has one, then whatever is past the last box.
            val clips = top.boxes.drop(i + 1).filter { it.type == "mpvd" }
            val found = ArrayList<Finding>()
            for (c in clips) if (!Boxes.allZero(src, c.body, c.end)) {
                found.add(Finding(Cat.MOTION, "A short video clip after the picture"))
                found.addAll(Tail.inClip(SliceSrc(src, c.body, c.end)))
            }
            if (top.junkFrom >= 0) found.addAll(Tail.look(src, top.junkFrom))
            for (f in found) add(f.cat, f.detail)
            if (p != null) {
                val keep = p.samsung || (p.motion && found.any { it.cat == Cat.MOTION })
                if (!keep && furthest <= cut) {
                    newLength = cut
                    patches.removeAll { it.pos >= cut }
                } else {
                    for (c in clips) if (p.motion) patches.addAll(Tail.cleanClip(SliceSrc(src, c.body, c.end), c.body, p)) else patches.add(Patch.zeros(c.body, c.bodyLen))
                    if (top.junkFrom >= 0) patches.addAll(Tail.wipe(src, top.junkFrom, p))
                }
            }
        }
        return Result(Report(true, cats, findings), Edits(patches, newLength))
    }

    private fun cstr(d: ByteArray, from: Int): Pair<String, Int> {
        var e = from
        while (e < d.size && d[e] != 0.toByte()) e++
        return String(d, from, e - from, Charsets.UTF_8) to minOf(e + 1, d.size)
    }

    private fun readItems(src: Src, iinf: Box): List<Item> {
        val out = ArrayList<Item>()
        val version = src.u8(iinf.body)
        val skip = if (version == 0) 6 else 8
        for (b in Boxes.children(src, iinf, skip)) {
            if (b.type != "infe" || b.bodyLen < 8 || b.bodyLen > 4096) continue
            val d = src.bytes(b.body, b.bodyLen.toInt())
            val v = d[0].toInt() and 0xFF
            var o = 4
            try {
                if (v >= 2) {
                    val id = if (v == 2) Bin.u16be(d, o).toLong().also { o += 2 } else Bin.u32be(d, o).also { o += 4 }
                    o += 2
                    val type = String(d, o, 4, Charsets.ISO_8859_1)
                    o += 4
                    val (_, afterName) = cstr(d, o)
                    val content = if (type == "mime") cstr(d, afterName).first else ""
                    out.add(Item(id, type, content.lowercase()))
                } else {
                    val id = Bin.u16be(d, o).toLong()
                    o += 4
                    val (_, afterName) = cstr(d, o)
                    val content = cstr(d, afterName).first
                    out.add(Item(id, "mime", content.lowercase()))
                }
            } catch (_: Exception) {
            }
        }
        return out
    }

    /** Where each item's bytes sit in the file. Null for an item kept somewhere this cannot follow. */
    private fun readPlaces(src: Src, iloc: Box, idatBody: Long): Map<Long, List<Extent>?> {
        val out = HashMap<Long, List<Extent>?>()
        if (iloc.bodyLen < 8 || iloc.bodyLen > 16L * 1024 * 1024) return out
        val d = src.bytes(iloc.body, iloc.bodyLen.toInt())
        try {
            val version = d[0].toInt() and 0xFF
            var o = 4
            val offsetSize = (d[o].toInt() shr 4) and 0xF
            val lengthSize = d[o].toInt() and 0xF
            o++
            val baseSize = (d[o].toInt() shr 4) and 0xF
            val indexSize = if (version == 1 || version == 2) d[o].toInt() and 0xF else 0
            o++
            fun num(size: Int): Long {
                var v = 0L
                for (k in 0 until size) v = (v shl 8) or (d[o + k].toLong() and 0xFF)
                o += size
                return v
            }
            val count = if (version < 2) num(2) else num(4)
            for (n in 0 until count) {
                val id = if (version < 2) num(2) else num(4)
                val method = if (version == 1 || version == 2) (num(2) and 0xF).toInt() else 0
                val dataRef = num(2)
                val base = num(baseSize)
                val extents = num(2).toInt()
                val list = ArrayList<Extent>()
                var ok = dataRef == 0L
                for (k in 0 until extents) {
                    if (indexSize > 0) num(indexSize)
                    val off = num(offsetSize)
                    val len = num(lengthSize)
                    when (method) {
                        0 -> list.add(Extent(base + off, len))
                        1 -> if (idatBody >= 0) list.add(Extent(idatBody + base + off, len)) else ok = false
                        else -> ok = false
                    }
                }
                out[id] = if (ok) list else null
            }
        } catch (_: Exception) {
        }
        return out
    }
}
