// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.BuildConfig
import uk.jj.torusgallery.Shortcuts
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.core.Timeline
import uk.jj.torusgallery.data.BinEntry
import uk.jj.torusgallery.data.Db
import uk.jj.torusgallery.data.Indexer
import uk.jj.torusgallery.data.Library
import uk.jj.torusgallery.data.Prefs
import uk.jj.torusgallery.data.Store
import uk.jj.torusgallery.session.Perms
import java.io.File

/** Where new versions are published. Torus Gallery cannot go online, so it shows this address instead of checking. */
const val UPDATES_URL = "https://torusapps.com/torus-gallery/"
const val SITE_URL = "https://torusapps.com/torus-gallery/"
const val MORE_APPS_URL = "https://torusapps.com/"
const val PRIVACY_URL = "https://torusapps.com/privacy/"
const val CONTACT_EMAIL = "hello@torusapps.com"

private const val PAGE_LOOK = "look"
private const val PAGE_LIBRARY = "library"
private const val PAGE_CAMERA = "camera"
private const val PAGE_PRIVACY = "privacy"
private const val PAGE_LOCK = "lock"
private const val PAGE_ABOUT = "about"

private class PageInfo(val key: String, val title: String, val detail: String, val icon: ImageVector)

private val PAGES = listOf(
    PageInfo(PAGE_LOOK, "Look and viewing", "Theme, grid size, HDR, video playback", Icons.Outlined.Palette),
    PageInfo(PAGE_LIBRARY, "Library", "Search inside photos, tags, backup, clean up, the bin", Icons.Outlined.PhotoLibrary),
    PageInfo(PAGE_CAMERA, "Camera", "Shoot into albums, clean shots, timestamp", Icons.Outlined.PhotoCamera),
    PageInfo(PAGE_PRIVACY, "Privacy", "Sharing, and what Make safe takes out", Icons.Outlined.Shield),
    PageInfo(PAGE_LOCK, "App lock", "Fingerprint or PIN, hide from screenshots", Icons.Outlined.Lock),
    PageInfo(PAGE_ABOUT, "About and updates", "Version, the update link, more apps, licences", Icons.Outlined.Info),
)

private const val GO_PLACES = "go:places"
private const val GO_PEOPLE = "go:people"

