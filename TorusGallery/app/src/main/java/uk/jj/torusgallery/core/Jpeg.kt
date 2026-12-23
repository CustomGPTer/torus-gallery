// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.io.ByteArrayOutputStream

/**
 * Takes the information out of a JPEG without touching the picture.
 *
 * A JPEG is a row of blocks. Some hold the picture (and are copied across byte
 * for byte); the rest hold information about it, and after the picture a
 * Samsung phone may add more: an HDR brightness layer, extra pictures, a
 * motion clip. Each block is kept or left out according to the [Policy].
 *
 * Pure Kotlin, no Android, so it is unit tested.
 */
object Jpeg {
    /** One block. [scan] blocks are picture data and run up to the next block. */
    class Piece(val marker: Int, val start: Long, val len: Long, val scan: Boolean = false)

    /** One whole picture inside the file: from its first byte to just after its end mark. */
    class Image(val start: Long, val pieces: List<Piece>, val end: Long)

    enum class Kind { JFIF, JFXX, EXIF, XMP, XMP_EXT, ICC, MPF, ISO_GAIN, ADOBE, IPTC, COMMENT, APP_OTHER, PICTURE }

    private const val XMP_ID = "http://ns.adobe.com/xap/1.0/\u0000"
    private const val XMP_EXT_ID = "http://ns.adobe.com/xmp/extension/\u0000"
    private const val ISO_ID = "urn:iso:std:iso:ts:21496:-1\u0000"
    private const val CHUNK = 256 * 1024

    fun isJpeg(src: Src): Boolean = src.size >= 4 && src.u8(0) == 0xFF && src.u8(1) == 0xD8 && src.u8(2) == 0xFF

    // ------------------------------------------------------------------ reading

    /**
     * Reads the blocks of the picture that starts at [start]. With [headerOnly]
     * it stops at the first block of picture data ([Image.end] is then -1).
     */
    fun parse(src: Src, start: Long, headerOnly: Boolean = false): Image {
        if (start + 4 > src.size || src.u8(start) != 0xFF || src.u8(start + 1) != 0xD8) throw BadFile("Not a JPEG.")
        val pieces = ArrayList<Piece>()
        var pos = start + 2
        while (true) {
            if (pos + 2 > src.size) throw BadFile("JPEG ends early.")
            if (src.u8(pos) != 0xFF) throw BadFile("JPEG is damaged.")
            val m = src.u8(pos + 1)
            if (m == 0xFF) {
                pos++
                continue
            }
            if (m == 0xD9) return Image(start, pieces, pos + 2)
            if (m == 0x01 || m in 0xD0..0xD7) {
                pieces.add(Piece(m, pos, 2))
                pos += 2
                continue
            }
            if (m == 0xD8 || m == 0x00) throw BadFile("JPEG is damaged.")
            if (pos + 4 > src.size) throw BadFile("JPEG ends early.")
            val len = src.u16be(pos + 2)
            if (len < 2 || pos + 2 + len > src.size) throw BadFile("JPEG is damaged.")
            if (m == 0xDA) {
                if (headerOnly) return Image(start, pieces, -1)
                val next = nextMarker(src, pos + 2 + len)
                pieces.add(Piece(m, pos, next - pos, scan = true))
                pos = next
            } else {
                pieces.add(Piece(m, pos, 2L + len))
                pos += 2 + len
            }
        }
    }

    /** Position of the next real block mark at or after [from], skipping over picture data. */
    private fun nextMarker(src: Src, from: Long): Long {
        val buf = ByteArray(CHUNK)
        var pos = from
        var carry = false
        while (pos < src.size) {
            val n = minOf(CHUNK.toLong(), src.size - pos).toInt()
            src.read(pos, buf, 0, n)
            var i = 0
            if (carry) {
                val x = buf[0].toInt() and 0xFF
                if (x != 0x00 && x != 0xFF && x !in 0xD0..0xD7) return pos - 1
                carry = false
                if (x != 0xFF) i = 1
            }
            while (i < n) {
                if (buf[i] != 0xFF.toByte()) {
                    i++
                    continue
                }
                if (i + 1 >= n) {
                    carry = true
                    break
                }
                val x = buf[i + 1].toInt() and 0xFF
                if (x == 0xFF) {
                    i++
                    continue
                }
                if (x == 0x00 || x in 0xD0..0xD7) {
                    i += 2
                    continue
                }
                return pos + i
            }
            pos += n
        }
        throw BadFile("JPEG picture data never ends.")
    }

