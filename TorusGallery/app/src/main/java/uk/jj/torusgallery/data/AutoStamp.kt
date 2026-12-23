// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.text.format.DateFormat
import androidx.exifinterface.media.ExifInterface
import uk.jj.torusgallery.R
import uk.jj.torusgallery.core.Stamp
import uk.jj.torusgallery.core.Naming
import java.io.File
import java.io.FileOutputStream

/**
 * Prints the date and time (and, if wanted, where it was taken) onto a photo
 * as it is filed, the way the Samsung camera's own watermark does: white
 * letters in the bottom-left corner, part of the picture from then on.
 *
 * Only ordinary JPEG photos are stamped. Motion photos, HEIC, RAW, videos and
 * photos too big to redraw are left exactly as they were. The stamped version
 * is built beside the photo, checked, and only then swapped in, so a photo is
 * never left half-written; if anything goes wrong the photo stays unstamped.
 */
object AutoStamp {
    enum class Result { DONE, SKIPPED, FAILED }

    /** How hard the stamped photo is squeezed when saved (100 is least). */
    private const val QUALITY = 95

    /** True when either switch in Settings is on. */
    val on: Boolean get() = Prefs.autoStampTime || Prefs.autoStampCoords

    @Volatile private var face: Typeface? = null

    /** The lettering the Samsung camera uses for its watermark (Roboto Bold), carried inside the app. */
    private fun typeface(ctx: Context): Typeface {
        face?.let { return it }
        val t = try {
            ctx.resources.getFont(R.font.roboto_bold)
        } catch (_: Exception) {
            Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        face = t
        return t
    }

    /** Stamps [file] according to the Settings switches. Never throws. */
    fun apply(ctx: Context, file: File): Result {
        if (!on) return Result.SKIPPED
        return try {
            Store.changing(file) { stamp(ctx, file, Prefs.autoStampTime, Prefs.autoStampCoords, DateFormat.is24HourFormat(ctx)) }
        } catch (_: Throwable) {
            Result.FAILED
        }
    }

    fun stamp(ctx: Context, file: File, wantTime: Boolean, wantCoords: Boolean, hour24: Boolean): Result {
        if (!file.isFile || !Naming.isJpegName(file.name)) return Result.SKIPPED
        val dir = file.parentFile ?: return Result.SKIPPED
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0 || bounds.outMimeType != "image/jpeg") return Result.SKIPPED
        if (w.toLong() * h > Stamp.MAX_PIXELS) return Result.SKIPPED
        if (Stamp.isMotionPhoto(file)) return Result.SKIPPED

        var orientation = ExifInterface.ORIENTATION_NORMAL
        var latLong: DoubleArray? = null
        var taken: Long? = null
        try {
            val exif = ExifInterface(file)
            orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            latLong = exif.latLong
            taken = Stamp.exifTime(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
                ?: Stamp.exifTime(exif.getAttribute(ExifInterface.TAG_DATETIME))
        } catch (_: Exception) {
        }
        val timeText = if (wantTime) Stamp.timeText(taken ?: file.lastModified(), hour24) else null
        val lines = Stamp.lines(timeText, latLong, wantTime, wantCoords)
        if (lines.isEmpty()) return Result.SKIPPED

        val fresh = File(ctx.cacheDir, "stamp-" + System.nanoTime() + ".jpg")
        val tmp = File(dir, Store.tempName(file.name))
        val time = file.lastModified()
        try {
            // The whole photo at full size. On Android 14 and newer an HDR photo's
            // extra brightness layer is loaded with it and saved back with it.
            val opts = BitmapFactory.Options().apply {
                inMutable = true
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return Result.FAILED
            try {
                if (bmp.width != w || bmp.height != h || !bmp.isMutable) return Result.FAILED
                draw(ctx, bmp, orientation, lines)
                val ok = FileOutputStream(fresh).use { bmp.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
                if (!ok) return Result.FAILED
            } finally {
                bmp.recycle()
            }

            // Put the camera's own details (date, place, camera, which way up) back on the front.
            tmp.delete()
            if (!Stamp.withExif(fresh, Stamp.exifBlock(file), tmp)) return Result.FAILED
            val check = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmp.absolutePath, check)
            if (check.outWidth != w || check.outHeight != h) return Result.FAILED
            if (!Store.swapIn(tmp, file)) return Result.FAILED
            if (time > 0) file.setLastModified(time)
            Store.scan(ctx, listOf(file))
            return Result.DONE
        } finally {
            fresh.delete()
            tmp.delete()
        }
    }

    /** Draws the lines onto the picture, the right way up however the picture is stored. */
    private fun draw(ctx: Context, bmp: Bitmap, orientation: Int, lines: List<String>) {
        val side = Stamp.sideways(orientation)
        val shownW = if (side) bmp.height else bmp.width
        val shownH = if (side) bmp.width else bmp.height
        val lay = Stamp.layout(shownW, shownH, lines.size)
        val v = Stamp.toStored(orientation, bmp.width, bmp.height)
        val c = Canvas(bmp)
        c.concat(Matrix().apply { setValues(floatArrayOf(v[0], v[2], v[4], v[1], v[3], v[5], 0f, 0f, 1f)) })
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            color = Color.WHITE
            typeface = typeface(ctx)
            textSize = lay.textSize
        }
        for (i in lines.indices) c.drawText(lines[i], lay.x, lay.baselines[i], paint)
    }
}