/** Every setting by name, so the search box can send you to the right page. */
internal val INDEX = listOf(
    "Theme" to PAGE_LOOK, "Dark" to PAGE_LOOK, "Light" to PAGE_LOOK, "Wallpaper colours" to PAGE_LOOK,
    "Opening screen" to PAGE_LOOK, "Photos across" to PAGE_LOOK, "Grid size" to PAGE_LOOK, "Albums across" to PAGE_LOOK,
    "Safe pill" to PAGE_LOOK, "HDR" to PAGE_LOOK, "Keep the screen on" to PAGE_LOOK, "Play videos" to PAGE_LOOK,
    "Repeat videos" to PAGE_LOOK, "Sound" to PAGE_LOOK, "Mute" to PAGE_LOOK,
    "Search inside photos" to PAGE_LIBRARY, "Tags, notes and stars" to PAGE_LIBRARY, "Clean up" to PAGE_LIBRARY,
    "Duplicates" to PAGE_LIBRARY, "Blurry photos" to PAGE_LIBRARY,
    "Backup" to PAGE_LIBRARY, "Restore" to PAGE_LIBRARY, "More apps" to PAGE_ABOUT, "Places" to GO_PLACES,
    "Show junk folders" to PAGE_LIBRARY, "Write tags, notes and stars into the photo" to PAGE_LIBRARY, "Back up and restore" to PAGE_LIBRARY,
    "Find faces and group them into people" to PAGE_LIBRARY, "Folders hidden from Torus Gallery" to PAGE_LIBRARY, "Open the bin" to PAGE_LIBRARY,
    "Use my wallpaper's colours" to PAGE_LOOK, "Photos across the screen" to PAGE_LOOK, "Albums across the screen" to PAGE_LOOK, "Show the Safe pill" to PAGE_LOOK,
    "Show HDR photos in HDR" to PAGE_LOOK, "Repeat" to PAGE_LOOK, "Move videos too" to PAGE_CAMERA, "Add Shoot to the home screen" to PAGE_CAMERA,
    "The Share button" to PAGE_PRIVACY, "Keep the original" to PAGE_PRIVACY, "Reset the file's date" to PAGE_PRIVACY, "Colour profile and HDR" to PAGE_PRIVACY,
    "Lock Torus Gallery" to PAGE_LOCK, "Ask again" to PAGE_LOCK, "Hide from screenshots and recent apps" to PAGE_LOCK,
    "Privacy policy" to PAGE_ABOUT, "Email" to PAGE_ABOUT, "Open source" to PAGE_ABOUT, "Open-source licences" to PAGE_ABOUT, "Credit" to PAGE_ABOUT, "People" to GO_PEOPLE, "Forget all faces" to PAGE_LIBRARY,
    "Saving a frame from a video" to PAGE_LOOK, "Start playing straight away" to PAGE_LOOK, "Start with the sound off" to PAGE_LOOK,
    "Junk folders" to PAGE_LIBRARY, "Hidden folders" to PAGE_LIBRARY, "Bin" to PAGE_LIBRARY, "Deleted photos" to PAGE_LIBRARY,
    "Clean every shot" to PAGE_CAMERA, "Timestamp on photos" to PAGE_CAMERA, "Coordinates on photos" to PAGE_CAMERA,
    "File names" to PAGE_CAMERA, "Move shots" to PAGE_CAMERA, "Videos" to PAGE_CAMERA, "Home screen shortcut" to PAGE_CAMERA,
    "Permissions" to PAGE_CAMERA, "Usage access" to PAGE_CAMERA, "Notifications" to PAGE_CAMERA,
    "Share" to PAGE_PRIVACY, "Share safe" to PAGE_PRIVACY, "Make safe" to PAGE_PRIVACY, "Location" to PAGE_PRIVACY,
    "Date and time" to PAGE_PRIVACY, "Phone make and model" to PAGE_PRIVACY, "Camera settings" to PAGE_PRIVACY,
    "Thumbnail" to PAGE_PRIVACY, "Samsung extras" to PAGE_PRIVACY, "Motion photo clip" to PAGE_PRIVACY,
    "Which way up" to PAGE_PRIVACY, "Colour profile" to PAGE_PRIVACY, "File date" to PAGE_PRIVACY, "Keep originals" to PAGE_PRIVACY,
    "App lock" to PAGE_LOCK, "Fingerprint" to PAGE_LOCK, "PIN" to PAGE_LOCK, "Screenshots" to PAGE_LOCK, "Recent apps" to PAGE_LOCK,
    "Updates" to PAGE_ABOUT, "Update link" to PAGE_ABOUT, "Version" to PAGE_ABOUT, "Licences" to PAGE_ABOUT, "Website" to PAGE_ABOUT,
)

@Composable
fun SettingsHome(nav: Nav) {
    var query by rememberSaveable { mutableStateOf("") }
    Page("Settings", nav) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            TextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Find a setting") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Clear") } },
                singleLine = true,
                shape = RoundedCornerShape(50),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            val q = query.trim()
            if (q.isEmpty()) {
                for (p in PAGES) {
                    SettingRow(
                        title = p.title,
                        detail = p.detail,
                        icon = p.icon,
                        onClick = { nav.push(Screen.SettingsPage(p.key)) },
                        trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                    )
                }
            } else {
                val hits = INDEX.filter { it.first.contains(q, ignoreCase = true) }
                if (hits.isEmpty()) {
                    Text(
                        "No setting has \"$q\" in its name.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                }
                for ((name, page) in hits) {
                    // A few of these are screens of their own, not settings on a page.
                    val screen = when (page) { GO_PLACES -> Screen.Places; GO_PEOPLE -> Screen.People; else -> null }
                    if (screen != null) {
                        SettingRow(title = name, detail = "Open it", icon = Icons.Outlined.PhotoLibrary, onClick = { nav.push(screen) })
                        continue
                    }
                    val info = PAGES.first { it.key == page }
                    SettingRow(title = name, detail = "In " + info.title, icon = info.icon, onClick = { nav.push(Screen.SettingsPage(page)) })
                }
            }
        }
    }
}