    private fun payload(src: Src, p: Piece): ByteArray = src.bytes(p.start + 4, (p.len - 4).toInt())

    fun kindOf(src: Src, p: Piece): Kind {
        val m = p.marker
        if (m == 0xFE) return Kind.COMMENT
        if (m !in 0xE0..0xEF) return Kind.PICTURE
        val head = src.bytesUpTo(p.start + 4, minOf(40L, p.len - 4).toInt())
        return when (m) {
            0xE0 -> when {
                Bin.startsWith(head, 0, "JFIF\u0000") -> Kind.JFIF
                Bin.startsWith(head, 0, "JFXX\u0000") -> Kind.JFXX
                else -> Kind.APP_OTHER
            }
            0xE1 -> when {
                Bin.startsWith(head, 0, "Exif\u0000") -> Kind.EXIF
                Bin.startsWith(head, 0, XMP_ID) -> Kind.XMP
                Bin.startsWith(head, 0, XMP_EXT_ID) -> Kind.XMP_EXT
                else -> Kind.APP_OTHER
            }
            0xE2 -> when {
                Bin.startsWith(head, 0, "ICC_PROFILE\u0000") -> Kind.ICC
                Bin.startsWith(head, 0, "MPF\u0000") -> Kind.MPF
                Bin.startsWith(head, 0, ISO_ID) -> Kind.ISO_GAIN
                else -> Kind.APP_OTHER
            }
            0xED -> Kind.IPTC
            0xEE -> if (Bin.startsWith(head, 0, "Adobe")) Kind.ADOBE else Kind.APP_OTHER
            else -> Kind.APP_OTHER
        }
    }

    private val PLAIN_XMP = setOf(
        "adobe:ns:meta/",
        "http://www.w3.org/1999/02/22-rdf-syntax-ns#",
        "http://ns.adobe.com/hdr-gain-map/1.0/",
        "http://ns.google.com/photos/1.0/container/",
        "http://ns.google.com/photos/1.0/container/item/",
        "http://ns.google.com/photos/1.0/camera/",
    )
    /** The names each of those may use, with nothing free-form among them. */
    private val PLAIN_NAMES = mapOf(
        "adobe:ns:meta/" to setOf("xmpmeta", "xmptk"),
        "http://www.w3.org/1999/02/22-rdf-syntax-ns#" to setOf("RDF", "Description", "Seq", "li", "about", "parseType"),
        "http://ns.adobe.com/hdr-gain-map/1.0/" to setOf(
            "Version", "BaseRenditionIsHDR", "GainMapMin", "GainMapMax", "Gamma", "OffsetSDR", "OffsetHDR", "HDRCapacityMin", "HDRCapacityMax",
        ),
        "http://ns.google.com/photos/1.0/container/" to setOf("Directory", "Item"),
        "http://ns.google.com/photos/1.0/container/item/" to setOf("Semantic", "Mime", "Length", "Padding"),
        "http://ns.google.com/photos/1.0/camera/" to setOf(
            "MotionPhoto", "MotionPhotoVersion", "MotionPhotoPresentationTimestampUs",
            "MicroVideo", "MicroVideoVersion", "MicroVideoOffset", "MicroVideoPresentationTimestampUs",
        ),
    )
    private const val NUM = "[-+]?\\d{1,11}(?:\\.\\d{1,12})?(?:[eE][-+]?\\d{1,3})?"
    /** Numbers too short to be a date, yes and no, the kinds of picture and the fixed words for them. */
    private val PLAIN_VALUE = Regex(
        "\\s*(?:|$NUM|[Tt]rue|[Ff]alse|Resource|Primary|GainMap|MotionPhoto|(?:image|video)/[a-z0-9.+-]{2,12}|Adobe XMP Core [\\w .:/,-]{1,60})\\s*",
    )
    private val PACKET = Regex("<\\?xpacket\\s+(?:begin=[\"']\\uFEFF?[\"']\\s+id=[\"']W5M0MpCehiHzreSzNTczkc9d[\"']|end=[\"'][rw][\"'])\\s*\\?>")
    private val TAG = Regex("<(/?)([A-Za-z_][\\w.-]*):([\\w.-]+)((?:\\s+[\\w.:-]+\\s*=\\s*(?:\"[^\"<]*\"|'[^'<]*'))*)\\s*(/?)>")
    private val ATTR = Regex("([\\w.-]+):([\\w.-]+)\\s*=\\s*(?:\"([^\"<]*)\"|'([^'<]*)')")
    private val XMLNS = Regex("xmlns:[A-Za-z0-9_.-]+\\s*=\\s*[\"']([^\"']*)[\"']")

