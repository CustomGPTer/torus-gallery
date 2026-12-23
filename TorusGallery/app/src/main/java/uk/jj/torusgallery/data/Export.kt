// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.core.PdfEntry
import uk.jj.torusgallery.core.PdfImage
import uk.jj.torusgallery.core.PdfWriter
import uk.jj.torusgallery.core.Tags
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Turning a selection of photos into one file to hand to someone: a zip, or a PDF report. */
object Export {
    fun niceDate(time: Long): String = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.UK).format(Date(time))

    private fun fileStamp(): String = SimpleDateFormat("yyyyMMdd_HHmm", Locale.UK).format(Date())

    private fun uniqueIn(dir: File, name: String): File = File(dir, Naming.uniqueName(name) { File(dir, it).exists() })

    /** Opens a picture no bigger than [maxSide] on its longer side, turned the right way up. */
    fun loadScaled(file: File, maxSide: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            val raw = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val scale = minOf(1f, maxSide.toFloat() / maxOf(raw.width, raw.height))
            val m = Matrix()
            if (scale < 1f) m.postScale(scale, scale)
            uprightMatrix(orientationOf(file), m)
            if (m.isIdentity) return raw
            val out = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
            if (out !== raw) raw.recycle()
            out
        } catch (e: Throwable) {
            null
        }
    }

    /**
     * True for the four ways a camera notes that its picture is stored mirrored (EXIF orientation 2, 4, 5
     * and 7). Phones' own cameras hardly ever write them, but some apps and scanners do.
     */
    fun isMirrored(orientation: Int): Boolean =
        orientation == ExifInterface.ORIENTATION_FLIP_HORIZONTAL || orientation == ExifInterface.ORIENTATION_FLIP_VERTICAL ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE || orientation == ExifInterface.ORIENTATION_TRANSVERSE

    /** Adds to [m] the turn and mirror that bring a picture stored with [orientation] upright. Every part of the app uses this one. */
    fun uprightMatrix(orientation: Int, m: Matrix = Matrix()): Matrix {
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
        }
        return m
    }

    /** [bmp] turned and mirrored upright for [orientation]. The same picture when nothing needs doing; otherwise a new one, and [bmp] is let go. */
    fun upright(bmp: Bitmap, orientation: Int): Bitmap {
        val m = uprightMatrix(orientation)
        if (m.isIdentity) return bmp
        val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (out !== bmp) bmp.recycle()
        return out
    }

    fun orientationOf(file: File): Int = try {
        ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (e: Throwable) {
        ExifInterface.ORIENTATION_NORMAL
    }

    /** The phone's own lettering, which knows every script the phone can show. */
    private object PhoneInk : uk.jj.torusgallery.core.PdfInk {
        private fun paint(size: Float, bold: Boolean) = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = if (bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
            textSize = size * uk.jj.torusgallery.core.PdfInk.SCALE
        }

        override fun width(s: String, size: Float, bold: Boolean) = paint(size, bold).measureText(s) / uk.jj.torusgallery.core.PdfInk.SCALE

        override fun room(s: String, size: Float, bold: Boolean, maxWidth: Float): Int {
            val n = paint(size, bold).breakText(s, true, maxWidth * uk.jj.torusgallery.core.PdfInk.SCALE, null)
            return if (n in 1 until s.length && s[n].isLowSurrogate()) n - 1 else n
        }

        override fun draw(s: String, size: Float, bold: Boolean, grey: Boolean): PdfImage? {
            val k = uk.jj.torusgallery.core.PdfInk.SCALE
            val p = paint(size, bold)
            p.color = if (grey) android.graphics.Color.rgb(107, 107, 107) else android.graphics.Color.rgb(26, 26, 26)
            val w = Math.ceil(p.measureText(s).toDouble()).toInt().coerceIn(1, 6000)
            val h = Math.ceil((size * k * (1.1f + uk.jj.torusgallery.core.PdfInk.BELOW)).toDouble()).toInt()
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            return try {
                val c = android.graphics.Canvas(bmp)
                c.drawColor(android.graphics.Color.WHITE)
                c.drawText(s, 0f, h - size * k * uk.jj.torusgallery.core.PdfInk.BELOW, p)
                val bytes = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 92, bytes)
                PdfImage(bytes.toByteArray(), w, h)
            } finally {
                bmp.recycle()
            }
        }
    }

    /**
     * Makes a photo report: A4, two photos to a page, each with its name,
     * date, tags and note. Videos are left out. Saved in Documents/Torus Gallery.
     * Returns the PDF, or null if it could not be written.
     */
    fun pdf(title: String, items: List<MediaItem>, progress: (Int) -> Unit): File? {
        val photos = items.filter { !it.isVideo }.sortedBy { it.time }
        if (photos.isEmpty()) return null
        val entries = photos.map { m ->
            val meta = Meta.of(m.path)
            val stars = if (meta.rating > 0) listOf("${meta.rating}/5 stars") else emptyList()
            PdfEntry(m.name, niceDate(m.time), meta.tags + stars, meta.note)
        }
        val day = SimpleDateFormat("d MMM yyyy", Locale.UK)
        val first = day.format(Date(photos.first().time))
        val last = day.format(Date(photos.last().time))
        val subtitle = listOf(
            if (photos.size == 1) "1 photo" else "${photos.size} photos",
            if (first == last) first else "$first – $last",
            "Report made " + niceDate(System.currentTimeMillis()),
        ).joinToString("  ·  ")
        val dir = Store.exportDir
        dir.mkdirs()
        val out = uniqueIn(dir, Naming.filePrefix(title) + "_report_" + fileStamp() + ".pdf")
        return try {
            BufferedOutputStream(FileOutputStream(out)).use { os ->
                PdfWriter(os).write(title, subtitle, entries, PhoneInk) { i ->
                    progress(i + 1)
                    val bmp = loadScaled(photos[i].file, 1600) ?: return@write null
                    val bytes = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, 82, bytes)
                    val img = PdfImage(bytes.toByteArray(), bmp.width, bmp.height)
                    bmp.recycle()
                    img
                }
            }
            out
        } catch (e: Throwable) {
            out.delete()
            null
        }
    }

    /**
     * Zips [items] as they are, each under its album's name, with a notes.csv
     * listing every file's date, tags, note and stars. Saved in
     * Documents/Torus Gallery. Returns the zip, or null if it could not be written.
     */
    fun zip(title: String, items: List<MediaItem>, progress: (Int) -> Unit): File? {
        if (items.isEmpty()) return null
        val dir = Store.exportDir
        dir.mkdirs()
        val out = uniqueIn(dir, Naming.filePrefix(title) + "_" + fileStamp() + ".zip")
        val oneAlbum = items.map { it.dir }.toSet().size == 1
        return try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(out))).use { zos ->
                // Photos and videos are already squeezed; storing them as they are is much quicker.
                zos.setLevel(Deflater.NO_COMPRESSION)
                val csv = StringBuilder()
                csv.append(Tags.csvLine(listOf("File", "Album", "Date", "Tags", "Note", "Stars"))).append("\r\n")
                val buf = ByteArray(1 shl 16)
                val used = HashSet<String>()
                for ((i, m) in items.sortedBy { it.time }.withIndex()) {
                    progress(i + 1)
                    val folder = if (oneAlbum) "" else m.album + "/"
                    val name = folder + Naming.uniqueName(m.name) { (folder + it).lowercase() in used }
                    used.add(name.lowercase())
                    val meta = Meta.of(m.path)
                    csv.append(
                        Tags.csvLine(
                            listOf(name.substringAfterLast('/'), m.album, niceDate(m.time), meta.tags.joinToString("; "), meta.note, if (meta.rating > 0) meta.rating.toString() else "")
                        )
                    ).append("\r\n")
                    val e = ZipEntry(name)
                    e.time = m.file.lastModified()
                    zos.putNextEntry(e)
                    m.file.inputStream().use { input ->
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            zos.write(buf, 0, n)
                        }
                    }
                    zos.closeEntry()
                }
                zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                zos.putNextEntry(ZipEntry("notes.csv"))
                // The mark at the start makes Excel read accented letters properly.
                zos.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                zos.write(csv.toString().toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            out
        } catch (e: Throwable) {
            out.delete()
            null
        }
    }
}
