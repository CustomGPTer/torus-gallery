// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.session

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.R
import uk.jj.torusgallery.ShootTileService
import uk.jj.torusgallery.SwitchAlbumActivity
import uk.jj.torusgallery.core.FileStat
import uk.jj.torusgallery.core.ForegroundRule
import uk.jj.torusgallery.core.ForegroundRule.End
import uk.jj.torusgallery.core.ForegroundRule.Kind
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.core.SessionTracker
import uk.jj.torusgallery.core.Tracked
import uk.jj.torusgallery.data.AutoStamp
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Store
import uk.jj.torusgallery.data.Work
import uk.jj.torusgallery.ui.MainActivity
import java.io.File

/**
 * Runs while a session is on. It watches the camera's save folder for new
 * shots, notices when the camera closes, then moves the shots into the chosen
 * album (printing the date on them and taking out their hidden information
 * first, if those switches are on). It shows a notification the whole time,
 * as Android requires.
 */
class SessionService : Service() {

    private class PendingStart(
        val folder: String,
        val time: Long,
        val snapshot: Map<String, Set<String>>,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    @Volatile private var target = ""
    @Volatile private var stopRequested = false
    @Volatile private var finishing = false
    @Volatile private var next: PendingStart? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val folder = intent.getStringExtra(EXTRA_FOLDER) ?: ""
                goForeground(runningNotification(folder.ifEmpty { target }, 0))
                if (folder.isEmpty()) {
                    if (job == null) shutDown()
                    return START_NOT_STICKY
                }
                // Note what is already in the camera folder right now, before
                // the camera opens, so only shots taken after this are filed.
                val ps = PendingStart(folder, System.currentTimeMillis(), snapshotNow())
                if (job != null) {
                    if (finishing) next = ps else switchTo(folder)
                } else {
                    launchLoop(ps)
                }
            }
            ACTION_SWITCH -> {
                val folder = intent.getStringExtra(EXTRA_FOLDER) ?: ""
                if (job != null && !finishing && folder.isNotEmpty()) switchTo(folder)
                else if (job == null) stopSelf()
            }
            ACTION_STOP -> {
                if (job != null) stopRequested = true else stopSelf()
            }
            else -> if (job == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun switchTo(folder: String) {
        target = folder
        Prefs.useShootDir(folder)
        val s = SessionBus.state.value
        SessionBus.state.value = s.copy(folderRel = folder)
        notify(runningNotification(folder, s.detected))
        refreshTile()
    }

    private fun goForeground(n: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, n)
            }
        } catch (e: Exception) {
            // Should not happen (a session is always started from something the
            // user tapped), but never crash the app over it.
        }
    }

    private fun shutDown() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun launchLoop(first: PendingStart) {
        job = scope.launch {
            var ps: PendingStart? = first
            while (ps != null) {
                try {
                    runSession(ps)
                } catch (e: Exception) {
                    Prefs.sessionEnded()
                }
                ps = withContext(Dispatchers.Main) {
                    val n = next
                    next = null
                    if (n == null) {
                        job = null
                        finishing = false
                        SessionBus.state.value = SessionUi()
                        refreshTile()
                        shutDown()
                    }
                    n
                }
            }
        }
    }

    // ---------------------------------------------------------------- session

    private suspend fun runSession(ps: PendingStart) {
        finishing = false
        stopRequested = false
        target = ps.folder
        Prefs.useShootDir(ps.folder)

        val tracker = SessionTracker(ps.time, SETTLE_MS, Prefs.includeVideo, ps.snapshot)
        val live = Prefs.fileWhen == Prefs.WHEN_LIVE
        val watcher = if (Perms.usage(this)) ForegroundWatcher(this, CameraLauncher.cameraPackage(this)) else null
        val rule = ForegroundRule(ps.time)
        val power = getSystemService(PowerManager::class.java)
        val counts = LinkedHashMap<String, Int>()
        val pairNames = HashMap<String, String>()

        Prefs.sessionBegan(ps.time, target)
        SessionBus.state.value = SessionUi(active = true, folderRel = target)
        withContext(Dispatchers.Main) {
            notify(runningNotification(target, 0))
            refreshTile()
        }

        var lastDetect = ps.time
        var lastDetected = 0
        var shown = SessionUi()
        var beat = 0

        // ---- While the camera is open ----
        while (true) {
            val now = System.currentTimeMillis()
            scanDirs(tracker, now, null)
            if (tracker.detectedCount != lastDetected) {
                lastDetected = tracker.detectedCount
                lastDetect = now
            }
            if (live) fileAll(tracker.ready(now, photosOnly = true), tracker, pairNames, counts)

            if (stopRequested) break
            val front: Kind? = when {
                watcher != null -> watcher.poll(now)
                // No "Usage access": the best that can be known is whether
                // Torus Gallery's own screen is showing.
                now - ps.time < 3000 -> null
                SessionBus.mainResumed -> Kind.OTHER
                else -> Kind.CAMERA
            }
            val screenOn = power?.isInteractive ?: true
            if (rule.check(front, screenOn, now) != End.NONE) break
            if (watcher == null && now - lastDetect > NO_USAGE_IDLE_MS) break

            val ui = SessionUi(true, false, target, tracker.detectedCount, tracker.filedCount)
            if (ui != shown) {
                shown = ui
                SessionBus.state.value = ui
                notify(runningNotification(target, ui.detected))
            }
            if (++beat % 5 == 0) Prefs.sessionBeat(now, target)
            delay(POLL_MS)
        }

        // ---- The camera has closed: move everything across ----
        finishing = true
        val endAt = System.currentTimeMillis()
        SessionBus.state.value = SessionUi(true, true, target, tracker.detectedCount, tracker.filedCount)
        notify(finishingNotification(tracker.pendingCount))
        withContext(Dispatchers.Main) { refreshTile() }

        var doneAt = -1L
        var announced = false
        // Time spent moving and stamping, which does not count against the limit below.
        var worked = 0L
        // Stamping takes a second or two a photo: keep the phone awake until it is done,
        // even if the screen is switched off straight after the camera closes.
        val awake = if (AutoStamp.on || Prefs.cleanShots || Prefs.cleanAlbums.isNotEmpty()) try {
            power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "torusgallery:filing")?.apply {
                setReferenceCounted(false)
                acquire(AWAKE_MAX_MS)
            }
        } catch (_: Exception) {
            null
        } else null
        try {
            while (true) {
                val now = System.currentTimeMillis()
                val nx = next
                if (nx != null && tracker.acceptNew) {
                    // Another session is waiting. Take only what was already saved
                    // when it was asked for; anything later belongs to that one.
                    scanDirs(tracker, now, nx.snapshot)
                    tracker.acceptNew = false
                } else {
                    // A shot taken just before closing can land a moment later.
                    if (tracker.acceptNew && now - endAt >= TAIL_MS) tracker.acceptNew = false
                    scanDirs(tracker, now, null)
                }
                fileAll(tracker.ready(now), tracker, pairNames, counts)
                worked += System.currentTimeMillis() - now

                if (tracker.pendingCount == 0 && !tracker.acceptNew) {
                    if (doneAt < 0) doneAt = now
                    if (!announced) {
                        announced = true
                        announce(tracker, counts)
                    }
                    // Stay a little longer in case the camera writes its finished
                    // version of a photo after we moved the first one.
                    if (nx != null || now - doneAt >= GRACE_MS) break
                } else {
                    doneAt = -1
                    if (announced) announced = false
                    notify(finishingNotification(tracker.pendingCount))
                }
                if (now - endAt - worked > MAX_FINISH_MS) break
                delay(500)
            }
        } finally {
            try {
                if (awake?.isHeld == true) awake.release()
            } catch (_: Exception) {
            }
        }
        if (!announced) announce(tracker, counts)
        Prefs.sessionEnded()
    }

    private fun announce(tracker: SessionTracker, counts: Map<String, Int>) {
        val filed = counts.values.sum()
        val failed = tracker.failed.size
        SessionBus.lastResult.value =
            SessionResult(System.currentTimeMillis(), filed, failed, LinkedHashMap(counts))
        SessionBus.state.value = SessionUi()
        Prefs.sessionEnded()
        Prefs.bump()
        notify(finishingNotification(0))
        val nm = getSystemService(NotificationManager::class.java)
        if (filed > 0 || failed > 0) nm?.notify(SUMMARY_ID, summaryNotification(filed, failed, counts))
        Library.refresh(this)
    }

    // ------------------------------------------------------------ file system

    private fun snapshotNow(): Map<String, Set<String>> {
        val out = HashMap<String, Set<String>>()
        for (d in Store.cameraDirs) {
            val names = try { d.list() } catch (e: Exception) { null }
            if (names != null) out[d.absolutePath] = names.toHashSet()
        }
        return out
    }

    /** [only] limits the look to names in that list (used when handing over to a new session). */
    private fun scanDirs(tracker: SessionTracker, now: Long, only: Map<String, Set<String>>?) {
        for (d in Store.cameraDirs) {
            val listed = try { d.list() } catch (e: Exception) { null } ?: continue
            val path = d.absolutePath
            val names: Collection<String> =
                if (only == null) listed.asList()
                else {
                    val allow = only[path] ?: emptySet()
                    listed.filter { it in allow }
                }
            tracker.observe(path, names, { n ->
                val f = File(d, n)
                if (f.isFile) FileStat(f.length(), f.lastModified()) else null
            }, now, target)
        }
    }

    private fun fileAll(
        ready: List<Tracked>,
        tracker: SessionTracker,
        pairNames: HashMap<String, String>,
        counts: MutableMap<String, Int>,
    ) {
        if (ready.isEmpty()) return
        for (t in ready) fileOne(t, tracker, pairNames, counts)
        Prefs.bump()
    }

    private fun fileOne(
        t: Tracked,
        tracker: SessionTracker,
        pairNames: HashMap<String, String>,
        counts: MutableMap<String, Int>,
    ) {
        val src = File(t.dir, t.name)
        if (!src.exists()) {
            t.pending = false
            return
        }
        val first = t.filedAs == null

        // Shooting into the Camera album itself: nothing to move, but the shot
        // is still stamped and cleaned where it sits if those switches are on.
        if (t.targetRel == t.dir) {
            finish(src, t.targetRel)
            tracker.markDoneInPlace(t, FileStat(src.length(), src.lastModified()))
            if (first) counts[t.targetRel] = (counts[t.targetRel] ?: 0) + 1
            return
        }

        val earlier = t.filedAs
        val dest: File
        if (earlier != null) {
            // The camera saved its finished version under the same name:
            // it replaces the one filed a moment ago.
            dest = File(earlier)
            if (dest.exists()) dest.delete()
        } else {
            dest = Store.filedDest(t.dir, t.name, t.mtime, t.targetRel, pairNames)
        }

        if (Store.moveFile(src, dest)) {
            tracker.markFiled(t, dest.absolutePath)
            finish(dest, t.targetRel)
            Store.scan(this, listOf(src, dest))
            if (first) counts[t.targetRel] = (counts[t.targetRel] ?: 0) + 1
        } else {
            tracker.markFailed(t)
        }
    }

    /**
     * What happens to a shot once it is where it belongs. The date and time
     * (and place) are printed on first, while the photo still knows them;
     * then its hidden information is taken out, if that is switched on.
     */
    private fun finish(file: File, targetDir: String) {
        AutoStamp.apply(this, file)
        if (Prefs.cleansInto(targetDir)) {
            try {
                Work.inPlace(this, file)
            } catch (_: Throwable) {
            }
        }
    }

    // ---------------------------------------------------------- notifications

    private fun notify(n: Notification) {
        try {
            getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, n)
        } catch (_: Exception) {
        }
    }

    private fun refreshTile() {
        try {
            TileService.requestListeningState(this, ComponentName(this, ShootTileService::class.java))
        } catch (_: Exception) {
        }
    }

    private fun runningNotification(folder: String, detected: Int): Notification {
        val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val stop = PendingIntent.getService(
            this, 1, Intent(this, SessionService::class.java).setAction(ACTION_STOP), immutable
        )
        val switch = PendingIntent.getActivity(
            this, 2,
            Intent(this, SwitchAlbumActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            immutable
        )
        val name = Naming.leaf(folder).ifEmpty { "your album" }
        val text = when (detected) {
            0 -> if (Prefs.fileWhen == Prefs.WHEN_LIVE) "Shots go here as you take them." else "Shots go here when the camera closes."
            1 -> "1 shot taken."
            else -> "$detected shots taken."
        }
        return NotificationCompat.Builder(this, CH_SESSION)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Shooting into $name")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop", stop)
            .addAction(0, "Switch album", switch)
            .build()
    }

    private fun finishingNotification(pending: Int): Notification {
        val text = when {
            pending <= 0 -> "Finishing up."
            pending == 1 -> "Finishing 1 shot."
            else -> "Finishing $pending shots."
        }
        return NotificationCompat.Builder(this, CH_SESSION)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Torus Gallery")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .build()
    }

    private fun summaryNotification(filed: Int, failed: Int, counts: Map<String, Int>): Notification {
        val first = counts.keys.firstOrNull() ?: ""
        val open = PendingIntent.getActivity(
            this, 3,
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_ALBUM, first)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val shots = if (filed == 1) "1 shot" else "$filed shots"
        val title = when {
            filed == 0 -> "No shots were filed"
            counts.size == 1 -> "$shots in ${Naming.leaf(first)}"
            else -> "$shots in ${counts.size} albums"
        }
        val b = NotificationCompat.Builder(this, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setAutoCancel(true)
            .setContentIntent(open)
        if (failed > 0) {
            val msg = (if (failed == 1) "1 shot" else "$failed shots") +
                " could not be moved and ${if (failed == 1) "is" else "are"} still in the Camera album."
            b.setContentText(msg).setStyle(NotificationCompat.BigTextStyle().bigText(msg))
        } else {
            b.setContentText("Tap to open the album.")
        }
        return b.build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "uk.jj.torusgallery.action.START"
        const val ACTION_STOP = "uk.jj.torusgallery.action.STOP"
        const val ACTION_SWITCH = "uk.jj.torusgallery.action.SWITCH"
        const val EXTRA_FOLDER = "folder"

        const val CH_SESSION = "session"
        const val CH_DONE = "done"
        const val NOTIF_ID = 1
        const val SUMMARY_ID = 2

        /** How often the camera folder is checked. */
        const val POLL_MS = 1000L
        /** A shot is moved once it has not changed for this long. */
        const val SETTLE_MS = 3000L
        /** After the camera closes, new shots are still taken on for this long. */
        const val TAIL_MS = 2500L
        /** After everything is moved, watch this long for the camera's finished versions. */
        const val GRACE_MS = 12_000L
        const val MAX_FINISH_MS = 120_000L
        /** The longest the phone is kept awake to finish stamping a session's photos. */
        const val AWAKE_MAX_MS = 15 * 60 * 1000L
        const val NO_USAGE_IDLE_MS = 10 * 60 * 1000L

        fun createChannels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CH_SESSION, "Shooting", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while Torus Gallery is filing what the camera takes."
                    setShowBadge(false)
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_DONE, "Shots filed", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Tells you how many shots were filed and where."
                    setShowBadge(false)
                }
            )
        }

        /** Starts a session filing to [folder]. Call from something the user tapped. */
        fun start(ctx: Context, folder: String) {
            ctx.startForegroundService(
                Intent(ctx, SessionService::class.java).setAction(ACTION_START).putExtra(EXTRA_FOLDER, folder)
            )
        }

        fun stop(ctx: Context) {
            if (!SessionBus.state.value.active) return
            try {
                ctx.startService(Intent(ctx, SessionService::class.java).setAction(ACTION_STOP))
            } catch (_: Exception) {
            }
        }

        fun switch(ctx: Context, folder: String) {
            if (!SessionBus.state.value.active) return
            try {
                ctx.startService(
                    Intent(ctx, SessionService::class.java).setAction(ACTION_SWITCH).putExtra(EXTRA_FOLDER, folder)
                )
            } catch (_: Exception) {
            }
        }
    }
}
