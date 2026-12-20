// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import androidx.compose.ui.zIndex

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color as AColor
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.Shortcuts
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.data.Indexer
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Scanner
import uk.jj.torusgallery.data.Source
import uk.jj.torusgallery.data.Smart
import uk.jj.torusgallery.data.Store
import uk.jj.torusgallery.session.Perms
import uk.jj.torusgallery.session.SessionBus
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface Screen {
    data object Home : Screen
    /** One album: a folder, or one Torus Gallery puts together itself. */
    class AlbumView(val source: Source) : Screen
    /** The full-screen viewer, swiping through everything in [source]. */
    class Viewer(val source: Source, val startPath: String) : Screen
    data object Settings : Screen
    class SettingsPage(val page: String) : Screen
    data object Bin : Screen
    data object Permissions : Screen
    data object Cleanup : Screen
    class CleanupKind(val kind: uk.jj.torusgallery.data.Cleanup.Kind) : Screen
    class Edit(val path: String, val share: Boolean = false) : Screen
    class Slideshow(val paths: List<String>) : Screen
    data object Bursts : Screen
    class Trim(val path: String) : Screen
    data object Places : Screen
    data object Backup : Screen
    data object People : Screen
    class PersonView(val id: Long) : Screen
    // The Private album's own screens. They close by themselves when the album locks.
    data object PrivatePick : Screen
    class PrivateViewer(val id: String, val inBin: Boolean) : Screen
    data object PrivateBin : Screen
    data object PrivateSettings : Screen
    class PrivateSecret(val kind: String) : Screen
    data object PrivateLog : Screen
}

/** True for screens that show what is inside the Private album. */
val Screen.isPrivate: Boolean
    get() = this is Screen.PrivatePick || this is Screen.PrivateViewer || this is Screen.PrivateBin ||
        this is Screen.PrivateSettings || this is Screen.PrivateSecret || this is Screen.PrivateLog

/** Whether Torus Gallery is showing in the small floating window, where there is no room for buttons. */
object Pip {
    var active by mutableStateOf(false)
}

class Entry(val id: Int, val screen: Screen)

/** An album of Torus Gallery's own asked for by a widget, waiting for the main screen to open it. */
internal val openSmart = mutableStateOf<String?>(null)

/** The pile of open screens. Back takes the top one off. */
class Nav(private val stack: SnapshotStateList<Entry>, private val onEmpty: (() -> Unit)? = null) {
    private var nextId = 1

    fun push(s: Screen) {
        stack.add(Entry(nextId++, s))
    }

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.size - 1) else onEmpty?.invoke()
    }

    /** Swaps the screen on top for another (an album that has just been renamed). */
    fun replaceTop(s: Screen) {
        if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
        push(s)
    }

    fun reset() {
        stack.clear()
        push(Screen.Home)
    }

    val top: Screen? get() = stack.lastOrNull()?.screen
}

/**
 * The app lock. It uses the phone's own fingerprint or screen-lock PIN, so
 * there is no separate Torus Gallery password to forget.
 */
object Lock {
    var locked by mutableStateOf(false)
        private set
    private var leftAt = -1L
    private var started = false

    /** True when the phone has a screen lock set up, which the app lock relies on. */
    fun available(ctx: Context): Boolean =
        ctx.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    fun onStart() {
        if (!Prefs.lockOn) {
            locked = false
        } else if (!started) {
            locked = true
        } else if (leftAt >= 0 && SystemClock.elapsedRealtime() - leftAt >= Prefs.lockAfter * 1000L) {
            locked = true
        }
        started = true
        leftAt = -1L
    }

    fun onStop() {
        leftAt = SystemClock.elapsedRealtime()
    }

    /** Asks for the fingerprint or screen-lock PIN. [onOk] runs only if it was given. */
    fun ask(activity: ComponentActivity, title: String, onOk: () -> Unit) {
        try {
            val prompt = BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
                .build()
            prompt.authenticate(
                CancellationSignal(), activity.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        onOk()
                    }
                },
            )
        } catch (e: Exception) {
            // No screen lock on the phone any more: there is nothing to check against.
            if (!available(activity)) onOk()
        }
    }

    fun unlock(activity: ComponentActivity) = ask(activity, "Unlock Torus Gallery") { locked = false }
}

