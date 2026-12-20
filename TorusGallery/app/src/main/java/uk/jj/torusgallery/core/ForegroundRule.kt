// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.core

/**
 * Decides when a session is over, from which app is on screen.
 * Pure Kotlin so the rule can be unit tested.
 *
 * The session lasts while the camera (or something the camera opens, such as
 * its picture preview) is on screen. It ends when any other app has been on
 * screen for [awayMs], when the screen has been off for [screenOffMs], or if
 * the camera never appeared within [launchMs] of starting.
 */
class ForegroundRule(
    private val start: Long,
    private val awayMs: Long = 2500,
    private val screenOffMs: Long = 60_000,
    private val launchMs: Long = 20_000,
    private val maxMs: Long = 3 * 60 * 60 * 1000L,
) {
    enum class Kind { CAMERA, NEUTRAL, OTHER }
    enum class End { NONE, CAMERA_CLOSED, SCREEN_OFF, CAMERA_NEVER_OPENED, TOO_LONG }

    var cameraSeen = false
        private set
    private var awaySince = -1L
    private var offSince = -1L

    /**
     * [front] is the kind of app now on screen, or null if not known yet.
     * [screenOn] is whether the phone's screen is on.
     */
    fun check(front: Kind?, screenOn: Boolean, now: Long): End {
        if (now - start >= maxMs) return End.TOO_LONG

        if (!screenOn) {
            if (offSince < 0) offSince = now
            if (now - offSince >= screenOffMs) return End.SCREEN_OFF
            return End.NONE
        }
        offSince = -1

        if (!cameraSeen) {
            if (front == Kind.CAMERA) {
                cameraSeen = true
                return End.NONE
            }
            return if (now - start >= launchMs) End.CAMERA_NEVER_OPENED else End.NONE
        }

        when (front) {
            Kind.CAMERA -> awaySince = -1
            Kind.OTHER -> {
                if (awaySince < 0) awaySince = now
                if (now - awaySince >= awayMs) return End.CAMERA_CLOSED
            }
            Kind.NEUTRAL, null -> { /* a system pop-up over the camera: no change */ }
        }
        return End.NONE
    }
}
