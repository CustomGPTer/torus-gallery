// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui;

import android.os.Environment;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowEnvironment;

/** For the screen tests: a phone on which "All files access" has been switched on for Torus Gallery. */
@Implements(Environment.class)
public class AllFilesEnvironment extends ShadowEnvironment {
    @Implementation
    protected static boolean isExternalStorageManager() {
        return true;
    }
}
