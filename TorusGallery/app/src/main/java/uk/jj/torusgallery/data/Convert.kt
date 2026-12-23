// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import uk.jj.torusgallery.core.Naming
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Batch resize and convert: new copies of photos, smaller or in another file type, saved beside the
 * originals. The originals are not touched. The date, place and camera details go with the copy (tags,
 * notes and stars too); Make safe or Share safe take them out when that is wanted.
 */
object Convert {
    /** The sizes offered, as the longest side in pixels. 0 keeps the size. */
    val SIZES = listOf(0, 3840, 2560, 2048, 1600, 1280, 1080, 720)

    /** "jpg", "png" or "webp". */
    val FORMATS = listOf("jpg" to "JPEG", "png" to "PNG (lossless)", "webp" to "WebP")

    /** The most dots a photo is opened with. Bigger ones (a 108 or 200-megapixel shot) are halved until they fit. */
    private fun budget(): Long {
        val rt = Runtime.getRuntime()
        val free = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())
        return (free / 10).coerceIn(4_000_000L, 64_000_000L)
    }

    fun canConvert(name: String): Boolean = Naming.isMedia(name, includeVideo = false) && !Naming.isGif(name) && !Naming.isRaw(name)

    /** The name the copy will have (before a number is added if it is taken). */
    fun nameFor(original: String, format: String, maxSide: Int): String =
        Naming.base(original) + (if (maxSide > 0) "_$maxSide" else "") + "." + format

    /** Thrown when a photo has more dots than this phone can open at once, so the size asked for cannot be given. */
    class TooBig : Exception()

    /** Makes one copy. Null if this photo could not be done; nothing is left behind then. */
    fun one(ctx: Context, file: File, format: String, maxSide: Int, quality: Int): File? {
        if (!canConvert(file.name)) return null
        val dir = file.parentFile ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        val longest = max(w, h)
        // Never made bigger: a photo already smaller than the size asked for keeps its own size.
        val target = if (maxSide in 1 until longest) maxSide else longest
        var sample = 1
        while (longest / (sample * 2) >= target) sample *= 2
        val limit = budget()
        while (w.toLong() * h / (sample.toLong() * sample) > limit) sample *= 2
        // Smaller than was asked for is not what was asked for.
        if (longest / sample < target - 1) throw TooBig()

        val name = Naming.uniqueName(nameFor(file.name, format, if (target < longest) target else 0)) { File(dir, it).exists() }
        val dest = File(dir, name)
        val tmp = File(dir, Store.tempName(name))
        var src: Bitmap? = null
        var out: Bitmap? = null
        try {
            src = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }) ?: return null
            // Turned (and, for a few, mirrored) the way the camera says, and shrunk, in one step.
            val k = target.toFloat() / max(src.width, src.height)
            val m = Matrix()
            if (k < 0.999f) m.postScale(k, k)
            Export.uprightMatrix(Export.orientationOf(file), m)
            out = if (m.isIdentity) src else Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            if (out !== src) {
                src.recycle()
                src = null
            }
            val kind = when (format) {
                "png" -> Bitmap.CompressFormat.PNG
                "webp" -> Bitmap.CompressFormat.WEBP_LOSSY
                else -> Bitmap.CompressFormat.JPEG
            }
            val ok = FileOutputStream(tmp).use { out.compress(kind, quality.coerceIn(40, 100), it) }
            if (!ok || tmp.length() == 0L) {
                tmp.delete()
                return null
            }
            try {
                val from = ExifInterface(file)
                val to = ExifInterface(tmp)
                for (tag in Editing.KEEP) from.getAttribute(tag)?.let { to.setAttribute(tag, it) }
                to.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                to.saveAttributes()
            } catch (_: Throwable) {
                // Saved either way, just without the date and place inside it.
            }
            val check = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmp.path, check)
            if (check.outWidth != out.width || check.outHeight != out.height || !tmp.renameTo(dest)) {
                tmp.delete()
                return null
            }
            dest.setLastModified(file.lastModified() + 1000)
            val meta = Meta.of(file.path)
            if (!meta.isEmpty) Meta.save(ctx, listOf(dest)) { meta }
            return dest
        } catch (e: Throwable) {
            tmp.delete()
            return null
        } finally {
            src?.recycle()
            out?.recycle()
        }
    }

    /** "4000 × 3000 → 2048 × 1536", for the question before a batch. */
    fun dimsText(w: Int, h: Int, maxSide: Int): String {
        val longest = max(w, h)
        if (maxSide <= 0 || maxSide >= longest) return "$w × $h"
        val k = maxSide.toFloat() / longest
        return "$w × $h → ${(w * k).roundToInt()} × ${(h * k).roundToInt()}"
    }
}
