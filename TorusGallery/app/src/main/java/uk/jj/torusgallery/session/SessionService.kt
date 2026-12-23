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
    ) {
        /** Asked to stop, perhaps before it had even begun. */
        @Volatile var stopped = false
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    @Volatile private var target = ""
    /** Which album was in use from when, oldest first. */
    private val switches = ArrayList<Pair<Long, String>>()
    @Volatile private var current: PendingStart? = null
    @Volatile private var tracker: SessionTracker? = null
    /** Looking in the camera's folder and changing album never happen at once. */
    private val looking = Any()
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
                if (!goForeground(runningNotification(folder.ifEmpty { target }, 0))) {
                    // Without its notification the phone can end a session at any moment, so none is started.
                    if (folder.isNotEmpty()) toast("The phone would not let the session start. Shots will stay in the Camera album.")
                    if (job == null) stopSelf()
                    return START_NOT_STICKY
                }
                if (folder.isEmpty()) {
                    if (job == null) shutDown()
                    return START_NOT_STICKY
                }
                // Note what is already in the camera folder right now, before
                // the camera opens, so only shots taken after this are filed.
                val ps = PendingStart(folder, System.currentTimeMillis(), snapshotNow())
                if (job != null) {
                    if (finishing || current?.stopped == true) next = ps else switchTo(folder)
                } else {
                    current = ps
                    launchLoop(ps)
                }
            }
            ACTION_SWITCH -> {
                val folder = intent.getStringExtra(EXTRA_FOLDER) ?: ""
                if (job != null && !finishing && folder.isNotEmpty()) switchTo(folder)
                else if (job == null) stopSelf()
            }
            ACTION_STOP -> {
                // Every start asked for so far, even one that has not got going yet.
                current?.stopped = true
                next?.stopped = true
                if (job == null) stopSelf()
            }
            else -> if (job == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun switchTo(folder: String) {
        synchronized(looking) {
            val now = System.currentTimeMillis()
            // Whatever the camera has already saved belongs to the album in use until now.
            tracker?.let { if (it.acceptNew) scanDirs(it, now, null) }
            switches.add(now to folder)
            target = folder
        }
        Prefs.useShootDir(folder)
        val s = SessionBus.state.value
        SessionBus.state.value = s.copy(folderRel = folder)
        notify(runningNotification(folder, s.detected))
        refreshTile()
    }

    private fun toast(msg: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(applicationContext, msg, android.widget.Toast.LENGTH_LONG).show() }
    }

    /** False when the phone refused. */
    private fun goForeground(n: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, n)
            }
            true
        } catch (e: Exception) {
            // Should not happen (a session is always started from something the
            // user tapped), but never crash the app over it.
            false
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
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Its list of shots is kept, so they are offered again when the app is next opened.
                    tracker = null
                }
                ps = withContext(Dispatchers.Main) {
                    val n = next
                    next = null
                    current = n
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
        synchronized(looking) {
            target = ps.folder
            switches.clear()
            switches.add(0L to ps.folder)
        }
        Prefs.useShootDir(ps.folder)

        val tracker = SessionTracker(ps.time, SETTLE_MS, Prefs.includeVideo, ps.snapshot)
        val live = Prefs.fileWhen == Prefs.WHEN_LIVE
        var watcher = if (Perms.usage(this)) ForegroundWatcher(this, CameraLauncher.cameraPackage(this)) else null
        val rule = ForegroundRule(ps.time)
        val power = getSystemService(PowerManager::class.java)
        val counts = LinkedHashMap<String, Int>()
        val pairNames = HashMap<String, String>()
        // Shots an earlier session could not file are still on the list after this one.
        carried = Prefs.danglingSession()?.shots.orEmpty().filter { File(it.dir, it.name).exists() }
        unclean.clear()
        written = ""
        this.tracker = tracker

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
            synchronized(looking) { scanDirs(tracker, now, null) }
            remember(tracker)
            if (tracker.detectedCount != lastDetected) {
                lastDetected = tracker.detectedCount
                lastDetect = now
            }
            if (live) fileAll(tracker.ready(now, photosOnly = true), tracker, pairNames, counts)

            if (ps.stopped) break
            // Usage access taken away part way: what was seen last is no longer news, so it goes on as it would without it.
            if (watcher != null && !Perms.usage(this)) {
                watcher = null
                lastDetect = now
            }
            val front: Kind? = when {
                watcher != null -> watcher!!.poll(now)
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
                    synchronized(looking) { scanDirs(tracker, now, nx.snapshot) }
                    tracker.acceptNew = false
                } else {
                    // A shot taken just before closing can land a moment later.
                    if (tracker.acceptNew && now - endAt >= TAIL_MS) tracker.acceptNew = false
                    synchronized(looking) { scanDirs(tracker, now, null) }
                }
                remember(tracker)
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
        Prefs.sessionLeft(outstanding(tracker))
        this.tracker = null
    }

    private var carried: List<Prefs.Shot> = emptyList()
    private val unclean = ArrayList<String>()
    private var written = ""

    /** Everything not yet dealt with, this session's and any left over from before. */
    private fun outstanding(tracker: SessionTracker): List<Prefs.Shot> {
        val mine = tracker.all.filter { it.pending || it.gaveUp }.map { Prefs.Shot(it.dir, it.name, it.targetRel, it.size, it.mtime, tried = it.gaveUp) }
        val keys = mine.mapTo(HashSet()) { it.dir + "/" + it.name }
        return carried.filter { it.dir + "/" + it.name !in keys } + mine
    }

    /** Writes the list down when it has changed. */
    private fun remember(tracker: SessionTracker, moving: Pair<Tracked, File>? = null) {
        val list = outstanding(tracker).map { s ->
            if (moving != null && s.dir == moving.first.dir && s.name == moving.first.name) Prefs.Shot(s.dir, s.name, s.target, s.size, s.mtime, moving.second.path) else s
        }
        val now = list.joinToString("|") { "${it.dir}/${it.name}>${it.target}>${it.moved}:${it.size}:${it.mtime}" }
        if (now == written) return
        written = now
        Prefs.sessionShots(list)
    }

    private fun announce(tracker: SessionTracker, counts: Map<String, Int>) {
        val filed = counts.values.sum()
        // Files the camera never finished, or that would not move, are left where they are and said so.
        val failed = tracker.failed.size + tracker.unfinished.size
        SessionBus.lastResult.value =
            SessionResult(System.currentTimeMillis(), filed, failed, LinkedHashMap(counts), unclean.toList())
        if (unclean.isNotEmpty()) Prefs.unclean = Prefs.unclean + unclean
        SessionBus.state.value = SessionUi()
        Prefs.sessionLeft(outstanding(tracker))
        Prefs.bump()
        notify(finishingNotification(0))
        val nm = getSystemService(NotificationManager::class.java)
        if (filed > 0 || failed > 0) nm?.notify(SUMMARY_ID, summaryNotification(filed, failed, counts, unclean.size))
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
            }, now, target) { name, mtime ->
                val taken = takenAt(name, mtime)
                // The last album chosen before the shot was taken. Anything that cannot be told apart goes by when it was seen.
                switches.lastOrNull { it.first <= taken }?.second ?: target
            }
        }
    }

    /** When a shot was taken, from the date in its name (to the end of that second) or, failing that, its file date. */
    private fun takenAt(name: String, mtime: Long): Long = try {
        val stamp = Naming.stampFrom(name, -1L)
        val none = Naming.stampFrom("", -1L)
        val t = if (stamp == none) null else java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.UK).parse(stamp)?.time
        // A name that does not fit the file's own date (a copy, or an odd clock) is not trusted.
        if (t == null || kotlin.math.abs(mtime - t) > 6 * 60 * 60 * 1000L) mtime else minOf(t + 999, maxOf(mtime, t))
    } catch (_: Exception) {
        mtime
    }

    private fun fileAll(
        ready: List<Tracked>,
        tracker: SessionTracker,
        pairNames: HashMap<String, String>,
        counts: MutableMap<String, Int>,
    ) {
        if (ready.isEmpty()) return
        for (t in ready) fileOne(t, tracker, pairNames, counts)
        remember(tracker)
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
            finish(src, t.targetRel, stampToo = first)
            tracker.markDoneInPlace(t, FileStat(src.length(), src.lastModified()))
            if (first) counts[t.targetRel] = (counts[t.targetRel] ?: 0) + 1
            return
        }

        val earlier = t.filedAs?.let { File(it) }?.takeIf { it.exists() }
        val id = shotId(src)
        // The camera's finished version of the shot filed a moment ago takes its place, but only when both say they were taken
        // at the same moment. Anything else under the same name is another photo, and is filed beside it.
        val rewrite = earlier != null && id != null && id == t.shotId
        if (rewrite) {
            val dest = earlier!!
            val tmp = File(dest.parentFile, Store.tempName(dest.name))
            val ok = Store.moveFile(src, tmp) && (Store.swapIn(tmp, dest) || run { Store.moveFile(tmp, src); false })
            if (ok) {
                tracker.markFiled(t, dest.absolutePath)
                finish(dest, t.targetRel)
                Store.scan(this, listOf(src, dest))
            } else tracker.markFailed(t)
            return
        }

        val dest = Store.filedDest(t.dir, t.name, t.mtime, t.targetRel, pairNames)
        remember(tracker, t to dest)
        if (Store.moveFile(src, dest)) {
            t.shotId = id
            tracker.markFiled(t, dest.absolutePath)
            finish(dest, t.targetRel)
            Store.scan(this, listOf(src, dest))
            counts[t.targetRel] = (counts[t.targetRel] ?: 0) + 1
        } else {
            tracker.markFailed(t)
        }
    }

    /** When and with what the camera says a photo was taken. Null when it does not say (videos, and photos with no date inside). */
    private fun shotId(f: File): String? = try {
        if (Naming.isVideo(f.name)) null else {
            val e = androidx.exifinterface.media.ExifInterface(f)
            e.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME_ORIGINAL)?.let {
                it + "|" + e.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_SUBSEC_TIME_ORIGINAL) + "|" +
                    e.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_MODEL)
            }
        }
    } catch (_: Throwable) {
        null
    }

    /**
     * What happens to a shot once it is where it belongs. The date and time
     * (and place) are printed on first, while the photo still knows them;
     * then its hidden information is taken out, if that is switched on. One that
     * could not be cleaned is remembered, so it is never passed off as clean.
     */
    private fun finish(file: File, targetDir: String, stampToo: Boolean = true) {
        if (stampToo && AutoStamp.apply(this, file) == AutoStamp.Result.FAILED) unstamped++
        if (!Store.cleaned(this, file, targetDir)) { if (file.path !in unclean) unclean.add(file.path) } else unclean.remove(file.path)
    }

    private var unstamped = 0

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

    private fun summaryNotification(filed: Int, failed: Int, counts: Map<String, Int>, unclean: Int): Notification {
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
        val lines = ArrayList<String>()
        if (failed > 0) lines += (if (failed == 1) "1 shot" else "$failed shots") +
            " could not be moved and ${if (failed == 1) "is" else "are"} still in the Camera album. Open Torus Gallery to try again."
        if (unclean > 0) lines += (if (unclean == 1) "1 shot still holds" else "$unclean shots still hold") +
            " hidden details that could not be taken out (a RAW file, say). Open Torus Gallery to see ${if (unclean == 1) "it" else "them"}."
        if (unstamped > 0) lines += (if (unstamped == 1) "1 shot" else "$unstamped shots") + " could not have the date printed on."
        unstamped = 0
        if (lines.isNotEmpty()) {
            val msg = lines.joinToString(" ")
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

        /** [justAsked]: the start was only a moment ago, so the session may not be showing as running yet. */
        fun stop(ctx: Context, justAsked: Boolean = false) {
            if (!justAsked && !SessionBus.state.value.active) return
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