    /**
     * True when an XMP block holds nothing but the notes a viewer needs to find
     * the HDR layer or the motion clip: no dates, names, places or software.
     */
    fun xmpIsPlain(xmp: ByteArray): Boolean {
        val s = String(xmp, Charsets.UTF_8).removePrefix(XMP_ID).trimEnd('\u0000').replace(PACKET, "")
        if (s.isBlank()) return true
        // Every word of it has to be one that is known: a comment, a stray line of text or an unknown name could say anything.
        val names = HashMap<String, String>()
        for (m in XMLNS.findAll(s)) {
            val prefix = m.value.substringAfter("xmlns:").takeWhile { it != '=' && !it.isWhitespace() }
            val uri = m.groupValues[1]
            if (uri !in PLAIN_XMP || (names[prefix] ?: uri) != uri) return false
            names[prefix] = uri
        }
        if (names.isEmpty()) return false
        fun known(prefix: String, name: String) = names[prefix]?.let { PLAIN_NAMES[it]?.contains(name) } == true
        var pos = 0
        for (t in TAG.findAll(s)) {
            if (!PLAIN_VALUE.matches(s.substring(pos, t.range.first))) return false
            pos = t.range.last + 1
            if (!known(t.groupValues[2], t.groupValues[3])) return false
            var at = 0
            val attrs = t.groupValues[4]
            for (a in ATTR.findAll(attrs)) {
                if (attrs.substring(at, a.range.first).isNotBlank()) return false
                at = a.range.last + 1
                if (a.groupValues[1] == "xmlns") continue
                if (!known(a.groupValues[1], a.groupValues[2]) || !PLAIN_VALUE.matches(a.groupValues[3] + a.groupValues[4])) return false
            }
            if (attrs.substring(at).isNotBlank()) return false
        }
        return s.substring(pos).isBlank()
    }

    /**
     * Just the notes that lead a viewer to the HDR layer and the motion clip, written out afresh from a block that holds
     * other things as well. Null when it has none of them.
     */
    private fun plainXmp(xmp: ByteArray): ByteArray? {
        val s = String(xmp, Charsets.UTF_8)
        val cam = StringBuilder()
        for (n in PLAIN_NAMES.getValue("http://ns.google.com/photos/1.0/camera/")) {
            Regex("[\\w.-]+:$n\\s*(?:=\\s*[\"']|>)\\s*(-?\\d{1,11})\\s*[\"'<]").find(s)?.let { cam.append(" GCamera:$n=\"${it.groupValues[1]}\"") }
        }
        val items = Regex("<[\\w.-]+:Item\\s([^<>]*?)/?>").findAll(s).map { m ->
            fun of(n: String, v: String) = Regex("[\\w.-]+:$n\\s*=\\s*[\"']($v)[\"']").find(m.groupValues[1])?.groupValues?.get(1)
            val kind = of("Semantic", "Primary|GainMap|MotionPhoto") ?: return@map null
            val mime = of("Mime", "(?:image|video)/[a-z0-9.+-]{2,12}") ?: return@map null
            "<rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Semantic=\"$kind\" Item:Mime=\"$mime\"" +
                (of("Length", "\\d{1,11}")?.let { " Item:Length=\"$it\"" } ?: "") + (of("Padding", "\\d{1,11}")?.let { " Item:Padding=\"$it\"" } ?: "") + "/></rdf:li>"
        }.toList()
        // One it does not know in the middle of the list would make the rest point to the wrong place, so then the list is left out.
        val list = if (items.isEmpty() || items.any { it == null }) "" else "<Container:Directory><rdf:Seq>" + items.joinToString("") + "</rdf:Seq></Container:Directory>"
        if (cam.isEmpty() && list.isEmpty()) return null
        val gain = if (s.contains("hdrgm:Version")) " xmlns:hdrgm=\"http://ns.adobe.com/hdr-gain-map/1.0/\" hdrgm:Version=\"1.0\"" else ""
        return (XMP_ID + "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">" +
            "<rdf:Description xmlns:GCamera=\"http://ns.google.com/photos/1.0/camera/\" xmlns:Container=\"http://ns.google.com/photos/1.0/container/\" " +
            "xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\"$gain$cam>" + list + "</rdf:Description></rdf:RDF></x:xmpmeta>").toByteArray(Charsets.UTF_8)
    }

