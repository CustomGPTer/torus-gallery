// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The ways a set of photos can be renamed at once. The file type ending is added afterwards. */
enum class RenameStyle(val title: String, val example: String, val needsName: Boolean) {
    NUMBERED("Name and number", "Site visit 001", true),
    DATE_NAME("Date, name and number", "2026-12-17 Site visit 001", true),
    DATE_TIME("Date and time taken", "2026-12-17 14.32.05", false);

    /**
     * The new name (without the ending) for the [index]th photo of the set (counting from 1), taken at
     * [takenMs]. Two photos taken in the same second get " 2", " 3" and so on from the caller.
     */
    fun name(base: String, index: Int, digits: Int, takenMs: Long): String {
        val n = index.toString().padStart(digits, '0')
        return when (this) {
            NUMBERED -> "$base $n"
            DATE_NAME -> "${day(takenMs)} $base $n"
            DATE_TIME -> SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.UK).format(Date(takenMs))
        }
    }

    private fun day(ms: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.UK).format(Date(ms))
}