@Composable
fun SettingsPageScreen(page: String, nav: Nav, resumeTick: Int) {
    val info = PAGES.firstOrNull { it.key == page } ?: PAGES.first()
    Page(info.title, nav) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            when (info.key) {
                PAGE_LOOK -> LookPage()
                PAGE_LIBRARY -> LibraryPage(nav)
                PAGE_CAMERA -> CameraPage(nav, resumeTick)
                PAGE_PRIVACY -> PrivacyPage()
                PAGE_LOCK -> LockPage()
                else -> AboutPage(nav)
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
    )
}

@Composable
private fun PickRow(title: String, options: List<Choice>, selected: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingRow(title = title, detail = options.firstOrNull { it.key == selected }?.label ?: "", onClick = { open = true })
    if (open) ChoiceDialog(title, options, selected, onDismiss = { open = false }, onPick = onPick)
}

@Composable
private fun LookPage() {
    SectionTitle("Look")
    PickRow(
        "Theme",
        listOf(
            Choice(Prefs.THEME_DARK, "Dark"),
            Choice(Prefs.THEME_LIGHT, "Light"),
            Choice(Prefs.THEME_SYSTEM, "Same as the phone", "Dark when the phone is in dark mode, light when it is not."),
        ),
        Prefs.theme,
    ) { Prefs.updateTheme(it) }
    SwitchRow(
        "Use my wallpaper's colours",
        "Buttons and highlights take their colour from the phone's wallpaper instead of Torus Gallery's own violet.",
        Prefs.wallpaperColours,
    ) { Prefs.updateWallpaperColours(it) }
    PickRow(
        "Opening screen",
        listOf(
            Choice(Prefs.TAB_PHOTOS, "Photos", "Everything on the phone, newest first."),
            Choice(Prefs.TAB_ALBUMS, "Albums", "Your folders."),
        ),
        Prefs.startTab,
    ) { Prefs.updateStartTab(it) }
    PickRow(
        "Photos across the screen",
        (Prefs.MIN_COLUMNS..Prefs.MAX_COLUMNS).map {
            Choice(it.toString(), "$it", if (it >= 6) "Headings go by month instead of by day." else "")
        },
        Prefs.columns.toString(),
    ) { Prefs.updateColumns(it.toInt()) }
    Note("You can also pinch the photo grid with two fingers to change this.")
    PickRow(
        "Albums across the screen",
        listOf(Choice("2", "2"), Choice("3", "3")),
        Prefs.albumColumns.toString(),
    ) { Prefs.updateAlbumColumns(it.toInt()) }
    SwitchRow(
        "Show the Safe pill",
        "A small green mark on every photo that holds nothing beyond what your Privacy settings allow.",
        Prefs.showSafePill,
    ) { Prefs.updateShowSafePill(it) }

    SectionTitle("Viewing photos")
    SwitchRow("Show HDR photos in HDR", "Bright parts of an HDR photo glow brighter than the rest of the screen.", Prefs.hdr) { Prefs.updateHdr(it) }
    SwitchRow("Keep the screen on", "The screen does not dim or lock while a photo or video is open.", Prefs.keepScreenOn) { Prefs.updateKeepScreenOn(it) }

    SectionTitle("Playing videos")
    SwitchRow("Start playing straight away", "A video plays as soon as you open it.", Prefs.autoPlay) { Prefs.updateAutoPlay(it) }
    SwitchRow("Repeat", "A video starts again when it reaches the end.", Prefs.loopVideos) { Prefs.updateLoopVideos(it) }
    SwitchRow("Start with the sound off", "", Prefs.startMuted) { Prefs.updateStartMuted(it) }
    PickRow(
        "Saving a frame from a video",
        listOf(
            Choice("png", "PNG, exactly as the video shows it", "Nothing is lost a second time. A bigger file."),
            Choice("jpg", "JPEG", "A much smaller file, with a little detail lost."),
        ),
        Prefs.frameFormat,
    ) { Prefs.updateFrameFormat(it) }
    Note("Hold a finger on a playing video for double speed. Paused, the arrows step one frame at a time.")
}

