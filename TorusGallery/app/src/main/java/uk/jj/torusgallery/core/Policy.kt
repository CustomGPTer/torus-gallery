// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

/**
 * The kinds of information a photo or video can carry besides the picture.
 * Each has one bit, so a file's contents fit in a single number.
 */
object Cat {
    const val LOCATION = 1
    const val DATE = 1 shl 1
    const val DEVICE = 1 shl 2
    const val SETTINGS = 1 shl 3
    const val THUMBNAIL = 1 shl 4
    const val SAMSUNG = 1 shl 5
    const val MOTION = 1 shl 6
    /** Comments, captions, XMP, IPTC, other apps' data. Never allowed to stay. */
    const val OTHER = 1 shl 7
    const val ROTATION = 1 shl 8
    const val COLOUR = 1 shl 9

    val ALL = listOf(LOCATION, DATE, DEVICE, SETTINGS, THUMBNAIL, SAMSUNG, MOTION, OTHER, ROTATION, COLOUR)

    fun label(cat: Int): String = when (cat) {
        LOCATION -> "Location"
        DATE -> "Date and time"
        DEVICE -> "Phone make and model"
        SETTINGS -> "Camera settings"
        THUMBNAIL -> "Thumbnail"
        SAMSUNG -> "Samsung extras"
        MOTION -> "Motion photo clip"
        OTHER -> "Comments and other data"
        ROTATION -> "Which way up"
        COLOUR -> "Colour profile"
        else -> "Other"
    }
}

/** What is allowed to stay in a file. Everything else is taken out. */
data class Policy(
    val location: Boolean = false,
    val date: Boolean = false,
    val device: Boolean = false,
    val settings: Boolean = false,
    val thumbnail: Boolean = false,
    val samsung: Boolean = false,
    val motion: Boolean = false,
    val rotation: Boolean = true,
    val colour: Boolean = true,
) {
    /** The allowed kinds as one number. */
    val mask: Int
        get() = (if (location) Cat.LOCATION else 0) or
            (if (date) Cat.DATE else 0) or
            (if (device) Cat.DEVICE else 0) or
            (if (settings) Cat.SETTINGS else 0) or
            (if (thumbnail) Cat.THUMBNAIL else 0) or
            (if (samsung) Cat.SAMSUNG else 0) or
            (if (motion) Cat.MOTION else 0) or
            (if (rotation) Cat.ROTATION else 0) or
            (if (colour) Cat.COLOUR else 0)

    /** True when a file holding [cats] has nothing in it that is not allowed. */
    fun permits(cats: Int): Boolean = cats and mask.inv() == 0

    companion object {
        /** Nothing at all is kept, not even rotation or colour. */
        val NOTHING = Policy(rotation = false, colour = false)
    }
}

/** One thing found in a file, for the "what is in this file" list. */
class Finding(val cat: Int, val detail: String)

/** What a look inside a file found. */
class Report(
    /** False when this kind of file cannot be read by Torus Gallery (RAW, GIF and so on). */
    val supported: Boolean,
    /** Every kind of information present, as [Cat] bits. */
    val cats: Int,
    val findings: List<Finding>,
    /** True when the whole file was read; false when the look stopped early. */
    val complete: Boolean = true,
) {
    fun safeUnder(p: Policy): Boolean = supported && complete && p.permits(cats)

    companion object {
        val UNSUPPORTED = Report(false, 0, emptyList())
    }
}

/** Thrown when a file is not what its name says, or is damaged. The file is then left alone. */
open class BadFile(msg: String) : Exception(msg)

/** A kind of file Torus Gallery does not clean at all (RAW, GIF and so on). */
class UnsupportedKind : BadFile("This kind of file cannot be cleaned.")
