// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import uk.jj.torusgallery.data.Faces
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.session.Perms

/**
 * Looks for faces in the background, only while the phone is charging and the battery is not low.
 * Android runs it about once an hour while those hold, and stops it as soon as they do not.
 */
class FaceJob : JobService() {
    @Volatile private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        Prefs.init(this)
        if (!Prefs.faces || !Perms.allFiles()) return false
        stopped = false
        Thread {
            try {
                Faces.scan(this, Faces.listPhotos(this)) { stopped }
            } catch (_: Throwable) {
            }
            jobFinished(params, false)
        }.apply { name = "faces"; priority = Thread.MIN_PRIORITY }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stopped = true
        return true
    }

    companion object {
        private const val ID = 4107

        fun schedule(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            Prefs.init(ctx)
            if (!Prefs.faces) {
                js.cancel(ID)
                return
            }
            if (js.getPendingJob(ID) != null) return
            try {
                js.schedule(
                    JobInfo.Builder(ID, ComponentName(ctx, FaceJob::class.java))
                        .setRequiresCharging(true)
                        .setRequiresBatteryNotLow(true)
                        .setPeriodic(60 * 60 * 1000L)
                        .setPersisted(true)
                        .build()
                )
            } catch (_: Exception) {
            }
        }

        fun cancel(ctx: Context) {
            ctx.getSystemService(JobScheduler::class.java)?.cancel(ID)
        }
    }
}
