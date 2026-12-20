// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

/**
 * Whether a line of text read in a photo looks like a number plate, so it can be blurred before the photo
 * is shared. British plates of every age are matched by their pattern; other countries' by their look: a
 * short wide strip of letters and numbers together.
 */
object Plates {
    private val UK = listOf(
        Regex("^[A-Z]{2}[0-9]{2}[A-Z]{3}$"),        // AB12 CDE (2001 on)
        Regex("^[A-Z][0-9]{1,3}[A-Z]{3}$"),         // A123 BCD (1983 to 2001)
        Regex("^[A-Z]{3}[0-9]{1,3}[A-Z]$"),         // ABC 123D (1963 to 1983)
        Regex("^[A-Z]{1,3}[0-9]{1,4}$"),            // ABC 123 (older, and Northern Ireland)
        Regex("^[0-9]{1,4}[A-Z]{1,3}$"),            // 1234 AB
    )
    private val CLEAN = Regex("[\\s\\-·.]")

    /** The text with spaces and dashes taken out, in capitals. */
    fun cleaned(text: String): String = CLEAN.replace(text, "").uppercase()

    /**
     * [width] and [height] are the size of the line in the photo. A plate is always much wider than tall,
     * which keeps most other short words and numbers (prices, house numbers) out.
     */
    fun looksLike(text: String, width: Float, height: Float): Boolean {
        if (height <= 0f) return false
        val shape = width / height
        val t = cleaned(text)
        if (t.length < 4 || t.length > 9 || !t.all { it.isLetterOrDigit() && it.code < 128 }) return false
        val letters = t.count { it.isLetter() }
        val digits = t.count { it.isDigit() }
        if (letters == 0 || digits == 0) return false
        if (UK.any { it.matches(t) } || UK.any { it.matches(likelyMisread(t)) }) return shape in 1.8f..9f
        // Anywhere else: letters and at least two numbers, in a strip.
        return digits >= 2 && t.length >= 5 && shape in 2.2f..9f
    }

    /** The British plate shape with the reader's usual slips fixed: O read for 0 among the numbers, and so on. */
    private fun likelyMisread(t: String): String {
        if (t.length != 7) return t
        val c = t.toCharArray()
        for (i in intArrayOf(2, 3)) c[i] = when (c[i]) { 'O' -> '0'; 'I' -> '1'; 'S' -> '5'; 'B' -> '8'; else -> c[i] }
        for (i in intArrayOf(0, 1, 4, 5, 6)) c[i] = when (c[i]) { '0' -> 'O'; '1' -> 'I'; '5' -> 'S'; '8' -> 'B'; else -> c[i] }
        return String(c)
    }
}
