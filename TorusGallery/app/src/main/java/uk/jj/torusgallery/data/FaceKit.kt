// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import uk.jj.torusgallery.core.FaceMath
import java.nio.FloatBuffer
import java.util.concurrent.TimeUnit

/** One face found in a picture: where it is, its five points (null if any is missing), open eyes and smile (0 to 1, or -1 unknown). */
class FoundFace(val box: RectF, val points: FloatArray?, val eyes: Float, val smile: Float)

/** Finds faces in a picture. The real one is ML Kit's; the tests use a stand-in. */
interface FaceFinder {
    fun find(picture: Bitmap): List<FoundFace>
    fun close() {}
}

/** Turns a lined-up 112 x 112 face (RGB, 0 to 255, by plane) into the 128 numbers that describe it. */
interface FaceEmbedder {
    fun embed(rgb: FloatArray): FloatArray
    fun close() {}
}

/**
 * Google's ML Kit face finder, carried inside the app and run on the phone. It finds faces with their eyes,
 * nose and mouth corners, and says how open the eyes are and how much the face is smiling. It does not
 * recognise anyone: that is the recogniser's job, below.
 */
class MlFaceFinder : FaceFinder {
    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.06f)
            .build()
    )

    override fun find(picture: Bitmap): List<FoundFace> {
        val faces = Tasks.await(detector.process(InputImage.fromBitmap(picture, 0)), 30, TimeUnit.SECONDS)
        return faces.map { f ->
            fun p(type: Int): FloatArray? = f.getLandmark(type)?.position?.let { floatArrayOf(it.x, it.y) }
            val le = p(FaceLandmark.LEFT_EYE); val re = p(FaceLandmark.RIGHT_EYE); val nose = p(FaceLandmark.NOSE_BASE)
            val ml = p(FaceLandmark.MOUTH_LEFT); val mr = p(FaceLandmark.MOUTH_RIGHT)
            val pts = if (le != null && re != null && nose != null && ml != null && mr != null) FaceMath.ordered(le, re, nose, ml, mr) else null
            val l = f.leftEyeOpenProbability; val r = f.rightEyeOpenProbability
            val eyes = if (l != null && r != null) minOf(l, r) else -1f
            FoundFace(RectF(f.boundingBox), pts, eyes, f.smilingProbability ?: -1f)
        }
    }

    override fun close() = detector.close()
}

/**
 * The face recogniser: SFace (from OpenCV's model zoo, Apache 2.0), run by ONNX Runtime (MIT) on the phone.
 * The model file is inside the app (assets/faces). Nothing is downloaded and nothing leaves the phone.
 */
class OnnxEmbedder(ctx: Context) : FaceEmbedder {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(
        ctx.assets.open(MODEL).use { it.readBytes() },
        OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) },
    )

    override fun embed(rgb: FloatArray): FloatArray {
        OnnxTensor.createTensor(env, FloatBuffer.wrap(rgb), longArrayOf(1, 3, FaceMath.SIZE.toLong(), FaceMath.SIZE.toLong())).use { t ->
            session.run(mapOf(INPUT to t)).use { out ->
                @Suppress("UNCHECKED_CAST")
                return (out[0].value as Array<FloatArray>)[0]
            }
        }
    }

    override fun close() = session.close()

    companion object {
        const val MODEL = "faces/sface.onnx"
        private const val INPUT = "data"
    }
}