@Composable
private fun LibraryPage(nav: Nav) {
    val ctx = LocalContext.current
    SectionTitle("What is shown")
    SwitchRow(
        "Show junk folders",
        "Thumbnail stores, sticker packs, other apps' private folders and hidden folders. Off, they stay out of the way.",
        Prefs.showJunk,
    ) {
        Prefs.updateShowJunk(it)
        Library.refilter()
    }

    SectionTitle("Search and tags")
    SwitchRow(
        "Search inside photos",
        "Torus Gallery reads the words in your photos and works out what they show, so you can search for \"invoice\" or \"dog\". " +
            "It is all done on this phone; nothing is sent anywhere. Off, what has been read so far is forgotten.",
        Prefs.searchInside,
    ) {
        Prefs.updateSearchInside(it)
        if (!it) Indexer.forgetText(ctx)
    }
    if (Indexer.running && Indexer.total > 0) {
        IndexProgress(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), "Looking through your photos…")
    }
    SwitchRow(
        "Write tags, notes and stars into the photo",
        "For JPEG photos, so other apps and computers can read them too. Off, they are kept in Torus Gallery only. " +
            "Make safe and Share safe always take them out of the file.",
        Prefs.writeMeta,
    ) { Prefs.updateWriteMeta(it) }

    SectionTitle("Backup")
    SettingRow(
        title = "Back up and restore",
        detail = "One small file with your favourites, tags, notes, stars, albums' pins and covers, and settings.",
        icon = Icons.Outlined.Save,
        onClick = { nav.push(Screen.Backup) },
    )

    SectionTitle("Tidy up")
    SettingRow(
        title = "Clean up",
        detail = "Find duplicates, look-alike shots, blurry photos, big videos and old screenshots.",
        icon = Icons.Outlined.CleaningServices,
        onClick = { nav.push(Screen.Cleanup) },
    )

    SectionTitle("Faces and people")
    var forgetFaces by remember { mutableStateOf(false) }
    SwitchRow(
        "Find faces and group them into people",
        "Done on this phone while it charges, newest photos first. Nothing is uploaded. Off, no more photos are looked at; " +
            "the people found so far stay until you forget them.",
        Prefs.faces,
    ) {
        Prefs.updateFaces(it)
        if (it) uk.jj.torusgallery.FaceJob.schedule(ctx) else uk.jj.torusgallery.FaceJob.cancel(ctx)
    }
    SettingRow(
        title = "People",
        detail = "Name them, put two together, or take out a photo that is not them.",
        icon = Icons.Outlined.Face,
        onClick = { nav.push(Screen.People) },
    )
    SettingRow(
        title = "Forget all faces",
        detail = "Deletes every face, person and name. Photos are not touched.",
        onClick = { forgetFaces = true },
    )
    if (forgetFaces) {
        ConfirmDialog(
            title = "Forget all faces?",
            text = "Every face found, every person and every name you gave is deleted. Your photos are not touched. " +
                "If faces are still switched on, they will be looked for again while the phone charges.",
            confirmLabel = "Forget",
            destructive = true,
            onDismiss = { forgetFaces = false },
            onConfirm = { Thread { uk.jj.torusgallery.data.Faces.forgetAll(ctx) }.start() },
        )
    }

    SectionTitle("Folders hidden from Torus Gallery")
    val hidden = Prefs.excluded.sortedBy { it.lowercase() }
    if (hidden.isEmpty()) {
        Note("None. To hide one, hold a finger on an album and choose \"Hide from Torus Gallery\". Its photos are not touched; they simply stop appearing here.")
    } else {
        for (dir in hidden) {
            SettingRow(
                title = Naming.leaf(dir),
                detail = Store.shortPath(dir),
                trailing = {
                    TextButton(onClick = {
                        Prefs.setExcluded(dir, false)
                        Library.refilter()
                    }) { Text("Show again") }
                },
            )
        }
    }

    SectionTitle("Bin")
    var bytes by remember { mutableStateOf(-1L) }
    val tick = Prefs.changeTick
    LaunchedEffect(tick) { bytes = withContext(Dispatchers.IO) { Store.binBytes(ctx) } }
    SettingRow(
        title = "Open the bin",
        detail = (if (bytes >= 0) Timeline.sizeText(bytes) + " in it. " else "") +
            "Deleted photos stay for ${Store.BIN_DAYS} days, then go for good.",
        icon = Icons.Outlined.Delete,
        onClick = { nav.push(Screen.Bin) },
    )
}