class MainActivity : ComponentActivity() {
    private val resumeTick = mutableIntStateOf(0)
    private val openAlbum = mutableStateOf<String?>(null)
    private val openPhoto = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        enableEdgeToEdge()
        val first = savedInstanceState == null
        // A fresh start opens on the tab chosen in Settings, as it always has.
        if (first) HomeTabs.tab = Prefs.startTab
        take(intent)
        setContent {
            GalleryTheme {
                // Private album screens are always kept out of screenshots, screen recordings and the recent-apps preview.
                val secure = Prefs.secureScreen || PrivateUi.onScreen
                LaunchedEffect(secure) {
                    if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    setRecentsScreenshotEnabled(!secure)
                }
                // The Private album locks itself when left untouched.
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(1000)
                        uk.jj.torusgallery.vault.Private.checkIdle()
                    }
                }
                AppRoot(showOpening = first, resumeTick = resumeTick.intValue, openAlbum = openAlbum, openPhoto = openPhoto)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        uk.jj.torusgallery.vault.Private.touch()
    }

    private fun take(i: Intent?) {
        // "Add to Private" in another app's Share menu.
        if (i != null && (i.action == Intent.ACTION_SEND || i.action == Intent.ACTION_SEND_MULTIPLE)) {
            val uris = ArrayList<android.net.Uri>()
            if (i.action == Intent.ACTION_SEND) {
                i.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)?.let { uris.add(it) }
            } else {
                i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)?.let { uris.addAll(it) }
            }
            if (uris.isEmpty()) i.clipData?.let { c -> for (n in 0 until c.itemCount) c.getItemAt(n).uri?.let { uris.add(it) } }
            val incoming = uris.mapNotNull { u -> try { uk.jj.torusgallery.vault.Intake.ofUri(this, u) } catch (_: Exception) { null } }
            if (incoming.isNotEmpty()) PrivateUi.offer(incoming)
            else if (uris.isNotEmpty()) android.widget.Toast.makeText(this, "Only photos and videos can go into Private.", android.widget.Toast.LENGTH_LONG).show()
            i.action = Intent.ACTION_MAIN
            return
        }
        val album = i?.getStringExtra(EXTRA_OPEN_ALBUM)
        if (!album.isNullOrEmpty()) openAlbum.value = album
        val photo = i?.getStringExtra(EXTRA_OPEN_PHOTO)
        if (!photo.isNullOrEmpty()) openPhoto.value = photo
        val smart = i?.getStringExtra(EXTRA_OPEN_SMART)
        if (!smart.isNullOrEmpty()) openSmart.value = smart
    }

    override fun onStart() {
        super.onStart()
        Lock.onStart()
        uk.jj.torusgallery.vault.Private.onAppStart()
        cleanShared(this)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        Pip.active = isInPictureInPictureMode
    }

    override fun onStop() {
        uk.jj.torusgallery.PhotoWidget.refresh(this)
        uk.jj.torusgallery.OnThisDayWidget.refresh(this)
        Lock.onStop()
        if (!isChangingConfigurations) uk.jj.torusgallery.vault.Private.onAppStop()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        SessionBus.mainResumed = true
        Indexer.onScreen = true
        resumeTick.intValue++
        Prefs.bump()
    }

    override fun onPause() {
        SessionBus.mainResumed = false
        Indexer.onScreen = isInPictureInPictureMode
        super.onPause()
    }

    companion object {
        const val EXTRA_OPEN_ALBUM = "open_album"
        const val EXTRA_OPEN_PHOTO = "open_photo"
        /** One of Torus Gallery's own albums to open (a [Smart] id), from the On this day widget. */
        const val EXTRA_OPEN_SMART = "open_smart"
    }
}