    /** True when a JFIF block has a little copy of the picture in it, or anything else past its own few lines. */
    private fun jfifHasMore(b: ByteArray): Boolean = b.size >= 14 && (b[12] != 0.toByte() && b[13] != 0.toByte() || !Bin.isAllZero(b, 14, b.size))

    /** The JFIF block as it may stay: whole when the little copy is allowed and is all there is, else just its own few lines. */
    private fun jfif(src: Src, pc: Piece, p: Policy): ByteArray? {
        val b = payload(src, pc)
        if (b.size < 14) return null
        val picture = 3 * (b[12].toInt() and 0xFF) * (b[13].toInt() and 0xFF)
        if (p.thumbnail && b.size >= 14 + picture) return segment(0xE0, b.copyOf(14 + picture))
        return segment(0xE0, b.copyOf(14).also { it[12] = 0; it[13] = 0 })
    }

    private fun xmpHasGain(xmp: ByteArray): Boolean = Bin.indexOf(xmp, "hdrgm:") >= 0

    // ------------------------------------------------------ what follows a picture

    sealed interface Extra
    class Embedded(val image: Image, val gainMap: Boolean, val clean: Boolean) : Extra
    class Blob(val start: Long, val end: Long, val motion: Boolean, val samsung: Boolean) : Extra

    /** Everything in the file after the main picture ends at [from]. */
    fun extras(src: Src, from: Long): List<Extra> {
        val out = ArrayList<Extra>()
        var pos = from
        // Where the last picture ended. What follows may begin with zero bytes
        // that belong to it (Samsung's bundle does), so it is judged from here.
        var floor = from
        while (pos < src.size) {
            // Empty padding between pictures holds nothing and is stepped over.
            val run = src.bytesUpTo(pos, 4096)
            var zeros = 0
            while (zeros < run.size && run[zeros] == 0.toByte()) zeros++
            if (zeros > 0) {
                pos += zeros
                continue
            }
            val embedded = if (pos + 4 <= src.size && src.u8(pos) == 0xFF && src.u8(pos + 1) == 0xD8) {
                try {
                    parse(src, pos)
                } catch (e: BadFile) {
                    null
                }
            } else null
            if (embedded == null) {
                out.add(blob(src, floor, pos))
                return out
            }
            var gain = false
            var clean = true
            for (p in embedded.pieces) {
                when (kindOf(src, p)) {
                    Kind.ISO_GAIN -> gain = true
                    Kind.XMP -> {
                        val x = payload(src, p)
                        if (xmpHasGain(x)) gain = true
                        if (!xmpIsPlain(x)) clean = false
                    }
                    Kind.JFIF -> if (jfifHasMore(payload(src, p))) clean = false
                    Kind.PICTURE, Kind.ICC, Kind.ADOBE -> {}
                    else -> if (!Bin.isAllZero(payload(src, p))) clean = false
                }
            }
            out.add(Embedded(embedded, gain, clean))
            pos = embedded.end
            floor = pos
        }
        return out
    }

    /** The data from [floor] to the end of the file; [firstByte] is where it stops being zeros. */
    private fun blob(src: Src, floor: Long, firstByte: Long): Blob {
        val found = Tail.look(src, floor)
        return Blob(floor, src.size, found.any { it.cat == Cat.MOTION }, found.any { it.cat == Cat.SAMSUNG })
    }

    // ---------------------------------------------------------------- looking