@Composable
private fun CameraPage(nav: Nav, resumeTick: Int) {
    val ctx = LocalContext.current
    Note(
        "The camera button opens the phone's own camera, with every mode it has. When you close the camera, " +
            "what you took is moved into the album you chose."
    )
    SectionTitle("Privacy as you shoot")
    SwitchRow(
        "Clean every shot",
        "Takes the hidden information (where, when, which phone) out of every shot taken through the camera button. " +
            "Cleaned photos cannot be found by place afterwards.",
        Prefs.cleanShots,
    ) { Prefs.updateCleanShots(it) }
    Note(
        "To clean only the shots that go into one album, open the album, tap the three dots and choose " +
            "\"Clean shots taken into this album\". What is taken out is set in Settings > Privacy."
    )

    SectionTitle("Printed on the photo")
    SwitchRow(
        "Timestamp on photos",
        "Prints the date and time in the corner of each shot, the same size as the Samsung camera's own. It cannot be taken off afterwards.",
        Prefs.autoStampTime,
    ) { Prefs.updateAutoStampTime(it) }
    SwitchRow(
        "Coordinates on photos",
        "Prints the latitude and longitude under the timestamp. Needs Location tags switched on in the camera.",
        Prefs.autoStampCoords,
    ) { Prefs.updateAutoStampCoords(it) }
    Note("JPEG photos only. Motion photos, HEIC, RAW, videos and 200 MP photos are filed without a stamp.")

    SectionTitle("Filing")
    PickRow(
        "File names",
        listOf(
            Choice(Prefs.NAMING_ORIGINAL, "Keep the camera's name", "20261119_142233.jpg"),
            Choice(Prefs.NAMING_ALBUM, "Album, date and number", "Holiday_20261119_142233_001.jpg"),
        ),
        Prefs.naming,
    ) { Prefs.updateNaming(it) }
    PickRow(
        "Move shots",
        listOf(
            Choice(Prefs.WHEN_CLOSE, "When the camera closes", "The camera's own preview keeps working while you shoot."),
            Choice(Prefs.WHEN_LIVE, "As you shoot", "Each photo moves a few seconds after it is taken. The camera's preview of it then shows as missing."),
        ),
        Prefs.fileWhen,
    ) { Prefs.updateFileWhen(it) }
    SwitchRow("Move videos too", "Off, videos stay in the Camera album.", Prefs.includeVideo) { Prefs.updateIncludeVideo(it) }

    SectionTitle("Quick ways in")
    SettingRow(
        title = "Add Shoot to the home screen",
        detail = "One tap opens the camera, filing into the album you used last. There is also a Torus Gallery tile for the quick-settings panel.",
        onClick = { if (!Shortcuts.pin(ctx)) Actions.toast(ctx, "This home screen does not let apps add icons.") },
    )
    val usage = remember(resumeTick) { Perms.usage(ctx) }
    val notif = remember(resumeTick) { Perms.notifications(ctx) }
    SettingRow(
        title = "Permissions",
        detail = if (usage && notif) "Everything the camera button needs is switched on."
        else "Something the camera button uses is switched off. Tap to see.",
        onClick = { nav.push(Screen.Permissions) },
    )
}

