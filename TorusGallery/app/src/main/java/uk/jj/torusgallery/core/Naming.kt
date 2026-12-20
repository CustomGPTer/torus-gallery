// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** File-name rules. Pure Kotlin so it can be unit tested without a phone. */
object Naming {
    val PHOTO_EXT = setOf("jpg", "jpeg", "heic", "heif", "png", "webp", "gif", "dng", "avif", "bmp")
    val VIDEO_EXT = setOf("mp4", "mov", "3gp", "mkv", "webm", "m4v")
    val RAW_EXT = setOf("dng")

    fun ext(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    fun base(name: String): String = if (name.contains('.')) name.substringBeforeLast('.') else name

    fun isPhoto(name: String): Boolean = ext(name) in PHOTO_EXT
    fun isVideo(name: String): Boolean = ext(name) in VIDEO_EXT
    fun isRaw(name: String): Boolean = ext(name) in RAW_EXT
    fun isGif(name: String): Boolean = ext(name) == "gif"
    fun isJpegName(name: String): Boolean = ext(name).let { it == "jpg" || it == "jpeg" }

    /** True for a finished picture or video file the camera would save. */
    fun isMedia(name: String, includeVideo: Boolean = true): Boolean {
        if (name.isEmpty() || name.startsWith(".")) return false
        return isPhoto(name) || (includeVideo && isVideo(name))
    }

    /** "Photo_0003.jpg": the name a copy made by Share safe goes out under. */
    fun forSharing(seq: Int, ext: String): String =
        "Photo_" + String.format(Locale.ROOT, "%04d", seq) + (if (ext.isEmpty()) "" else ".$ext")

    /** "IMG_1234.jpg" -> "IMG_1234_safe.jpg": the name of a clean copy kept beside its original. */
    fun safeCopyName(name: String): String {
        val e = name.substringAfterLast('.', "")
        return if (e.isEmpty() || !name.contains('.')) name + "_safe" else base(name) + "_safe." + e
    }

    private val ILLEGAL = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
    private val SPACES = Regex("\\s+")

    /** Cleans what the user typed into a name that is safe as a folder on the phone. */
    fun sanitizeFolderName(raw: String): String {
        var s = raw.replace(ILLEGAL, " ")
        s = s.replace(SPACES, " ").trim()
        s = s.trimStart('.').trimEnd('.', ' ').trim()
        if (s.length > 60) s = s.substring(0, 60).trim()
        return s
    }

    /**
     * Cleans a new file name typed by the user. The ending (.jpg) always
     * stays what it was, so a photo can never be renamed into something the
     * phone no longer opens. Empty when nothing usable was typed.
     */
    fun sanitizeFileName(raw: String, oldName: String): String {
        var s = raw.replace(ILLEGAL, " ").replace(SPACES, " ").trim().trimStart('.')
        val oldExt = oldName.substringAfterLast('.', "")
        if (oldExt.isNotEmpty() && s.lowercase(Locale.ROOT).endsWith("." + oldExt.lowercase(Locale.ROOT))) {
            s = s.substring(0, s.length - oldExt.length - 1)
        }
        s = s.trimEnd('.', ' ')
        if (s.length > 120) s = s.substring(0, 120).trim()
        if (s.isEmpty()) return ""
        return if (oldExt.isEmpty()) s else "$s.$oldExt"
    }

    /** The part of a filed photo's name that comes from the album. */
    fun filePrefix(folderLeaf: String): String {
        val sb = StringBuilder()
        for (c in folderLeaf.trim()) {
            when {
                c.isLetterOrDigit() || c == '-' || c == '_' -> sb.append(c)
                c == ' ' || c == '.' || c == ',' || c == '&' || c == '+' -> sb.append('-')
            }
        }
        var s = sb.toString().replace(Regex("-{2,}"), "-").trim('-', '_')
        if (s.length > 30) s = s.substring(0, 30).trim('-', '_')
        return s.ifEmpty { "TorusGallery" }
    }

    private val STAMP = Regex("(?<!\\d)(20\\d{2})(\\d{2})(\\d{2})_(\\d{2})(\\d{2})(\\d{2})(?!\\d)")

    /**
     * The date and time used in the new name. Taken from the camera's own name
     * (20261117_060812.jpg) when it has one, otherwise from the file's time.
     */
    fun stampFrom(name: String, lastModified: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val m = STAMP.find(base(name))
        if (m != null) {
            val (y, mo, d, h, mi, s) = m.destructured
            val ok = mo.toInt() in 1..12 && d.toInt() in 1..31 && h.toInt() in 0..23 &&
                mi.toInt() in 0..59 && s.toInt() in 0..60
            if (ok) return "$y$mo${d}_$h$mi$s"
        }
        val f = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.UK)
        f.timeZone = zone
        return f.format(Date(lastModified))
    }

    fun filedBase(prefix: String, stamp: String, seq: Int): String =
        prefix + "_" + stamp + "_" + String.format(Locale.ROOT, "%03d", seq)

    /** name.ext, name (2).ext, name (3).ext ... first one not taken. */
    fun uniqueName(name: String, taken: (String) -> Boolean): String {
        if (!taken(name)) return name
        val b = base(name)
        val e = name.substringAfterLast('.', "")
        var n = 2
        while (true) {
            val candidate = if (e.isEmpty() || !name.contains('.')) "$b ($n)" else "$b ($n).$e"
            if (!taken(candidate)) return candidate
            n++
        }
    }

    /** "/storage/emulated/0/DCIM/Camera" -> "Camera" */
    fun leaf(path: String): String = path.trimEnd('/').substringAfterLast('/')

    /** True when [path] is [ancestor] or sits somewhere inside it. */
    fun isInside(path: String, ancestor: String): Boolean =
        path == ancestor || path.startsWith("$ancestor/")

    /** Rewrites a path after one of the folders above it was renamed or moved. */
    fun rebase(path: String, oldPrefix: String, newPrefix: String): String =
        when {
            path == oldPrefix -> newPrefix
            path.startsWith("$oldPrefix/") -> newPrefix + path.substring(oldPrefix.length)
            else -> path
        }
}
