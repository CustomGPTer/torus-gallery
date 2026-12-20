// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.graphics.Bitmap
import android.graphics.RectF
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import uk.jj.torusgallery.core.Plates
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/** A line of text read in a picture, with where it is in the picture's pixels. */
class ReadLine(val text: String, val box: RectF)

/**
 * Finds what should be blurred before a photo is shared: faces, and number plates. Both are found on the
 * phone by the same engines as the rest of the app; nothing is sent anywhere. The boxes found are only a
 * start: they are shown in the editor's Blur tool, where any can be taken off and more added by hand.
 */
object Redact {
    /** Who finds faces and reads lines. Swapped for stand-ins in the tests. */
    var faces: (Bitmap) -> List<RectF> = ::mlFaces
    var lines: (Bitmap) -> List<ReadLine> = ::mlLines

    private fun mlFaces(picture: Bitmap): List<RectF> {
        val detector = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setMinFaceSize(0.03f)
                .build()
        )
        try {
            return Tasks.await(detector.process(InputImage.fromBitmap(picture, 0)), 30, TimeUnit.SECONDS).map { RectF(it.boundingBox) }
        } finally {
            detector.close()
        }
    }

    private fun mlLines(picture: Bitmap): List<ReadLine> {
        val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val read = Tasks.await(reader.process(InputImage.fromBitmap(picture, 0)), 30, TimeUnit.SECONDS)
            val out = ArrayList<ReadLine>()
            for (block in read.textBlocks) {
                for (line in block.lines) {
                    val b = line.boundingBox ?: continue
                    out.add(ReadLine(line.text, RectF(b)))
                }
                // A plate is sometimes read as one block of two lines (older plates, or a motorbike's).
                val bb = block.boundingBox
                if (block.lines.size == 2 && bb != null) out.add(ReadLine(block.lines.joinToString("") { it.text }, RectF(bb)))
            }
            return out
        } finally {
            reader.close()
        }
    }

    /** Faces in [picture], as boxes in fractions of it, made a little bigger so hair and chin are covered too. */
    fun findFaces(picture: Bitmap): List<Box> = faces(picture).map { grow(it, 0.22f, picture) }

    /** Number plates in [picture], as boxes in fractions of it. */
    fun findPlates(picture: Bitmap): List<Box> =
        lines(picture).filter { Plates.looksLike(it.text, it.box.width(), it.box.height()) }.map { grow(it.box, 0.15f, picture) }

    private fun grow(r: RectF, by: Float, p: Bitmap): Box {
        val dx = r.width() * by
        val dy = r.height() * by
        val w = p.width.toFloat()
        val h = p.height.toFloat()
        return Box(
            max(0f, (r.left - dx) / w), max(0f, (r.top - dy) / h),
            min(1f, (r.right + dx) / w), min(1f, (r.bottom + dy) / h),
        )
    }

    /** Boxes from [found] that are not already mostly covered by one of [have], so pressing Find twice adds nothing twice. */
    fun fresh(have: List<Box>, found: List<Box>): List<Box> = found.filter { f ->
        have.none { h ->
            val iw = min(f.r, h.r) - max(f.l, h.l)
            val ih = min(f.b, h.b) - max(f.t, h.t)
            iw > 0f && ih > 0f && iw * ih > 0.6f * f.w * f.h
        }
    }
}