@Composable
private fun PrivacyPage() {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Outlined.Shield, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
            Spacer(Modifier.width(12.dp))
            Text(
                "Torus Gallery has no internet permission. It cannot send a photo, a file name or anything else anywhere. " +
                    "Android enforces that, not a promise.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
        }
    }

    SectionTitle("Sharing")
    PickRow(
        "The Share button",
        listOf(
            Choice(Prefs.SHARE_ASK, "Asks each time", "Share safe is offered first; one more tap sends the photo as it is."),
            Choice(Prefs.SHARE_SAFE, "Always shares safe", "Hidden information is always taken out of what is sent."),
            Choice(Prefs.SHARE_AS_IS, "Always shares as it is", "Nothing is taken out. Location and phone details go with the photo."),
        ),
        Prefs.shareMode,
    ) { Prefs.updateShareMode(it) }
    Note("\"Share safe\" also appears in other apps' share menus, so anything can be sent clean through Torus Gallery.")
    Note("To blur faces and number plates before sending, open the photo, then three dots > Blur faces and plates, then share.")

    SectionTitle("What may stay in a safe photo")
    Note("These decide what Make safe, Share safe and \"Clean every shot\" leave in, and which photos earn the Safe pill. Off means it is taken out.")
    SwitchRow("Location", "Where the photo was taken.", Prefs.allowLocation) { Prefs.updateAllowLocation(it) }
    SwitchRow("Date and time", "When it was taken.", Prefs.allowDate) { Prefs.updateAllowDate(it) }
    SwitchRow("Phone make and model", "", Prefs.allowDevice) { Prefs.updateAllowDevice(it) }
    SwitchRow("Camera settings", "Lens, exposure, flash and the like.", Prefs.allowSettings) { Prefs.updateAllowSettings(it) }
    SwitchRow("Thumbnail", "A small preview picture stored inside the file. It can show what was cropped out.", Prefs.allowThumbnail) { Prefs.updateAllowThumbnail(it) }
    SwitchRow("Samsung extras", "Private data the Samsung camera adds at the end of the file.", Prefs.allowSamsung) { Prefs.updateAllowSamsung(it) }
    SwitchRow("Motion photo clip", "The second or two of video inside a motion photo.", Prefs.allowMotion) { Prefs.updateAllowMotion(it) }
    SwitchRow("Which way up", "Without it some photos would show on their side.", Prefs.keepRotation) { Prefs.updateKeepRotation(it) }
    SwitchRow("Colour profile and HDR", "Without it colours can look flat.", Prefs.keepColour) { Prefs.updateKeepColour(it) }

    SectionTitle("Making photos safe")
    SwitchRow(
        "Keep the original",
        "Make safe puts a clean copy beside the photo (name_safe.jpg) and leaves the photo itself alone.",
        Prefs.keepOriginal,
    ) { Prefs.updateKeepOriginal(it) }
    SwitchRow(
        "Reset the file's date",
        "Also sets the cleaned file's own date to 1 January 2000, so not even that says when. The photo then drops to the bottom of the timeline.",
        Prefs.resetFileDate,
    ) { Prefs.updateResetFileDate(it) }
}

@Composable
private fun LockPage() {
    val ctx = LocalContext.current
    val activity = LocalActivity.current as ComponentActivity
    val canLock = remember { Lock.available(ctx) }
    SwitchRow(
        "Lock Torus Gallery",
        if (canLock) "Asks for your fingerprint or the phone's screen-lock PIN before showing anything."
        else "The phone has no screen lock. Set a PIN, pattern or password in the phone's settings first; the app lock uses it.",
        checked = Prefs.lockOn,
        enabled = canLock || Prefs.lockOn,
    ) { on ->
        // Turning it on or off both need the fingerprint or PIN, so nobody else can switch it off.
        Lock.ask(activity, if (on) "Turn on the app lock" else "Turn off the app lock") { Prefs.updateLockOn(on) }
    }
    PickRow(
        "Ask again",
        listOf(
            Choice("0", "Every time", "As soon as you leave Torus Gallery."),
            Choice("30", "After 30 seconds away"),
            Choice("60", "After 1 minute away"),
            Choice("300", "After 5 minutes away"),
        ),
        Prefs.lockAfter.toString(),
    ) { Prefs.updateLockAfter(it.toInt()) }
    SwitchRow(
        "Hide from screenshots and recent apps",
        "Torus Gallery shows as a blank card in the recent-apps list, and its screens cannot be screenshotted or recorded.",
        Prefs.secureScreen,
    ) { Prefs.updateSecureScreen(it) }
    Note(
        "The lock keeps people out of Torus Gallery. It does not hide your photos from other apps or from a computer: " +
            "they are still ordinary files on the phone. There is no separate password to forget; the phone's own lock opens it."
    )
}

