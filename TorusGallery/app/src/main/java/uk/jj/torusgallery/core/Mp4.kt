// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

/**
 * MP4 and MOV videos. The video and sound are never touched or moved: the
 * boxes that hold information are wiped where they sit, the clock times in
 * the headers are set to nothing, and anything tacked on after the last box
 * is cut off.
 *
 * Pure Kotlin, no Android, so it is unit tested.
 */
object Mp4 {
    private val TOP_KEEP = setOf("ftyp", "moov", "mdat", "moof", "mfra", "sidx", "ssix", "styp", "wide", "pdin")
    private val MOOV_KEEP = setOf("mvhd", "trak", "mvex", "iods")
    private val PICTURE_TRACKS = setOf("vide", "soun", "auxv", "pict")
    private const val LOCATION_BOX = "©xyz"

    fun isVideo(src: Src): Boolean = src.size >= 16 && src.ascii(4, 4).let { it == "ftyp" || it == "moov" || it == "mdat" || it == "wide" }

    fun inspect(src: Src): Report = analyse(src, null).first

    /** The changes that take out everything [p] does not allow. */
    fun plan(src: Src, p: Policy): Edits = analyse(src, p).second

    private fun analyse(src: Src, p: Policy?): Pair<Report, Edits> {
        val findings = ArrayList<Finding>()
        var cats = 0
        val patches = ArrayList<Patch>()
        fun add(cat: Int, detail: String) {
            if (findings.none { it.cat == cat && it.detail == detail }) findings.add(Finding(cat, detail))
            cats = cats or cat
        }

        fun wipe(b: Box, what: String) {
            add(Cat.OTHER, what)
            if (p != null) patches.addAll(Patch.blank(b))
        }

        fun unusedSpace(b: Box) {
            if (!Boxes.allZero(src, b.body, b.end)) {
                add(Cat.OTHER, "Left-over data in unused space")
                if (p != null) patches.add(Patch.zeros(b.body, b.bodyLen))
            }
        }

        /** The "made" and "changed" clock times at the start of a header box. */
        fun times(b: Box) {
            if (b.bodyLen < 12) return
            val version = src.u8(b.body)
            val len = if (version == 1) 16 else 8
            if (b.bodyLen < 4 + len) return
            if (!Bin.isAllZero(src.bytes(b.body + 4, len))) {
                add(Cat.DATE, "Date and time recorded")
                if (p != null && !p.date) patches.add(Patch.zeros(b.body + 4, len.toLong()))
            }
        }

        fun userData(udta: Box) {
            val kids = Boxes.list(src, udta.body, udta.end)
            var kept = false
            for (k in kids.boxes) {
                when {
                    k.type == LOCATION_BOX -> {
                        add(Cat.LOCATION, "Where it was recorded")
                        if (p != null) {
                            if (p.location) kept = true else patches.addAll(Patch.blank(k))
                        }
                    }
                    k.type == "free" || k.type == "skip" -> unusedSpace(k)
                    else -> wipe(k, "Maker's data (${printable(k.type)})")
                }
            }
            if (kids.junkFrom >= 0 && !Boxes.allZero(src, kids.junkFrom, udta.end)) {
                add(Cat.OTHER, "Maker's data")
                if (p != null) patches.add(Patch.zeros(kids.junkFrom, udta.end - kids.junkFrom))
            }
            // With nothing left inside, the whole box becomes empty space.
            if (p != null && !kept && kids.boxes.any { it.type != "free" && it.type != "skip" }) {
                patches.addAll(Patch.blank(udta))
            }
        }

        fun track(trak: Box) {
            for (k in Boxes.children(src, trak)) {
                when (k.type) {
                    "tkhd" -> times(k)
                    "udta" -> userData(k)
                    "meta", "uuid" -> wipe(k, "Information attached to a track")
                    "free", "skip" -> unusedSpace(k)
                    "mdia" -> for (m in Boxes.children(src, k)) {
                        when (m.type) {
                            "mdhd" -> times(m)
                            "hdlr" -> if (m.bodyLen >= 12) {
                                val kind = src.ascii(m.body + 8, 4)
                                if (kind !in PICTURE_TRACKS) {
                                    add(Cat.OTHER, "An extra data track (${printable(kind)}) that cannot be taken out")
                                }
                            }
                        }
                    }
                }
            }
        }

        val top = Boxes.list(src, 0, src.size)
        if (top.boxes.none { it.type == "moov" || it.type == "moof" }) throw BadFile("Not a video Torus Gallery can read.")
        for (b in top.boxes) {
            when (b.type) {
                "moov" -> for (k in Boxes.children(src, b)) {
                    when (k.type) {
                        "mvhd" -> times(k)
                        "trak" -> track(k)
                        "udta" -> userData(k)
                        "meta" -> {
                            if (k.bodyLen < 8L * 1024 * 1024 && Bin.indexOf(src.bytes(k.body, k.bodyLen.toInt()), "location") >= 0) {
                                add(Cat.LOCATION, "Where it was recorded")
                            }
                            wipe(k, "Make, model, date or other details")
                        }
                        "free", "skip" -> unusedSpace(k)
                        !in MOOV_KEEP -> wipe(k, "Another data block (${printable(k.type)})")
                    }
                }
                "free", "skip" -> unusedSpace(b)
                "prft" -> {
                    add(Cat.DATE, "Date and time recorded")
                    if (p != null) patches.addAll(Patch.blank(b))
                }
                !in TOP_KEEP -> wipe(b, "Another data block (${printable(b.type)})")
            }
        }

        var newLength = -1L
        if (top.junkFrom >= 0) {
            val names = Sef.blockNames(src, top.junkFrom)
            if (names.isNotEmpty()) add(Cat.SAMSUNG, "Samsung's own data after the video")
            else add(Cat.OTHER, "Unknown data after the video")
            if (p != null && !(p.samsung && names.isNotEmpty())) newLength = top.junkFrom
        }
        return Report(true, cats, findings) to Edits(patches, newLength)
    }

    private fun printable(type: String): String = type.map { if (it.code in 0x21..0x7E) it else '?' }.joinToString("")
}