@Composable
private fun AppRoot(
    showOpening: Boolean = false,
    resumeTick: Int,
    openAlbum: androidx.compose.runtime.MutableState<String?>,
    openPhoto: androidx.compose.runtime.MutableState<String?>,
) {
    val ctx = LocalContext.current
    val activity = LocalActivity.current as ComponentActivity
    val dark = isDarkNow()
    DisposableEffect(dark) {
        val style = if (dark) SystemBarStyle.dark(AColor.TRANSPARENT)
        else SystemBarStyle.light(AColor.TRANSPARENT, AColor.TRANSPARENT)
        activity.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        onDispose { }
    }

    var opening by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(showOpening) }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        if (opening) androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().zIndex(10f)) {
            uk.jj.torusgallery.OpeningScreen(
                name = "Torus Gallery", tagline = "Your photos, beautifully private",
                background = MaterialTheme.colorScheme.background, ink = MaterialTheme.colorScheme.onBackground,
                accent = MaterialTheme.colorScheme.primary, iconBackground = androidx.compose.ui.graphics.Color(0xFF15171C),
                onFinished = { opening = false },
            )
        }
        if (Lock.locked) {
            LockScreen()
            return@Surface
        }
        val allFiles = remember(resumeTick) { Perms.allFiles() }
        if (!allFiles || !Prefs.introDone) {
            SetupScreen(resumeTick = resumeTick, firstRun = true, onDone = { Prefs.updateIntroDone(true) })
            return@Surface
        }

        val scope = rememberCoroutineScope()
        val ops = remember { PhotoOps(ctx.applicationContext, scope) }
        val stack = remember { mutableStateListOf<Entry>() }
        val nav = remember { Nav(stack).also { it.reset() } }
        val holder = rememberSaveableStateHolder()

        LaunchedEffect(Unit) {
            Library.start(ctx)
            withContext(Dispatchers.IO) {
                Store.purgeBin(ctx)
                Store.purgeScratch(ctx)
            }
            Shortcuts.refresh(ctx)
        }
        // Coming back from the camera or another app: look again at what is on the phone.
        LaunchedEffect(resumeTick) { if (resumeTick > 1) Library.refresh(ctx) }
        // Work out the Safe pills in the background, a moment after the list settles.
        val all = Library.all
        val policy = Prefs.policy
        LaunchedEffect(all, policy) {
            delay(700)
            Scanner.request(ctx, all)
        }
        // Read where each photo was taken (and any tags another program wrote into it).
        LaunchedEffect(all) {
            delay(900)
            uk.jj.torusgallery.data.Places.request(ctx, all)
        }
        // Look at the pictures themselves (words, things, look-alikes, sharpness), once the list has settled.
        val inside = Prefs.searchInside
        LaunchedEffect(all, inside) {
            delay(1500)
            Indexer.request(ctx, all)
        }

        LaunchedEffect(openAlbum.value) {
            val dir = openAlbum.value ?: return@LaunchedEffect
            openAlbum.value = null
            nav.reset()
            nav.push(Screen.AlbumView(Source.Dir(dir)))
        }

        // A tap on the home-screen widget: open that photo, with its album behind it to swipe through.
        LaunchedEffect(openPhoto.value) {
            val path = openPhoto.value ?: return@LaunchedEffect
            openPhoto.value = null
            val f = File(path)
            if (f.isFile) {
                nav.reset()
                nav.push(Screen.Viewer(Source.Dir(f.parent ?: ""), path))
            }
        }

        // Something chosen for the Private album (here or from another app's Share menu): go to the Private tab.
        LaunchedEffect(PrivateUi.goTick) {
            if (PrivateUi.goTick > PrivateUi.handledTick) {
                PrivateUi.handledTick = PrivateUi.goTick
                nav.reset()
                HomeTabs.tab = TAB_PRIVATE
            }
        }
        // When the Private album locks, its screens close.
        val privateState = uk.jj.torusgallery.vault.Private.state
        LaunchedEffect(privateState) {
            if (privateState != uk.jj.torusgallery.vault.PState.OPEN) {
                PrivateUi.selected = emptySet()
                if (stack.any { it.screen.isPrivate }) {
                    while (stack.size > 1 && stack.any { it.screen.isPrivate }) nav.back()
                }
            }
        }

        // A slideshow asked for from a selection.
        LaunchedEffect(ops.slidesAsk) {
            val paths = ops.slidesAsk ?: return@LaunchedEffect
            ops.slidesAsk = null
            nav.push(Screen.Slideshow(paths))
        }
        // A tap on the On this day widget.
        LaunchedEffect(openSmart.value) {
            val id = openSmart.value ?: return@LaunchedEffect
            openSmart.value = null
            val smart = Smart.entries.firstOrNull { it.id == id } ?: return@LaunchedEffect
            nav.reset()
            nav.push(Screen.AlbumView(Source.Auto(smart)))
        }

        BackHandler(enabled = stack.size > 1) { nav.back() }

        CompositionLocalProvider(LocalOps provides ops) {
            val top = stack.lastOrNull() ?: return@CompositionLocalProvider
            holder.SaveableStateProvider(top.id) {
                when (val s = top.screen) {
                    Screen.Home -> HomeScreen(nav)
                    is Screen.AlbumView -> AlbumScreen(s.source, nav)
                    is Screen.Viewer -> ViewerScreen(s.source, s.startPath, nav)
                    Screen.Settings -> SettingsHome(nav)
                    is Screen.SettingsPage -> SettingsPageScreen(s.page, nav, resumeTick)
                    Screen.Bin -> BinScreen(nav)
                    Screen.Cleanup -> CleanupScreen(nav)
                    is Screen.CleanupKind -> CleanupKindScreen(s.kind, nav)
                    is Screen.Edit -> EditorScreen(s.path, nav, s.share)
                    is Screen.Slideshow -> SlideshowScreen(s.paths, nav)
                    Screen.Bursts -> BurstsScreen(nav)
                    is Screen.Trim -> TrimScreen(s.path, nav)
                    Screen.Places -> PlacesScreen(nav)
                    Screen.Backup -> BackupScreen(nav)
                    Screen.Permissions -> SetupScreen(resumeTick = resumeTick, firstRun = false, onDone = { nav.back() })
                    Screen.People -> PeopleScreen(nav)
                    is Screen.PersonView -> PersonScreen(nav, s.id)
                    Screen.PrivatePick -> PrivatePickScreen(nav)
                    is Screen.PrivateViewer -> PrivateViewerScreen(nav, s.id, s.inBin)
                    Screen.PrivateBin -> PrivateBinScreen(nav)
                    Screen.PrivateSettings -> PrivateSettingsScreen(nav)
                    is Screen.PrivateSecret -> PrivateSecretScreen(nav, s.kind)
                    Screen.PrivateLog -> PrivateLogScreen(nav)
                }
            }
            OpsHost(ops)
            PrivateHost()
            StrandedShotsPrompt(resumeTick)
        }
    }
}

