// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

/** Part of a file, looked at as if it were a file of its own. */
class SliceSrc(private val src: Src, private val from: Long, to: Long) : Src() {
    override val size: Long = to - from
    override fun read(pos: Long, dst: ByteArray, off: Int, len: Int) {
        if (pos < 0 || pos + len > size) throw BadFile("File is cut short.")
        src.read(from + pos, dst, off, len)
    }
}

/**
 * What a phone adds after a picture: a motion clip, Samsung's bundle of small
 * data blocks, or both. Each part is judged by itself, so letting the clip stay
 * never lets the bundle's date stamp stay with it. What has to go is wiped where
 * it sits: nothing moves, so a viewer still finds the clip where it expects to.
 */
object Tail {
    private class Range(val from: Long, val to: Long)

    /** Where a clip starts and ends between [from] and [to], or null when there is none. */
    private fun clip(src: Src, from: Long, to: Long, firstByte: Long): Range? {
        fun ends(start: Long): Range {
            val l = Boxes.list(src, start, to)
            return Range(start, if (l.junkFrom >= 0) l.junkFrom else to)
        }
        // A box begins with its size, whose first bytes are usually zeros: they are part of the clip, not padding before it.
        for (back in 0..3) {
            val s = firstByte - back
            if (s < from || s + 8 > to) continue
            if (src.ascii(s + 4, 4) == "ftyp" && src.u32be(s).let { it >= 8 && it <= to - s }) return ends(s)
        }
        // Further in, behind something else: only believed when a whole video follows.
        var pos = from
        while (pos + 8 <= to) {
            val b = src.bytes(pos, minOf(1L shl 16, to - pos).toInt())
            var i = Bin.indexOf(b, "ftyp")
            while (i >= 0) {
                val s = pos + i - 4
                if (s >= from) {
                    val l = Boxes.list(src, s, to)
                    if (l.boxes.size > 1 && l.boxes.any { it.type == "moov" }) return Range(s, if (l.junkFrom >= 0) l.junkFrom else to)
                }
                i = Bin.indexOf(b, "ftyp", i + 1)
            }
            if (pos + b.size >= to) break
            pos += b.size - 7
        }
        return null
    }

    private class Parts(val clip: Range?, val motion: List<Range>, val samsung: List<Range>, val odd: Boolean, val rest: List<Range>, val bundle: Boolean)

    private fun parts(src: Src, from: Long): Parts {
        val to = src.size
        var first = from
        while (first < to) {
            val b = src.bytes(first, minOf(4096L, to - first).toInt())
            val i = b.indexOfFirst { it != 0.toByte() }
            if (i >= 0) { first += i; break }
            first += b.size
        }
        val bundle = Sef.read(src, from)
        val used = ArrayList<Range>()
        val motion = ArrayList<Range>()
        val samsung = ArrayList<Range>()
        var odd = false
        val loose = if (bundle == null) to else bundle.start
        if (bundle != null) {
            used.add(Range(bundle.start, to))
            for (b in bundle.blocks) {
                if (b.dataStart < 0) { odd = true; continue }
                used.add(Range(b.start, b.end))
                (if (b.name.startsWith("MotionPhoto")) motion else samsung).add(Range(b.dataStart, b.end))
            }
        }
        val firstBlock = bundle?.blocks?.filter { it.dataStart >= 0 }?.minOfOrNull { it.start } ?: loose
        val clip = if (first < firstBlock) clip(src, from, firstBlock, first) else null
        clip?.let { used.add(it) }
        // Whatever no part accounts for.
        val rest = ArrayList<Range>()
        var pos = from
        for (u in used.sortedBy { it.from }) {
            if (u.from > pos) rest.add(Range(pos, u.from))
            pos = maxOf(pos, u.to)
        }
        if (pos < to) rest.add(Range(pos, to))
        return Parts(clip, motion, samsung, odd, rest, bundle != null)
    }

    private fun Range.empty(src: Src) = Boxes.allZero(src, from, to)

    /** The clip's own details (when and where it was filmed). Null when it is not a video this can read. */
    private fun videos(src: Src, p: Parts): List<Pair<Range, SliceSrc>> {
        val out = ArrayList<Range>()
        p.clip?.let { out.add(it) }
        for (m in p.motion) if (m.to - m.from > 16 && src.ascii(m.from + 4, 4) == "ftyp") out.add(m)
        return out.map { it to SliceSrc(src, it.from, it.to) }
    }

    /** What is in the part of the file from [from] on. */
    fun look(src: Src, from: Long): List<Finding> {
        if (from >= src.size) return emptyList()
        val p = parts(src, from)
        val out = ArrayList<Finding>()
        if (p.clip != null || p.motion.any { !it.empty(src) }) out.add(Finding(Cat.MOTION, "A short video clip after the picture"))
        if (p.odd || p.samsung.any { !it.empty(src) }) out.add(Finding(Cat.SAMSUNG, "Samsung's own data after the picture"))
        if (p.rest.any { !it.empty(src) }) out.add(if (p.bundle) Finding(Cat.SAMSUNG, "Samsung's own data after the picture") else Finding(Cat.OTHER, "Unknown data after the picture"))
        for ((_, v) in videos(src, p)) out.addAll(inClip(v))
        return out.distinctBy { it.cat to it.detail }
    }

    /** What a clip says about itself. Its helper tracks (frame timings) are part of how it plays and are not counted. */
    fun inClip(v: Src): List<Finding> = try {
        Mp4.inspect(v).findings.filter { !it.detail.startsWith("An extra data track") }.map { Finding(it.cat, it.detail + ", in the clip") }
    } catch (_: Exception) {
        emptyList()
    }

    fun cleanClip(v: Src, at: Long, p: Policy): List<Patch> = try {
        Mp4.plan(v, p).patches.map { it.movedBy(at) }
    } catch (_: Exception) {
        emptyList()
    }

    /** The changes that wipe everything from [from] on that [p] does not allow, moving nothing. */
    fun wipe(src: Src, from: Long, p: Policy): List<Patch> {
        if (from >= src.size) return emptyList()
        val parts = parts(src, from)
        val out = ArrayList<Patch>()
        fun gone(r: Range) { if (r.to > r.from && !r.empty(src)) out.add(Patch.zeros(r.from, r.to - r.from)) }
        if (!p.motion) { parts.clip?.let { gone(it) }; parts.motion.forEach { gone(it) } }
        else for ((r, v) in videos(src, parts)) out.addAll(cleanClip(v, r.from, p))
        if (!p.samsung) {
            // A bundle whose list does not add up cannot be sorted into what may stay and what may not.
            if (parts.odd) throw BadFile("The camera's data after this picture could not be read, so it could not be cleaned.")
            parts.samsung.forEach { gone(it) }
        }
        if (!(p.samsung && parts.bundle)) parts.rest.forEach { gone(it) }
        return out
    }
}
