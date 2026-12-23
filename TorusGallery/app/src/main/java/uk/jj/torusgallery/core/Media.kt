// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.io.File

enum class MediaKind { JPEG, HEIF, VIDEO, PNG, WEBP, UNKNOWN }

/** One front door to the cleaners: works out what a file is, looks inside it, and cleans it. */
object Media {
    /** Decided from the first bytes of the file, never from its name. */
    fun kind(src: Src): MediaKind = try {
        when {
            Jpeg.isJpeg(src) -> MediaKind.JPEG
            Png.isPng(src) -> MediaKind.PNG
            Webp.isWebp(src) -> MediaKind.WEBP
            Heif.isHeif(src) -> MediaKind.HEIF
            Mp4.isVideo(src) -> MediaKind.VIDEO
            else -> MediaKind.UNKNOWN
        }
    } catch (e: Exception) {
        MediaKind.UNKNOWN
    }

    /**
     * What is in a file. With a [policy], the look may stop early once it has
     * found something the policy does not allow ([Report.complete] is then false).
     */
    fun inspect(src: Src, policy: Policy?): Report = try {
        when (kind(src)) {
            MediaKind.JPEG -> Jpeg.inspect(src, policy)
            MediaKind.HEIF -> Heif.inspect(src)
            MediaKind.VIDEO -> Mp4.inspect(src)
            MediaKind.PNG -> Png.inspect(src)
            MediaKind.WEBP -> Webp.inspect(src)
            MediaKind.UNKNOWN -> Report.UNSUPPORTED
        }
    } catch (e: BadFile) {
        Report.UNSUPPORTED
    } catch (e: Exception) {
        Report.UNSUPPORTED
    } catch (e: OutOfMemoryError) {
        // Not enough room to look at it all: it is never called safe on a guess.
        Report(true, 0, emptyList(), complete = false)
    }

    fun inspect(file: File, policy: Policy?): Report = try {
        FileSrc(file).use { inspect(it, policy) }
    } catch (e: Exception) {
        Report.UNSUPPORTED
    }

    /**
     * Writes a cleaned copy of [from] to [to] (which must not exist). The
     * original is not changed. Throws [BadFile] when the file is a kind
     * Torus Gallery cannot clean or is damaged; nothing is left behind then.
     */
    fun clean(from: File, to: File, p: Policy) {
        val kind = FileSrc(from).use { kind(it) }
        try {
            when (kind) {
                MediaKind.JPEG, MediaKind.PNG, MediaKind.WEBP -> {
                    if (from.length() > MAX_IN_MEMORY) throw BadFile("This picture is too large to clean.")
                    val data = from.readBytes()
                    val out = when (kind) {
                        MediaKind.JPEG -> Jpeg.clean(data, p)
                        MediaKind.PNG -> Png.clean(data, p)
                        else -> Webp.clean(data, p)
                    }
                    to.writeBytes(out)
                }
                MediaKind.HEIF, MediaKind.VIDEO -> {
                    val edits = FileSrc(from).use { if (kind == MediaKind.HEIF) Heif.plan(it, p) else Mp4.plan(it, p) }
                    from.copyTo(to, overwrite = false)
                    if (to.length() != from.length()) throw BadFile("The copy did not finish.")
                    edits.applyTo(to)
                }
                MediaKind.UNKNOWN -> throw UnsupportedKind()
            }
        } catch (e: Throwable) {
            to.delete()
            if (e is BadFile) throw e
            throw BadFile(e.message ?: "The file could not be cleaned.")
        }
    }

    /**
     * For a video (or HEIC photo): the changes that clean [file] where it
     * sits, without making a copy. Nothing is changed by calling this.
     */
    fun planInPlace(file: File, p: Policy): Edits? = FileSrc(file).use { src ->
        when (kind(src)) {
            MediaKind.VIDEO -> Mp4.plan(src, p)
            MediaKind.HEIF -> Heif.plan(src, p)
            else -> null
        }
    }

    /** Pictures are cleaned in memory; anything bigger than this is refused rather than risk running out. */
    const val MAX_IN_MEMORY = 160L * 1024 * 1024
}
