// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.exifinterface.media.ExifInterface
import uk.jj.torusgallery.core.Naming
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** A point on the picture, as fractions of its width and height (0 to 1). */
data class Pt(val x: Float, val y: Float)

/** How far a picture was straightened and stretched when something was placed on it. */
data class Lean(val straighten: Float = 0f, val upright: Float = 0f, val sideways: Float = 0f) {
    companion object { val NONE = Lean() }
}

/**
 * A rectangle on the picture, as fractions of its width and height. [at] is how the picture was leaning when it was
 * placed: a blurred box is tied to what is under it, so when the picture is straightened later the box goes with it.
 */
data class Box(val l: Float, val t: Float, val r: Float, val b: Float, val at: Lean = Lean.NONE) {
    val w: Float get() = r - l
    val h: Float get() = b - t
    companion object { val FULL = Box(0f, 0f, 1f, 1f) }
}

/** One line drawn with a finger. [width] is a fraction of the picture's shorter side. */
data class Stroke(val points: List<Pt>, val colour: Int, val width: Float)

/** A piece of text placed on the picture. [size] is a fraction of the picture's shorter side. */
data class Label(val text: String, val at: Pt, val size: Float, val colour: Int)

/**
 * Everything the editor has been asked to do to a photo. Nothing here touches
 * the photo; the list is replayed on a fresh copy of it each time, for the
 * preview and again at full size when saving, so every step can be undone
 * until the moment it is saved.
 *
 * Positions (the crop, the drawing, the blurred boxes, the text) are all
 * fractions of the picture as it stands after turning, flipping,
 * straightening and perspective, and before cropping, so changing the crop
 * never moves them.
 */
data class EditSpec(
    /** Quarter turns clockwise. */
    val quarter: Int = 0,
    val flip: Boolean = false,
    /** Degrees, -45 to 45. */
    val straighten: Float = 0f,
    val crop: Box = Box.FULL,
    /** Each of these runs from -1 to 1, with 0 meaning "as it was". */
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
    val filter: String = "none",
    /** Perspective, -1 to 1 each: [upright] for walls that lean in, [sideways] for something shot from one side. */
    val upright: Float = 0f,
    val sideways: Float = 0f,
    /** The tone curve's five heights (see [uk.jj.torusgallery.core.Curve]); the straight line changes nothing. */
    val curve: List<Float> = uk.jj.torusgallery.core.Curve.FLAT,
    val strokes: List<Stroke> = emptyList(),
    /** Areas blurred out so they cannot be read: faces, number plates, addresses. */
    val blurs: List<Box> = emptyList(),
    val labels: List<Label> = emptyList(),
) {
    val changed: Boolean get() = this != EditSpec()
    val lean: Lean get() = Lean(straighten, upright, sideways)
    val turned: Boolean get() = Math.floorMod(quarter, 2) == 1
}

object Editing {
    class Filter(val key: String, val name: String)

    val FILTERS = listOf(
        Filter("none", "Original"), Filter("vivid", "Vivid"), Filter("warm", "Warm"), Filter("cool", "Cool"),
        Filter("fade", "Fade"), Filter("mono", "Mono"), Filter("noir", "Noir"), Filter("sepia", "Sepia"),
    )

    /**
     * Photos with more dots than this are saved at half the width and height.
     * Editing needs the photo open twice at once, and two full copies of a
     * 50-megapixel photo would not fit in the memory an app is allowed.
     */
    const val MAX_PIXELS = 17_000_000L

    private fun scaleMatrix(r: Float, g: Float, b: Float) = ColorMatrix().apply { setScale(r, g, b, 1f) }

    private fun contrastMatrix(c: Float): ColorMatrix {
        val t = 127.5f * (1f - c)
        return ColorMatrix(floatArrayOf(c, 0f, 0f, 0f, t, 0f, c, 0f, 0f, t, 0f, 0f, c, 0f, t, 0f, 0f, 0f, 1f, 0f))
    }

    private fun liftMatrix(v: Float) =
        ColorMatrix(floatArrayOf(1f, 0f, 0f, 0f, v, 0f, 1f, 0f, 0f, v, 0f, 0f, 1f, 0f, v, 0f, 0f, 0f, 1f, 0f))