/** Shown instead of everything else while the app lock is on and has not been opened. */
@Composable
private fun LockScreen() {
    val activity = LocalActivity.current as ComponentActivity
    LaunchedEffect(Unit) { Lock.unlock(activity) }
    Column(
        modifier = Modifier.fillMaxSize().systemBarsPadding().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(84.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Lock, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(38.dp))
        }
        Spacer(Modifier.height(24.dp))
        Text("Torus Gallery is locked", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "Use your fingerprint or the phone's screen-lock PIN to open it.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        Button(onClick = { Lock.unlock(activity) }, modifier = Modifier.height(52.dp)) { Text("Unlock") }
    }
}

/**
 * If the phone shut Torus Gallery down part-way through a session, the shots taken
 * are still in the Camera album, not yet filed. This offers to finish the job.
 */
@Composable
private fun StrandedShotsPrompt(resumeTick: Int) {
    val ctx = LocalContext.current
    val ops = LocalOps.current
    var found by remember { mutableStateOf<Pair<Prefs.Dangling, List<File>>?>(null) }

    LaunchedEffect(resumeTick) {
        val d = Prefs.danglingSession() ?: return@LaunchedEffect
        val s = SessionBus.state.value
        if (s.active || s.finishing) return@LaunchedEffect
        if (d.dir.isEmpty()) {
            Prefs.sessionEnded()
            return@LaunchedEffect
        }
        val shots = withContext(Dispatchers.IO) {
            Store.strandedShots(d.start, d.lastSeen + 15_000, Prefs.includeVideo)
        }
        val now = SessionBus.state.value
        if (now.active || now.finishing) return@LaunchedEffect
        if (shots.isEmpty()) Prefs.sessionEnded() else found = d to shots
    }

    val f = found ?: return
    val (d, shots) = f
    val time = SimpleDateFormat("HH:mm", Locale.UK)
    val n = if (shots.size == 1) "1 shot" else "${shots.size} shots"
    val album = Naming.leaf(d.dir)
    ConfirmDialog(
        title = "Finish your last session?",
        text = "The phone closed Torus Gallery part-way through the session that started at " +
            "${time.format(Date(d.start))}. $n taken then ${if (shots.size == 1) "is" else "are"} " +
            "still in the Camera album.\n\nFinish the job and put ${if (shots.size == 1) "it" else "them"} in $album?",
        confirmLabel = "Finish",
        dismissLabel = if (shots.size == 1) "Leave it there" else "Leave them there",
        onDismiss = {
            Prefs.sessionEnded()
            found = null
        },
        onConfirm = {
            ops.work("Finishing…") {
                val done = Store.fileStranded(ctx, shots, d.dir)
                ops.say(if (done == 1) "1 shot filed to $album." else "$done shots filed to $album.")
            }
        },
    )
}