    /**
     * What is in the file. With a [policy], the slow walk through the picture
     * data is skipped when the header alone already holds something not allowed.
     */
    fun inspect(src: Src, policy: Policy?): Report {
        val findings = ArrayList<Finding>()
        var cats = 0
        fun add(cat: Int, detail: String) {
            if (findings.none { it.cat == cat && it.detail == detail }) findings.add(Finding(cat, detail))
            cats = cats or cat
        }

        fun judge(p: Piece) {
            when (kindOf(src, p)) {
                Kind.EXIF -> {
                    val body = payload(src, p)
                    val ex = if (body.size > 6) ExifData.parse(body, 6) else null
                    if (ex == null) add(Cat.OTHER, "An EXIF block that cannot be read")
                    else if (ex.cats() == 0) add(Cat.OTHER, "An empty EXIF block")
                    else for (f in ex.findings()) add(f.cat, f.detail)
                }
                Kind.XMP -> {
                    val x = payload(src, p)
                    if (!xmpIsPlain(x)) add(Cat.OTHER, "XMP data (can hold dates, software, edits)")
                    else if (xmpHasGain(x)) add(Cat.COLOUR, "HDR brightness layer")
                }
                Kind.XMP_EXT -> add(Cat.OTHER, "Extended XMP data")
                Kind.JFXX -> add(Cat.THUMBNAIL, "Preview block")
                Kind.ICC -> add(Cat.COLOUR, "Colour profile")
                Kind.ISO_GAIN -> add(Cat.COLOUR, "HDR brightness layer")
                Kind.IPTC -> add(Cat.OTHER, "Caption and keyword block (IPTC)")
                Kind.COMMENT -> add(Cat.OTHER, "A comment")
                Kind.APP_OTHER -> add(Cat.OTHER, "Another app's data block")
                Kind.JFIF -> if (jfifHasMore(payload(src, p))) add(Cat.THUMBNAIL, "Preview inside the JFIF block")
                Kind.MPF, Kind.ADOBE, Kind.PICTURE -> {}
            }
        }

        val head = parse(src, 0, headerOnly = true)
        for (p in head.pieces) judge(p)
        if (head.end < 0 && policy != null && !policy.permits(cats)) {
            // Stopping here, but the Motion photos album still wants to know, and the two places that say so are quick to look at.
            val says = head.pieces.any { p ->
                kindOf(src, p) == Kind.XMP && String(payload(src, p), Charsets.UTF_8).let { MOTION_NOTE.containsMatchIn(it) }
            }
            if (says || Sef.blockNames(src, 0).any { it.startsWith("MotionPhoto") }) add(Cat.MOTION, "A short video clip after the picture")
            return Report(true, cats, findings, complete = false)
        }

        val img = if (head.end >= 0) head else parse(src, 0)
        for (p in img.pieces.drop(head.pieces.size)) if (!p.scan) judge(p)
        for (x in extras(src, img.end)) {
            when (x) {
                is Embedded -> {
                    if (x.gainMap) add(Cat.COLOUR, "HDR brightness layer") else add(Cat.SAMSUNG, "An extra picture after the main one")
                    if (!x.clean) add(Cat.OTHER, "Information inside an extra picture")
                }
                is Blob -> for (f in Tail.look(src, x.start)) add(f.cat, f.detail)
            }
        }
        return Report(true, cats, findings)
    }

    private val MOTION_NOTE = Regex("[\\w.-]+:(?:MotionPhoto|MicroVideo)\\s*(?:=\\s*[\"']|>)\\s*1")

    // --------------------------------------------------------------- cleaning

    /** The file with everything [p] does not allow taken out. The picture data is copied untouched. */
    fun clean(data: ByteArray, p: Policy): ByteArray {
        val src = ArraySrc(data)
        val img = parse(src, 0)
        val extras = extras(src, img.end)
        val hasMotion = extras.any { it is Blob && it.motion }
        val keepTail = extras.isNotEmpty() && (p.samsung || (p.motion && hasMotion))
        return if (keepTail) cleanKeepingTail(data, src, img, extras, p) else cleanPlain(data, src, img, extras, p)
    }

    private fun exifSegment(src: Src, img: Image, p: Policy): ByteArray? {
        val piece = img.pieces.firstOrNull { !it.scan && kindOf(src, it) == Kind.EXIF } ?: return null
        val body = payload(src, piece)
        if (body.size <= 6) return null
        val ex = ExifData.parse(body, 6) ?: return null
        var tiff = ex.rebuild(p) ?: return null
        if (tiff.size + 8 > 0xFFFF) tiff = ex.rebuild(p.copy(thumbnail = false)) ?: return null
        if (tiff.size + 8 > 0xFFFF) return null
        return segment(0xE1, ExifData.withHeader(tiff))
    }