    private fun saturationMatrix(s: Float) = ColorMatrix().apply { setSaturation(s) }

    /** The colour change for a filter and the four sliders, as one step. */
    fun colour(spec: EditSpec): ColorMatrix {
        val m = ColorMatrix()
        when (spec.filter) {
            "vivid" -> { m.postConcat(saturationMatrix(1.35f)); m.postConcat(contrastMatrix(1.12f)) }
            "warm" -> m.postConcat(scaleMatrix(1.10f, 1.02f, 0.88f))
            "cool" -> m.postConcat(scaleMatrix(0.90f, 1.0f, 1.12f))
            "fade" -> { m.postConcat(contrastMatrix(0.82f)); m.postConcat(saturationMatrix(0.8f)); m.postConcat(liftMatrix(14f)) }
            "mono" -> m.postConcat(saturationMatrix(0f))
            "noir" -> { m.postConcat(saturationMatrix(0f)); m.postConcat(contrastMatrix(1.35f)) }
            "sepia" -> { m.postConcat(saturationMatrix(0f)); m.postConcat(scaleMatrix(1.07f, 0.95f, 0.78f)) }
        }
        if (spec.saturation != 0f) m.postConcat(saturationMatrix(1f + spec.saturation))
        if (spec.contrast != 0f) m.postConcat(contrastMatrix(1f + spec.contrast * 0.6f))
        if (spec.warmth != 0f) m.postConcat(scaleMatrix(1f + spec.warmth * 0.16f, 1f, 1f - spec.warmth * 0.16f))
        if (spec.brightness != 0f) m.postConcat(liftMatrix(spec.brightness * 80f))
        return m
    }

    /** How much a picture has to be enlarged, when tilted, for no empty corners to show. */
    fun coverZoom(w: Float, h: Float, degrees: Float): Float {
        val t = Math.toRadians(abs(degrees).toDouble())
        val c = cos(t).toFloat()
        val s = sin(t).toFloat()
        return max(c + (h / w) * s, c + (w / h) * s)
    }

    /** What straightening and perspective do to a point of a [w] by [h] picture. */
    private fun leaning(at: Lean, w: Float, h: Float): android.graphics.Matrix {
        val m = android.graphics.Matrix()
        if (at.straighten != 0f) {
            val z = coverZoom(w, h, at.straighten)
            m.postScale(z, z, w / 2f, h / 2f)
            m.postRotate(at.straighten, w / 2f, h / 2f)
        }
        if (!uk.jj.torusgallery.core.Keystone.isFlat(at.upright, at.sideways)) {
            val k = android.graphics.Matrix()
            k.setPolyToPoly(
                uk.jj.torusgallery.core.Keystone.quad(w, h, at.upright, at.sideways), 0,
                uk.jj.torusgallery.core.Keystone.frame(w, h), 0, 4,
            )
            m.postConcat(k)
        }
        return m
    }

    /** The four corners a box has now, in a [w] by [h] picture leaning as [now], after having been placed when it leaned some other way. */
    fun cornersNow(b: Box, now: Lean, w: Float, h: Float): FloatArray {
        val p = floatArrayOf(b.l * w, b.t * h, b.r * w, b.t * h, b.r * w, b.b * h, b.l * w, b.b * h)
        if (b.at == now) return p
        val back = android.graphics.Matrix()
        if (!leaning(b.at, w, h).invert(back)) return p
        back.postConcat(leaning(now, w, h))
        back.mapPoints(p)
        return p
    }

    /**
     * Carries out [spec] on [src] and returns the new picture. With [cropped]
     * off the crop is left out, which is what the crop tool itself shows.
     * [maxSide], when given, shrinks the result to fit.
     */
    fun render(src: Bitmap, spec: EditSpec, cropped: Boolean = true, maxSide: Int = 0): Bitmap {
        val stageW = if (spec.turned) src.height else src.width
        val stageH = if (spec.turned) src.width else src.height
        val crop = if (cropped) spec.crop else Box.FULL
        val cl = crop.l * stageW
        val ct = crop.t * stageH
        val cw = max(1f, crop.w * stageW)
        val ch = max(1f, crop.h * stageH)
        val k = if (maxSide > 0) min(1f, maxSide / max(cw, ch)) else 1f
        val outW = max(1, (cw * k).roundToInt())
        val outH = max(1, (ch * k).roundToInt())
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)