@Composable
private fun AboutPage(nav: Nav) {
    val ctx = LocalContext.current
    var licences by remember { mutableStateOf(false) }
    SettingRow(title = "Torus Gallery", detail = "Version ${BuildConfig.VERSION_NAME}. Developed by Jonathan Jackson. Free, no adverts, no accounts, no tracking.")
    SettingRow(title = "Credit", detail = "Torus Gallery by Jonathan Jackson – torusapps.com. Free software under GPL-3.0.")

    SectionTitle("Updates")
    Note(
        "Torus Gallery cannot go online, so it cannot check for a new version itself. New versions are published on " +
            "its page on torusapps.com, below. Copy it, or open it in your browser, and compare the newest version there with yours."
    )
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Text(
            UPDATES_URL,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(14.dp),
        )
    }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilledTonalButton(onClick = { Actions.copyText(ctx, "Torus Gallery updates", UPDATES_URL) }) { Text("Copy link") }
        OutlinedButton(onClick = { Actions.openUrl(ctx, UPDATES_URL) }) { Text("Open in browser") }
    }
    Note("To update, download the new Torus Gallery.apk from that page and open it. It installs over this version; your photos and settings stay as they are.")

    SectionTitle("More")
    SettingRow(title = "Website", detail = SITE_URL, onClick = { Actions.openUrl(ctx, SITE_URL) })
    SettingRow(title = "More apps", detail = "All the free apps on torusapps.com.", onClick = { Actions.openUrl(ctx, MORE_APPS_URL) })
    SettingRow(title = "Privacy policy", detail = PRIVACY_URL, onClick = { Actions.openUrl(ctx, PRIVACY_URL) })
    SettingRow(title = "Email", detail = CONTACT_EMAIL, onClick = { Actions.email(ctx, CONTACT_EMAIL) })
    SettingRow(title = "Open source (GPL-3.0)", detail = "View source and licence", onClick = { Actions.openUrl(ctx, "https://github.com/CustomGPTer/torus-gallery") })
    SettingRow(title = "Open-source licences", detail = "The free software Torus Gallery is built with.", onClick = { licences = true })
    if (licences) {
        AlertDialog(
            onDismissRequest = { licences = false },
            confirmButton = { TextButton(onClick = { licences = false }) { Text("Close") } },
            title = { Text("Open-source licences") },
            text = {
                Text(
                    "Torus Gallery is free to use. Copyright 2026 Jonathan Jackson. All rights reserved.\n\n" +
                        "It is built with: Android Jetpack (Compose, Activity, Core, Lifecycle, ExifInterface) and " +
                        "Media3 ExoPlayer by Google; Kotlin and kotlinx.coroutines by JetBrains; Coil by Coil Contributors; " +
                        "and the Roboto typeface by Google. All of these are under the Apache License, version 2.0.\n\n" +
                        "Reading the words in photos and recognising what they show is done on the phone by Google's ML Kit " +
                        "(text recognition and image labelling), used under the ML Kit Terms of Service. Torus Gallery has no " +
                        "internet access, so nothing ML Kit sees or works out can leave the phone. Faces are found by ML Kit face " +
                        "detection, under the same terms, and told apart by SFace from OpenCV's model zoo (Apache License 2.0), run by " +
                        "ONNX Runtime by Microsoft (MIT licence).\n\n" +
                        "The Private album uses Tink by Google (Apache License 2.0), Bouncy Castle (MIT licence), kotlinx.serialization " +
                        "by JetBrains and CameraX by Google (both Apache License 2.0).\n\n" +
                        "The map in Places is drawn from Natural Earth (public domain). Town names and positions are from " +
                        "GeoNames (geonames.org), used under the Creative Commons Attribution 4.0 licence. They were " +
                        "prepared with world-atlas by Michael Bostock (ISC licence) and all-the-cities by Zeke Sikelianos (MIT licence).",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
        )
    }
}

// ------------------------------------------------------------------ Bin

@Composable
fun BinScreen(nav: Nav) {
    val ctx = LocalContext.current
    val ops = LocalOps.current
    val scope = rememberCoroutineScope()
    val tick = Prefs.changeTick
    var entries by remember { mutableStateOf<List<BinEntry>?>(null) }
    var picked by remember { mutableStateOf<BinEntry?>(null) }
    var menu by remember { mutableStateOf(false) }
    var emptyAsk by remember { mutableStateOf(false) }
    LaunchedEffect(tick) {
        entries = withContext(Dispatchers.IO) { Db.get(ctx).binList().filter { File(it.binPath).exists() } }
    }
    val list = entries

    Page(
        title = "Bin",
        nav = nav,
        actions = {
            if (!list.isNullOrEmpty()) {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Put everything back") },
                        onClick = {
                            menu = false
                            ops.work("Putting back…") {
                                val n = Store.restore(ctx, list)
                                ops.say("${plural(n)} put back.")
                            }
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Empty the bin", color = MaterialTheme.colorScheme.error) },
                        onClick = { menu = false; emptyAsk = true },
                    )
                }
            }
        },
    ) { pad ->
        when {
            list == null -> Box(Modifier.fillMaxSize())
            list.isEmpty() -> EmptyState(
                pad = pad,
                icon = Icons.Outlined.Delete,
                title = "The bin is empty",
                body = "Photos and videos you delete wait here for ${Store.BIN_DAYS} days, in case you change your mind.",
            )
            else -> Column(Modifier.fillMaxSize().padding(pad)) {
                Text(
                    "${plural(list.size)}. Each is removed for good ${Store.BIN_DAYS} days after it was deleted. Tap one to put it back.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                val now = System.currentTimeMillis()
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(list, key = { it.id }) { e ->
                        val left = (Store.BIN_DAYS - (now - e.deletedAt) / 86_400_000L).coerceAtLeast(0)
                        Box(
                            Modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable { picked = e },
                        ) {
                            AsyncImage(
                                model = remember(e.binPath) { ImageRequest.Builder(ctx).data(File(e.binPath)).size(270).build() },
                                contentDescription = File(e.originalPath).name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (Naming.isVideo(e.originalPath)) {
                                Icon(Icons.Rounded.PlayArrow, "Video", tint = Color.White, modifier = Modifier.align(Alignment.Center).size(28.dp))
                            }
                            Text(
                                if (left <= 1) "Last day" else "$left days",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    picked?.let { e ->
        val orig = File(e.originalPath)
        AlertDialog(
            onDismissRequest = { picked = null },
            title = { Text(orig.name) },
            text = { Text("Deleted from ${Store.shortPath(orig.parent ?: "")}. Putting it back returns it to that album.") },
            confirmButton = {
                TextButton(onClick = {
                    picked = null
                    scope.launch {
                        val n = withContext(Dispatchers.IO) { Store.restore(ctx, listOf(e)) }
                        Prefs.bump()
                        ops.say(if (n == 1) "Put back in ${Naming.leaf(orig.parent ?: "")}." else "It could not be put back.")
                    }
                }) { Text("Put back") }
            },
            dismissButton = {
                TextButton(onClick = {
                    picked = null
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { Store.deleteForever(ctx, e) }
                        Prefs.bump()
                        ops.say(if (ok) "Deleted for good." else "The phone would not delete it. It is still in the bin, so try again.")
                    }
                }) { Text("Delete for good", color = MaterialTheme.colorScheme.error) }
            },
        )
    }
    if (emptyAsk && list != null) {
        ConfirmDialog(
            title = "Empty the bin?",
            text = "${plural(list.size)} will be deleted for good. This cannot be undone.",
            confirmLabel = "Empty the bin",
            destructive = true,
            onDismiss = { emptyAsk = false },
            onConfirm = {
                ops.work("Emptying the bin…") {
                    val left = list.count { !Store.deleteForever(ctx, it) }
                    ops.say(if (left == 0) "The bin is empty." else "The phone would not delete ${plural(left)}. ${if (left == 1) "It is" else "They are"} still in the bin, so try again.")
                }
            },
        )
    }
}