    private fun segment(marker: Int, body: ByteArray): ByteArray {
        val out = ByteArray(body.size + 4)
        out[0] = 0xFF.toByte()
        out[1] = marker.toByte()
        Bin.put16be(out, 2, body.size + 2)
        System.arraycopy(body, 0, out, 4, body.size)
        return out
    }

    /** The usual case: nothing after the picture is kept except, if allowed, the HDR layer. */
    private fun cleanPlain(data: ByteArray, src: Src, img: Image, extras: List<Extra>, p: Policy): ByteArray {
        val gain = if (p.colour) extras.filterIsInstance<Embedded>().firstOrNull { it.gainMap } else null
        val gainBytes = gain?.let { cleanGainMap(data, src, it.image) }

        val out = ByteArrayOutputStream(data.size)
        out.write(0xFF); out.write(0xD8)
        val rest = ArrayList<Piece>()
        for (pc in img.pieces) {
            if (pc.scan) {
                rest.add(pc)
                continue
            }
            when (kindOf(src, pc)) {
                Kind.JFIF -> jfif(src, pc, p)?.let { out.write(it) }
                Kind.JFXX -> if (p.thumbnail) out.write(data, pc.start.toInt(), pc.len.toInt())
                Kind.ICC -> if (p.colour) rest.add(pc)
                Kind.ISO_GAIN -> if (gainBytes != null) rest.add(pc)
                Kind.ADOBE, Kind.PICTURE -> rest.add(pc)
                Kind.EXIF, Kind.XMP, Kind.XMP_EXT, Kind.MPF, Kind.IPTC, Kind.COMMENT, Kind.APP_OTHER -> {}
            }
        }
        exifSegment(src, img, p)?.let { out.write(it) }

        var mpfBase = -1
        if (gainBytes != null) {
            out.write(segment(0xE1, (XMP_ID + gainXmp(gainBytes.size)).toByteArray(Charsets.UTF_8)))
            mpfBase = out.size() + 8
            out.write(freshMpf())
        }
        for (pc in rest) out.write(data, pc.start.toInt(), pc.len.toInt())
        out.write(0xFF); out.write(0xD9)
        val primaryLen = out.size()
        if (gainBytes != null) out.write(gainBytes)

        val result = out.toByteArray()
        if (gainBytes != null) {
            // Fill in where the HDR layer sits, now that the sizes are known.
            val e = mpfBase + 50
            Bin.put32be(result, e + 4, primaryLen.toLong())
            Bin.put32be(result, e + 16 + 4, gainBytes.size.toLong())
            Bin.put32be(result, e + 16 + 8, (primaryLen - mpfBase).toLong())
        }
        return result
    }

    /** The HDR layer is a small picture of its own. Only what a viewer needs to use it is kept. */
    private fun cleanGainMap(data: ByteArray, src: Src, g: Image): ByteArray {
        val out = ByteArrayOutputStream((g.end - g.start).toInt())
        out.write(0xFF); out.write(0xD8)
        for (pc in g.pieces) {
            if (!pc.scan && kindOf(src, pc) == Kind.JFIF) { jfif(src, pc, Policy())?.let { out.write(it) }; continue }
            if (keptInGain(src, pc)) out.write(data, pc.start.toInt(), pc.len.toInt())
        }
        out.write(0xFF); out.write(0xD9)
        return out.toByteArray()
    }

    private fun keptInGain(src: Src, pc: Piece): Boolean = pc.scan || when (kindOf(src, pc)) {
        Kind.JFIF, Kind.ICC, Kind.ISO_GAIN, Kind.ADOBE, Kind.PICTURE -> true
        Kind.XMP -> payload(src, pc).let { xmpHasGain(it) && xmpIsPlain(it) }
        else -> false
    }

    /** What has to go from the pictures and data after the main one, wiped where it sits so that nothing after it moves. */
    private fun tailPatches(src: Src, extras: List<Extra>, p: Policy): List<Patch> {
        val out = ArrayList<Patch>()
        for (x in extras) when (x) {
            is Embedded -> when {
                if (x.gainMap) !p.colour else !p.samsung -> out.add(Patch.zeros(x.image.start, x.image.end - x.image.start))
                !x.clean && x.gainMap -> for (pc in x.image.pieces) {
                    if (!keptInGain(src, pc)) out.add(Patch.zeros(pc.start + 4, pc.len - 4))
                    else if (!pc.scan && kindOf(src, pc) == Kind.JFIF && pc.len >= 18 && jfifHasMore(payload(src, pc))) out.add(Patch.zeros(pc.start + 16, pc.len - 16))
                }
            }
            is Blob -> out.addAll(Tail.wipe(src, x.start, p))
        }
        return out
    }

