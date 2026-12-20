// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.content.Context
import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

/**
 * Reads the words in a picture and names the things in it, using Google's
 * ML Kit. Both of its models are carried inside the app and run on the phone:
 * nothing is downloaded, and Torus Gallery has no internet access to send anything
 * with. It reads Latin-alphabet text (English and most European languages)
 * and knows about four hundred everyday things, in English.
 */
class MlReader(@Suppress("UNUSED_PARAMETER") ctx: Context) : PictureReader {
    private val text = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val labels = ImageLabeling.getClient(
        ImageLabelerOptions.Builder().setConfidenceThreshold(0.65f).build()
    )

    override fun read(picture: Bitmap, rotation: Int): Pair<String, List<String>> {
        val image = InputImage.fromBitmap(picture, rotation)
        val words = Tasks.await(text.process(image), 30, TimeUnit.SECONDS).text
        val things = Tasks.await(labels.process(image), 30, TimeUnit.SECONDS).map { it.text }
        return words to things
    }
}
