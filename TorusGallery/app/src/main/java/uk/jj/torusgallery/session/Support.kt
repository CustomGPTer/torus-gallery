// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.session

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.Process
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import uk.jj.torusgallery.ShootActivity
import uk.jj.torusgallery.SwitchAlbumActivity
import uk.jj.torusgallery.core.ForegroundRule.Kind

/** What the screens show about the running session. */
data class SessionUi(
    val active: Boolean = false,
    val finishing: Boolean = false,
    val folderRel: String = "",
    val detected: Int = 0,
    val filed: Int = 0,
)

/** How the last session went. */
class SessionResult(
    val at: Long,
    val filed: Int,
    val failed: Int,
    /** Folder path -> number of shots filed there. */
    val folders: Map<String, Int>,
    /** Filed, but still holding hidden details that should have come out. */
    val unclean: List<String> = emptyList(),
)

object SessionBus {
    val state = MutableStateFlow(SessionUi())
    val lastResult = MutableStateFlow<SessionResult?>(null)

    /** True while Torus Gallery's own main screen is on screen. */
    @Volatile var mainResumed = false
}

/** The three permissions Torus Gallery uses, and how to open their settings pages. */
object Perms {
    /** "All files access" - needed to move photos out of the Camera folder. */
    fun allFiles(): Boolean = Environment.isExternalStorageManager()

    /** "Usage access" - lets Torus Gallery see when the camera closes. */
    fun usage(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java) ?: return false
        return ops.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName
        ) == AppOpsManager.MODE_ALLOWED
    }

    /**
     * Whether Android is holding back "restricted settings" for this app. An
     * app installed from a download rather than a store cannot be given usage
     * access until its owner picks "Allow restricted settings" on the app's
     * own page in Settings. True when held back, false when allowed, null when
     * this phone does not say.
     */
    fun restricted(ctx: Context): Boolean? = try {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        when (ops?.unsafeCheckOpNoThrow("android:access_restricted_settings", Process.myUid(), ctx.packageName)) {
            AppOpsManager.MODE_ALLOWED -> false
            AppOpsManager.MODE_ERRORED, AppOpsManager.MODE_IGNORED -> true
            else -> null
        }
    } catch (e: Exception) {
        null
    }

    /** Torus Gallery's own page in the phone's Settings (where "Allow restricted settings" lives). */
    fun openAppPage(ctx: Context) {
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }

    fun notifications(ctx: Context): Boolean =
        NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    fun openAllFiles(ctx: Context) {
        val pkg = Uri.parse("package:" + ctx.packageName)
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
            }
        }
    }

    fun openUsage(ctx: Context) {
        val pkg = Uri.parse("package:" + ctx.packageName)
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
            }
        }
    }

    fun openNotificationSettings(ctx: Context) {
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }
}

/** Opens the phone's own camera app - the full camera with every mode. */
object CameraLauncher {
    const val SAMSUNG = "com.sec.android.app.camera"

    private fun installed(ctx: Context, pkg: String): Boolean =
        try {
            ctx.packageManager.getPackageInfo(pkg, 0)
            true
        } catch (e: Exception) {
            false
        }

    /** The package name of the camera that will be opened, if it can be worked out. */
    fun cameraPackage(ctx: Context): String? {
        if (installed(ctx, SAMSUNG)) return SAMSUNG
        val i = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        return i.resolveActivity(ctx.packageManager)?.packageName
    }

    /** Whether there is a camera app to open at all. */
    fun available(ctx: Context): Boolean = cameraPackage(ctx) != null

    fun launch(ctx: Context): Boolean {
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        val attempts = ArrayList<Intent>()
        if (installed(ctx, SAMSUNG)) {
            attempts.add(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).setPackage(SAMSUNG))
            ctx.packageManager.getLaunchIntentForPackage(SAMSUNG)?.let { attempts.add(it) }
        }
        attempts.add(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
        for (i in attempts) {
            try {
                ctx.startActivity(i.addFlags(flags))
                return true
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        return false
    }
}

/** Reads which app is on screen, using the phone's "Usage access" record. */
class ForegroundWatcher(private val ctx: Context, private val cameraPkg: String?) {
    private val usm = ctx.getSystemService(UsageStatsManager::class.java)
    private var from = System.currentTimeMillis() - 1500
    private var frontPkg: String? = null
    private var frontCls: String? = null

    fun poll(now: Long): Kind? {
        try {
            val events = usm?.queryEvents(from, now + 1000)
            if (events != null) {
                val e = UsageEvents.Event()
                var last = -1L
                while (events.hasNextEvent()) {
                    events.getNextEvent(e)
                    if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                        frontPkg = e.packageName
                        frontCls = e.className
                    }
                    if (e.timeStamp > last) last = e.timeStamp
                }
                if (last >= 0) from = last + 1
            }
        } catch (_: Exception) {
        }
        return kindOf(frontPkg, frontCls)
    }

    private fun kindOf(pkg: String?, cls: String?): Kind? = when {
        pkg == null -> null
        pkg == cameraPkg || pkg in CAMERA_FAMILY -> Kind.CAMERA
        pkg == ctx.packageName && cls == SwitchAlbumActivity::class.java.name -> Kind.CAMERA
        pkg == ctx.packageName && cls == ShootActivity::class.java.name -> Kind.NEUTRAL
        pkg in NEUTRAL -> Kind.NEUTRAL
        else -> Kind.OTHER
    }

    companion object {
        /** The camera, Expert RAW, and the Gallery preview the camera opens. */
        val CAMERA_FAMILY = setOf(
            CameraLauncher.SAMSUNG,
            "com.samsung.android.app.galaxyraw",
            "com.sec.android.gallery3d",
        )

        /** System pop-ups that can sit over the camera without it having closed. */
        val NEUTRAL = setOf(
            "android",
            "com.android.systemui",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.samsung.android.permissioncontroller",
        )
    }
}