    /** The note that tells a viewer an HDR layer of [gainLen] bytes follows the picture. */
    private fun gainXmp(gainLen: Int): String =
        "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">" +
            "<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">" +
            "<rdf:Description xmlns:Container=\"http://ns.google.com/photos/1.0/container/\" " +
            "xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\" " +
            "xmlns:hdrgm=\"http://ns.adobe.com/hdr-gain-map/1.0/\" hdrgm:Version=\"1.0\">" +
            "<Container:Directory><rdf:Seq>" +
            "<rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Semantic=\"Primary\" Item:Mime=\"image/jpeg\"/></rdf:li>" +
            "<rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Semantic=\"GainMap\" Item:Mime=\"image/jpeg\" " +
            "Item:Length=\"$gainLen\"/></rdf:li>" +
            "</rdf:Seq></Container:Directory></rdf:Description></rdf:RDF></x:xmpmeta>"

    /** A two-picture index (main picture, HDR layer) with the sizes left blank. */
    private fun freshMpf(): ByteArray {
        val b = ByteArray(86)
        "MPF\u0000".forEachIndexed { i, c -> b[i] = c.code.toByte() }
        val t = 4
        b[t] = 'M'.code.toByte(); b[t + 1] = 'M'.code.toByte()
        Bin.put16be(b, t + 2, 42)
        Bin.put32be(b, t + 4, 8)
        Bin.put16be(b, t + 8, 3)
        var e = t + 10
        // Version
        Bin.put16be(b, e, 0xB000); Bin.put16be(b, e + 2, 7); Bin.put32be(b, e + 4, 4)
        "0100".forEachIndexed { i, c -> b[e + 8 + i] = c.code.toByte() }
        e += 12
        // Number of pictures
        Bin.put16be(b, e, 0xB001); Bin.put16be(b, e + 2, 4); Bin.put32be(b, e + 4, 1); Bin.put32be(b, e + 8, 2)
        e += 12
        // The list of pictures
        Bin.put16be(b, e, 0xB002); Bin.put16be(b, e + 2, 7); Bin.put32be(b, e + 4, 32); Bin.put32be(b, e + 8, 50)
        e += 12
        Bin.put32be(b, e, 0)
        // First entry: the main picture.
        Bin.put32be(b, t + 50, 0x00030000)
        return segment(0xE2, b)
    }

    /**
     * Used when the motion clip or Samsung's extras are allowed to stay: what follows
     * the picture keeps its place and size, with only the parts that are not allowed wiped.
     */
    private fun cleanKeepingTail(data: ByteArray, src: Src, img: Image, extras: List<Extra>, p: Policy): ByteArray {
        val out = ByteArrayOutputStream(data.size)
        out.write(0xFF); out.write(0xD8)
        val rest = ArrayList<Piece>()
        var xmpKept = false
        var xmpFresh: ByteArray? = null
        for (pc in img.pieces) {
            if (pc.scan) {
                rest.add(pc)
                continue
            }
            when (kindOf(src, pc)) {
                Kind.JFIF -> jfif(src, pc, p)?.let { out.write(it) }
                Kind.JFXX -> if (p.thumbnail) out.write(data, pc.start.toInt(), pc.len.toInt())
                Kind.ICC -> if (p.colour) rest.add(pc)
                Kind.XMP -> if (!xmpKept) {
                    val x = payload(src, pc)
                    if (xmpIsPlain(x)) {
                        rest.add(pc)
                        xmpKept = true
                    } else plainXmp(x)?.let { xmpFresh = segment(0xE1, it); xmpKept = true }
                }
                Kind.MPF, Kind.ISO_GAIN, Kind.ADOBE, Kind.PICTURE -> rest.add(pc)
                Kind.EXIF, Kind.XMP_EXT, Kind.IPTC, Kind.COMMENT, Kind.APP_OTHER -> {}
            }
        }
        exifSegment(src, img, p)?.let { out.write(it) }

        xmpFresh?.let { out.write(it) }
        var mpfOldBase = -1L
        var mpfNewBase = -1
        for (pc in rest) {
            if (!pc.scan && kindOf(src, pc) == Kind.MPF && mpfOldBase < 0) {
                mpfOldBase = pc.start + 8
                mpfNewBase = out.size() + 8
            }
            out.write(data, pc.start.toInt(), pc.len.toInt())
        }
        out.write(0xFF); out.write(0xD9)
        val newEnd = out.size()
        val tail = Edits(tailPatches(src, extras, p), -1).applyTo(data)
        out.write(tail, img.end.toInt(), (data.size - img.end).toInt())
        val result = out.toByteArray()
        if (mpfOldBase >= 0) patchMpf(result, mpfNewBase, mpfOldBase, img.end, newEnd)
        return result
    }