/** The permissions page. Shown on first run, and from Settings afterwards. */
@Composable
fun SetupScreen(resumeTick: Int, firstRun: Boolean, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var localTick by remember { mutableIntStateOf(0) }
    val allFiles = remember(resumeTick, localTick) { Perms.allFiles() }
    val usage = remember(resumeTick, localTick) { Perms.usage(ctx) }
    val notif = remember(resumeTick, localTick) { Perms.notifications(ctx) }
    val restricted = remember(resumeTick, localTick) { Perms.restricted(ctx) }
    val askNotif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        localTick++
        if (!granted) Perms.openNotificationSettings(ctx)
    }

    if (!firstRun) BackHandler { onDone() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
    ) {
        Text(
            if (firstRun) "Welcome to Torus Gallery" else "Permissions",
            style = MaterialTheme.typography.headlineMedium,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (firstRun) "Every photo and video on your phone, in one fast, private gallery. " +
                "Torus Gallery cannot go online, so nothing here can ever leave the phone unless you send it yourself. " +
                "It needs one thing switched on to show your photos; the other two are only for the Shoot button."
            else "What Torus Gallery is allowed to do on this phone, and why.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))

        PermissionCard(
            title = "All files access",
            tag = "Needed",
            body = "Lets Torus Gallery show every photo and video on the phone, move them between albums, " +
                "rename them, and put deleted ones in its 30-day bin. Nothing works without it.",
            granted = allFiles,
            onAllow = { Perms.openAllFiles(ctx) },
        )
        Spacer(Modifier.height(12.dp))
        PermissionCard(
            title = "Notifications",
            tag = "For the Shoot button",
            body = "Shows Stop and Switch album while you shoot, and tells you how many shots were filed.",
            granted = notif,
            onAllow = { askNotif.launch(Manifest.permission.POST_NOTIFICATIONS) },
        )
        Spacer(Modifier.height(12.dp))
        PermissionCard(
            title = "Usage access",
            tag = "For the Shoot button",
            body = "Lets Torus Gallery see the moment the camera closes, so your shots are filed into the album " +
                "right then. Without it, a session only ends when you come back to Torus Gallery or tap Stop. " +
                "It is used for nothing else.",
            granted = usage,
            onAllow = { Perms.openUsage(ctx) },
            extra = if (!usage && restricted != false) {
                {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "If the switch is greyed out, or the phone says \"Restricted setting\"",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Torus Gallery was installed from a download, not the Play Store, so Android keeps this " +
                            "switch locked until you unlock it. You only do this once.\n\n" +
                            "1. Tap Allow, then tap Torus Gallery in the list. When the phone says \"Restricted " +
                            "setting\", tap OK and come back here.\n" +
                            "2. Tap the button below. On Torus Gallery's page tap the three dots at the top right, " +
                            "then Allow restricted settings, and confirm with your fingerprint or PIN.\n" +
                            "3. Come back, tap Allow again and switch Torus Gallery on.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { Perms.openAppPage(ctx) }) { Text("Open Torus Gallery's app page") }
                }
            } else null,
        )

        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onDone,
            enabled = allFiles || !firstRun,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Text(if (firstRun) "Open my photos" else "Done")
        }
        if (firstRun && !allFiles) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Switch on All files access to continue.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "Torus Gallery has no internet access at all. No adverts, no accounts, no tracking, no cloud.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PermissionCard(
    title: String,
    tag: String,
    body: String,
    granted: Boolean,
    onAllow: () -> Unit,
    extra: (@Composable () -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        tag,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (granted) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            Icons.Rounded.CheckCircle, null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text("On", color = MaterialTheme.colorScheme.primary)
                    }
                } else {
                    FilledTonalButton(onClick = onAllow) { Text("Allow") }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            extra?.invoke()
        }
    }
}
