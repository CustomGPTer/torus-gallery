// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import uk.jj.torusgallery.core.BadFile
import uk.jj.torusgallery.core.FileSrc
import uk.jj.torusgallery.core.Media
import uk.jj.torusgallery.core.MediaKind
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.core.Policy
import uk.jj.torusgallery.core.Report
import uk.jj.torusgallery.core.UnsupportedKind
import java.io.File

/** How one cleaning job ended. */
class Outcome(
    /** The cleaned file, or null when nothing was made. */
    val file: File?,
    /** True when the cleaned file holds nothing beyond what the settings allow. */
    val safe: Boolean,
    /** Why nothing was made, when [file] is null. */
    val problem: String? = null,
    /** Nothing was made because this is a kind of file Torus Gallery does not clean (RAW, say). */
    val unsupported: Boolean = false,
)

/**
 * The cleaning jobs. Every one follows the same order so a photo is never lost:
 * write the cleaned copy under a hidden name, check it opens and matches the
 * original picture, give it its real name, and only then touch the original.
 */
object Work {
    /** The day a file's own date is set to when "reset file date" is on: 1 January 2000. */
    private const val FIXED_DATE = 946_684_800_000L

    /** True when the settings ask for the file's own date to be reset and it is not that date yet. */
    fun dateToReset(f: File): Boolean = Prefs.resetFileDate && f.lastModified() / 1000 != FIXED_DATE / 1000

    /** The most that is held in memory to be able to put a video back as it was. */
    private const val UNDO_LIMIT = 48L * 1024 * 1024