    /** Corrects the picture index after the blocks before the pictures changed size. */
    private fun patchMpf(b: ByteArray, base: Int, oldBase: Long, oldEnd: Long, newEnd: Int) {
        try {
            if (base + 8 > b.size) return
            val little = when {
                b[base] == 'I'.code.toByte() -> true
                b[base] == 'M'.code.toByte() -> false
                else -> return
            }
            val ifd = base + Bin.u32(b, base + 4, little).toInt()
            val n = Bin.u16(b, ifd, little)
            for (i in 0 until n) {
                val e = ifd + 2 + 12 * i
                if (Bin.u16(b, e, little) != 0xB002) continue
                val count = Bin.u32(b, e + 4, little).toInt() / 16
                val at = base + Bin.u32(b, e + 8, little).toInt()
                for (k in 0 until count) {
                    val row = at + 16 * k
                    if (row + 16 > b.size) return
                    val off = Bin.u32(b, row + 8, little)
                    if (off == 0L) {
                        if (k == 0) Bin.put32(b, row + 4, newEnd.toLong(), little)
                        continue
                    }
                    val oldAbs = oldBase + off
                    val newAbs = oldAbs - (oldEnd - newEnd)
                    Bin.put32(b, row + 8, newAbs - base, little)
                }
            }
        } catch (_: Exception) {
        }
    }
}

/** Samsung's own bundle of data blocks at the very end of a photo (it ends with "SEFT"). */
object Sef {
    /** One block: its name, and where it and the data after its name sit. [dataStart] is -1 when it could not be followed. */
    class Block(val name: String, val start: Long, val dataStart: Long, val end: Long)

    /** [start] is where the list of blocks begins. The blocks themselves come before it. */
    class Bundle(val start: Long, val blocks: List<Block>)

    private val LOST = Block("?", -1, -1, -1)

    /** The names of the blocks in the bundle, or nothing when there is no bundle. */
    fun blockNames(src: Src, notBefore: Long): List<String> = read(src, notBefore)?.blocks?.map { it.name } ?: emptyList()

    fun read(src: Src, notBefore: Long): Bundle? {
        val n = src.size
        var dir = -1L
        try {
            if (n - notBefore < 24 || src.ascii(n - 4, 4) != "SEFT") return null
            val dirLen = Bin.u32le(src.bytes(n - 8, 4), 0)
            dir = n - 8 - dirLen
            if (dir < notBefore || src.ascii(dir, 4) != "SEFH") return null
            val count = Bin.u32le(src.bytes(dir + 8, 4), 0)
            if (count > 200) return Bundle(dir, listOf(LOST))
            val out = ArrayList<Block>()
            for (i in 0 until count.toInt()) {
                val e = src.bytes(dir + 12 + 12L * i, 12)
                val at = dir - Bin.u32le(e, 4)
                val size = Bin.u32le(e, 8)
                if (at < notBefore || at + 8 > dir) {
                    out.add(LOST)
                    continue
                }
                val nameLen = Bin.u32le(src.bytes(at + 4, 4), 0)
                if (nameLen !in 1..64 || at + 8 + nameLen > dir) {
                    out.add(LOST)
                    continue
                }
                val name = src.ascii(at + 8, nameLen.toInt())
                out.add(if (size < 8 + nameLen || at + size > dir) Block(name, -1, -1, -1) else Block(name, at, at + 8 + nameLen, at + size))
            }
            return Bundle(dir, out.ifEmpty { listOf(LOST) })
        } catch (e: Exception) {
            return if (dir < 0) null else Bundle(dir, listOf(LOST))
        }
    }
}