        // From here on, positions are in whole-picture pixels; the two lines below fit that to the output.
        c.save()
        c.scale(k, k)
        c.translate(-cl, -ct)
        if (!uk.jj.torusgallery.core.Keystone.isFlat(spec.upright, spec.sideways)) {
            // The four-sided part is stretched out to the whole frame.
            val m = android.graphics.Matrix()
            m.setPolyToPoly(
                uk.jj.torusgallery.core.Keystone.quad(stageW.toFloat(), stageH.toFloat(), spec.upright, spec.sideways), 0,
                uk.jj.torusgallery.core.Keystone.frame(stageW.toFloat(), stageH.toFloat()), 0, 4,
            )
            c.concat(m)
        }

        c.save()
        c.translate(stageW / 2f, stageH / 2f)
        if (spec.straighten != 0f) {
            c.rotate(spec.straighten)
            val z = coverZoom(stageW.toFloat(), stageH.toFloat(), spec.straighten)
            c.scale(z, z)
        }
        if (spec.flip) c.scale(-1f, 1f)
        c.rotate(90f * Math.floorMod(spec.quarter, 4))
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        paint.colorFilter = ColorMatrixColorFilter(colour(spec))
        c.drawBitmap(src, -src.width / 2f, -src.height / 2f, paint)
        c.restore()
        c.restore()

        if (!uk.jj.torusgallery.core.Curve.isFlat(spec.curve)) applyCurve(out, uk.jj.torusgallery.core.Curve.table(spec.curve))

        // Blurred boxes: the area is shrunk to a few big squares and blown back up, so nothing in it can be read.
        if (spec.blurs.isNotEmpty()) {
            val flat = Canvas(out)
            val blocky = Paint().apply { isFilterBitmap = false }
            for (b in spec.blurs) {
                val same = b.at == spec.lean
                val q = cornersNow(b, spec.lean, stageW.toFloat(), stageH.toFloat())
                for (i in 0 until 8 step 2) { q[i] = (q[i] - cl) * k; q[i + 1] = (q[i + 1] - ct) * k }
                val xs = floatArrayOf(q[0], q[2], q[4], q[6])
                val ys = floatArrayOf(q[1], q[3], q[5], q[7])
                val spare = if (same) 0 else 2
                val r = Rect(
                    (xs.min().roundToInt() - spare).coerceIn(0, outW), (ys.min().roundToInt() - spare).coerceIn(0, outH),
                    (xs.max().roundToInt() + spare).coerceIn(0, outW), (ys.max().roundToInt() + spare).coerceIn(0, outH),
                )
                if (r.width() < 2 || r.height() < 2) continue
                val block = max(6f, min(stageW, stageH) * k / 36f)
                val sw = max(1, (r.width() / block).roundToInt())
                val sh = max(1, (r.height() / block).roundToInt())
                val part = Bitmap.createBitmap(out, r.left, r.top, r.width(), r.height())
                val small = Bitmap.createScaledBitmap(part, sw, sh, true)
                flat.drawBitmap(small, null, r, blocky)
                if (small !== part) small.recycle()
                part.recycle()
            }
        }