    /** Picture size, or video length, used to check a cleaned file still opens as the same thing. */
    private fun fingerprint(f: File, video: Boolean): String? = try {
        if (video) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(f.absolutePath)
                val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                if (d == null) null else "$d:$w:$h"
            } finally {
                r.release()
            }
        } else {
            val o = BitmapFactory.Options()
            o.inJustDecodeBounds = true
            BitmapFactory.decodeFile(f.absolutePath, o)
            if (o.outWidth > 0 && o.outHeight > 0) "${o.outWidth}x${o.outHeight}" else null
        }
    } catch (e: Exception) {
        null
    }

    private fun kindOf(f: File): MediaKind = try {
        FileSrc(f).use { Media.kind(it) }
    } catch (e: Exception) {
        MediaKind.UNKNOWN
    }

    /**
     * Cleans [src] into the hidden file [tmp]. Returns what the cleaned file
     * holds, or throws [BadFile] having left nothing behind.
     */
    private fun make(src: File, tmp: File, p: Policy): Report {
        if (tmp.exists()) tmp.delete()
        val kind = kindOf(src)
        if (kind == MediaKind.UNKNOWN) throw UnsupportedKind()
        val video = kind == MediaKind.VIDEO
        Media.clean(src, tmp, p)
        if (!tmp.exists() || tmp.length() == 0L) {
            tmp.delete()
            throw BadFile("The cleaned copy could not be written.")
        }
        // The cleaned file must open, and as the same picture or video.
        val before = fingerprint(src, video)
        val after = fingerprint(tmp, video)
        if (before != null && before != after) {
            tmp.delete()
            throw BadFile("The cleaned copy did not match the original, so the original was left alone.")
        }
        tmp.setLastModified(if (Prefs.resetFileDate) FIXED_DATE else src.lastModified())
        return Media.inspect(tmp, null)
    }

    /**
     * Cleans a video where it sits, without copying it (a video can be several
     * gigabytes). Only small parts of the file change, and those parts are
     * held in memory first so the file can be put back exactly if the cleaned
     * video does not open as the same video. Null when that is not possible
     * and the copying way has to be used instead.
     */
    private fun patchVideo(f: File, p: Policy): Report? {
        val edits = Media.planInPlace(f, p) ?: return null
        val time = f.lastModified()
        if (!edits.isEmpty) {
            val undo = edits.undoFor(f, UNDO_LIMIT) ?: return null
            val before = fingerprint(f, true)
            try {
                edits.applyTo(f)
            } catch (e: Exception) {
                undo.applyTo(f)
                f.setLastModified(time)
                throw BadFile("The video could not be changed.")
            }
            val after = fingerprint(f, true)
            if (before != null && before != after) {
                undo.applyTo(f)
                f.setLastModified(time)
                throw BadFile("The cleaned video did not match the original, so it was put back as it was.")
            }
        }
        f.setLastModified(if (Prefs.resetFileDate) FIXED_DATE else time)
        return Media.inspect(f, null)
    }

    /**
     * Makes a clean copy of [src] beside it ("name_safe.jpg") and leaves the
     * original exactly as it was.
     */
    fun copyBeside(ctx: Context, src: File): Outcome {
        val p = Prefs.policy
        val dir = src.parentFile ?: return Outcome(null, false, "That file cannot be reached.")
        if (kindOf(src) == MediaKind.UNKNOWN) {
            return Outcome(null, false, "This kind of file cannot be cleaned.", unsupported = true)
        }
        val dest = File(dir, Naming.uniqueName(Naming.safeCopyName(src.name)) {
            File(dir, it).exists()
        })
        val tmp = File(dir, Store.tempName(dest.name))
        val report = try {
            make(src, tmp, p)
        } catch (e: BadFile) {
            return Outcome(null, false, e.message, unsupported = e is UnsupportedKind)
        } catch (e: Exception) {
            tmp.delete()
            return Outcome(null, false, "The file could not be cleaned.")
        }
        if (!tmp.renameTo(dest)) {
            tmp.delete()
            return Outcome(null, false, "The cleaned copy could not be saved.")
        }
        Scanner.put(ctx, dest, report)
        Store.scan(ctx, listOf(dest))
        return Outcome(dest, report.safeUnder(p))
    }

    /** Cleans the file where it is, keeping its name and folder. */
    fun inPlace(ctx: Context, src: File): Outcome = Store.changing(src) { cleanNow(ctx, src) }

    private fun cleanNow(ctx: Context, src: File): Outcome {
        val p = Prefs.policy
        val dir = src.parentFile ?: return Outcome(null, false, "That file cannot be reached.")
        if (kindOf(src) == MediaKind.VIDEO) {
            val r = try {
                patchVideo(src, p)
            } catch (e: BadFile) {
                return Outcome(null, false, e.message)
            } catch (e: Exception) {
                return Outcome(null, false, "The video could not be cleaned.")
            }
            if (r != null) {
                if (!p.location) Places.cleaned(ctx, src)
                Scanner.put(ctx, src, r)
                Store.scan(ctx, listOf(src))
                return Outcome(src, r.safeUnder(p))
            }
        }
        val tmp = File(dir, Store.tempName(src.name))
        val report = try {
            make(src, tmp, p)
        } catch (e: BadFile) {
            return Outcome(null, false, e.message, unsupported = e is UnsupportedKind)
        } catch (e: Exception) {
            tmp.delete()
            return Outcome(null, false, "The file could not be cleaned.")
        }
        val time = tmp.lastModified()
        if (!tmp.renameTo(src)) {
            // Some folders will not swap a file in one step: take the old one away first.
            val aside = File(dir, Store.tempName("old-" + src.name))
            if (!src.renameTo(aside)) {
                tmp.delete()
                return Outcome(null, false, "The phone would not let that file be changed.")
            }
            if (!tmp.renameTo(src)) {
                aside.renameTo(src)
                tmp.delete()
                return Outcome(null, false, "The phone would not let that file be changed.")
            }
            aside.delete()
        }
        src.setLastModified(time)
        if (!p.location) Places.cleaned(ctx, src)
        Scanner.put(ctx, src, report)
        Store.scan(ctx, listOf(src))
        return Outcome(src, report.safeUnder(p))
    }

    /**
     * "Share safe": takes a photo or video another app handed over, and
     * returns a cleaned copy in the app's own scratch space, ready to pass on.
     * The original is never changed.
     */
    fun forSharing(ctx: Context, uri: Uri, into: File? = null, p: Policy = Prefs.policy): Outcome {
        val inDir = File(ctx.cacheDir, "in").apply { mkdirs() }
        val outDir = (into ?: File(ctx.cacheDir, "share")).apply { mkdirs() }
        val raw = File(inDir, "in_" + System.nanoTime())
        try {
            val stream = ctx.contentResolver.openInputStream(uri) ?: return Outcome(null, false, "That file could not be opened.")
            stream.use { input -> raw.outputStream().use { input.copyTo(it, 256 * 1024) } }
            val ext = when (kindOf(raw)) {
                MediaKind.JPEG -> "jpg"
                MediaKind.PNG -> "png"
                MediaKind.WEBP -> "webp"
                MediaKind.HEIF -> displayExt(ctx, uri).takeIf { it == "heif" || it == "avif" } ?: "heic"
                MediaKind.VIDEO -> displayExt(ctx, uri).takeIf { it in Naming.VIDEO_EXT } ?: "mp4"
                MediaKind.UNKNOWN -> return Outcome(null, false, "This kind of file cannot be cleaned.")
            }
            var out: File
            do {
                out = File(outDir, Naming.forSharing(Prefs.nextShareSeq(), ext))
            } while (out.exists())
            // Clean already: the copy just taken is passed on, under a plain name that gives nothing away.
            if (Media.inspect(raw, p).safeUnder(p)) {
                if (!raw.renameTo(out)) raw.copyTo(out)
            } else Media.clean(raw, out, p)
            val report = Media.inspect(out, null)
            return Outcome(out, report.safeUnder(p))
        } catch (e: BadFile) {
            return Outcome(null, false, e.message)
        } catch (e: Exception) {
            return Outcome(null, false, "That file could not be cleaned.")
        } finally {
            raw.delete()
        }
    }

    private fun displayExt(ctx: Context, uri: Uri): String = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) Naming.ext(c.getString(0) ?: "") else ""
        } ?: ""
    } catch (e: Exception) {
        ""
    }

    /** A full look inside one file, for the "what is in this file" list. */
    fun look(f: File): Report = Media.inspect(f, null)
}