        if (spec.strokes.isNotEmpty() || spec.labels.isNotEmpty()) {
            c.save()
            c.scale(k, k)
            c.translate(-cl, -ct)
            val side = min(stageW, stageH).toFloat()
            val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            for (s in spec.strokes) {
                if (s.points.isEmpty()) continue
                pen.color = s.colour
                pen.strokeWidth = s.width * side
                val path = Path()
                path.moveTo(s.points[0].x * stageW, s.points[0].y * stageH)
                if (s.points.size == 1) path.lineTo(s.points[0].x * stageW + 0.01f, s.points[0].y * stageH)
                for (i in 1 until s.points.size) path.lineTo(s.points[i].x * stageW, s.points[i].y * stageH)
                c.drawPath(path, pen)
            }
            val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
            }
            for (l in spec.labels) {
                ink.textSize = l.size * side
                ink.color = l.colour
                // A soft dark edge keeps light text readable on a light picture, and dark on dark.
                val dark = Color.red(l.colour) * 299 + Color.green(l.colour) * 587 + Color.blue(l.colour) * 114 < 128_000
                ink.setShadowLayer(ink.textSize * 0.09f, 0f, ink.textSize * 0.03f, if (dark) 0x99FFFFFF.toInt() else 0x99000000.toInt())
                val lines = l.text.split('\n')
                val step = ink.textSize * 1.18f
                var y = l.at.y * stageH - step * (lines.size - 1) / 2f + ink.textSize * 0.35f
                for (line in lines) {
                    c.drawText(line, l.at.x * stageW, y, ink)
                    y += step
                }
            }
            c.restore()
        }
        return out
    }

    /** The tone curve, a band of rows at a time so a big photo never needs a second full copy in memory. */
    private fun applyCurve(bmp: Bitmap, table: IntArray) {
        val w = bmp.width
        val band = max(1, 262_144 / max(1, w))
        val px = IntArray(w * band)
        var y = 0
        while (y < bmp.height) {
            val rows = min(band, bmp.height - y)
            bmp.getPixels(px, 0, w, 0, y, w, rows)
            uk.jj.torusgallery.core.Curve.apply(px, table, 0, w * rows)
            bmp.setPixels(px, 0, w, 0, y, w, rows)
            y += rows
        }
    }

    /** Quarter turns the camera says the stored picture needs to be upright (for photos that are not mirrored). */
    private fun exifQuarter(orientation: Int): Int = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 1
        ExifInterface.ORIENTATION_ROTATE_180 -> 2
        ExifInterface.ORIENTATION_ROTATE_270 -> 3
        else -> 0
    }

    /**
     * Opens [file] for saving an edit, and the edit to replay on it. The editor showed the photo upright,
     * so the edit is upright too. A photo stored on its side only needs extra quarter turns. A photo
     * stored mirrored (rare) is made upright first; that needs one more copy in memory, so it is opened
     * at no more than half the usual size limit.
     */
    private fun openForEdit(file: File, spec: EditSpec): Pair<Bitmap, EditSpec>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val o = Export.orientationOf(file)
        val mirrored = Export.isMirrored(o)
        val sample = sampleFor(bounds.outWidth, bounds.outHeight, mirrored)
        val src = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: return null
        return if (mirrored) Export.upright(src, o) to spec else src to spec.copy(quarter = spec.quarter + exifQuarter(o))
    }

    /**
     * The edit as a JPEG in the app's own scratch space, for sharing: the photo itself is not touched. It
     * carries nothing hidden: no date, place, camera or preview picture (which would still show what was
     * blurred), and goes out under a plain name ("Photo_0004.jpg").
     */
    /** The largest size [file] can be edited at, when that is less than its own size. Null when it can be saved whole. */
    fun reducedTo(file: File): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val o = Export.orientationOf(file)
        val s = sampleFor(bounds.outWidth, bounds.outHeight, Export.isMirrored(o))
        if (s == 1) return null
        val w = bounds.outWidth / s
        val h = bounds.outHeight / s
        return if (exifQuarter(o) % 2 == 1 || o == ExifInterface.ORIENTATION_TRANSPOSE || o == ExifInterface.ORIENTATION_TRANSVERSE) h to w else w to h
    }

    private fun sampleFor(w: Int, h: Int, mirrored: Boolean): Int {
        val limit = if (mirrored) MAX_PIXELS / 2 else MAX_PIXELS
        var sample = 1
        while (w.toLong() * h / (sample.toLong() * sample) > limit) sample *= 2
        return sample
    }

    fun forSharing(ctx: Context, file: File, spec: EditSpec): File? {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val out = File(dir, Naming.forSharing(Prefs.nextShareSeq(), "jpg"))
        var src: Bitmap? = null
        var made: Bitmap? = null
        try {
            val (opened, wanted) = openForEdit(file, spec) ?: return null
            src = opened
            made = render(opened, wanted, cropped = true)
            src.recycle()
            src = null
            val ok = FileOutputStream(out).use { made.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            if (!ok || out.length() == 0L) {
                out.delete()
                return null
            }
            return out
        } catch (e: Throwable) {
            out.delete()
            return null
        } finally {
            src?.recycle()
            made?.recycle()
        }
    }

    class SaveOptions(
        /** Leave the photo alone and save the edit beside it. */
        val asCopy: Boolean = true,
        /** "jpg", "png" or "webp". */
        val format: String = "jpg",
        /** Longest side in pixels, or 0 to keep the size. */
        val maxSide: Int = 0,
        val quality: Int = 92,
    )

    internal val KEEP = arrayOf(
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_LENS_MODEL,
        ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_FLASH,
        ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
    )

    /**
     * Carries out [spec] on [file] at full size and saves the result. Returns
     * the saved file, or null if it could not be done (the photo is then
     * exactly as it was). The date, place and camera details are carried over;
     * the small preview picture inside the original is not, because it would
     * still show what was cropped or blurred out.
     */
    fun save(ctx: Context, file: File, spec: EditSpec, o: SaveOptions): File? {
        val dir = file.parentFile ?: return null
        if (!file.isFile) return null
        val ext = when (o.format) { "png" -> "png"; "webp" -> "webp"; else -> "jpg" }
        val sameKind = Naming.ext(file.name).let { it == ext || (it == "jpeg" && ext == "jpg") }
        // An original is never swapped for a smaller one that was meant to be the same size.
        val replace = !o.asCopy && sameKind && !(o.maxSide == 0 && reducedTo(file) != null)
        val meta = Meta.of(file.path)
        val fav = Favs.isFav(file.path)
        val dest = if (replace) file else File(dir, Naming.uniqueName(Naming.base(file.name) + "_edit." + ext) { File(dir, it).exists() })
        val tmp = File(dir, Store.tempName(dest.name))
        val time = file.lastModified()
        var src: Bitmap? = null
        var out: Bitmap? = null
        var finished: File? = null
        try {
            // The preview was edited the right way up; the stored picture may be on its side, or mirrored.
            val (opened, wanted) = openForEdit(file, spec) ?: return null
            src = opened
            out = render(opened, wanted, cropped = true, maxSide = o.maxSide)
            src.recycle()
            src = null
            val kind = when (ext) {
                "png" -> Bitmap.CompressFormat.PNG
                "webp" -> Bitmap.CompressFormat.WEBP_LOSSY
                else -> Bitmap.CompressFormat.JPEG
            }
            val ok = FileOutputStream(tmp).use { out.compress(kind, o.quality.coerceIn(40, 100), it) }
            if (!ok || tmp.length() == 0L) {
                tmp.delete()
                return null
            }
            try {
                val from = ExifInterface(file)
                val to = ExifInterface(tmp)
                for (tag in KEEP) from.getAttribute(tag)?.let { to.setAttribute(tag, it) }
                to.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                to.saveAttributes()
            } catch (_: Throwable) {
                // The picture is saved either way; it just carries no date or place inside it.
            }
            val check = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmp.path, check)
            if (check.outWidth != out.width || check.outHeight != out.height) {
                tmp.delete()
                return null
            }
            // A copy sits just after the original in the timeline; a replacement keeps its place.
            tmp.setLastModified(if (replace) time else time + 1000)
            // Replacing keeps a way back: the original goes to the bin first, then the edit takes its name.
            val binned = if (replace) Store.toBin(ctx, listOf(file)) else emptyList()
            if ((replace && binned.isEmpty()) || !tmp.renameTo(dest)) {
                tmp.delete()
                // The edit could not take its place, so the original comes straight back out of the bin.
                if (binned.isNotEmpty()) Store.restore(ctx, binned)
                return null
            }
            // From here the edit is saved. Trouble with its notes does not undo that.
            finished = dest
            dest.setLastModified(if (replace) time else time + 1000)
            // Tags, note and stars belong to the edited picture too.
            if (!meta.isEmpty) Meta.save(ctx, listOf(dest)) { meta }
            if (replace && fav) Favs.set(ctx, listOf(dest.path), true)
            return dest
        } catch (e: Throwable) {
            tmp.delete()
            return finished
        } finally {
            src?.recycle()
            out?.recycle()
        }
    }
}
