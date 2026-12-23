// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import android.Manifest
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.vault.Bio
import uk.jj.torusgallery.vault.IntruderCam
import uk.jj.torusgallery.vault.IntruderEntry
import uk.jj.torusgallery.vault.KeystoreBinder
import uk.jj.torusgallery.vault.Private
import uk.jj.torusgallery.vault.word
import uk.jj.torusgallery.vault.PrivatePrefs
import uk.jj.torusgallery.vault.RootCheck
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun PrivateSettingsScreen(nav: Nav) {
    PrivateScreenMark()
    val ctx = LocalContext.current
    val activity = LocalActivity.current
    val idx by Private.index.collectAsState()
    val decoy = Private.decoyOpen
    var idleAsk by remember { mutableStateOf(false) }
    var leaveAsk by remember { mutableStateOf(false) }
    var backupPw by remember { mutableStateOf<CharArray?>(null) }
    var askBackupPw by remember { mutableStateOf(false) }
    var askNewCode by remember { mutableStateOf(false) }
    var askRemoveDecoy by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    var bioProblem by remember { mutableStateOf<String?>(null) }
    var bioTick by remember { mutableStateOf(0) }
    val rooted = remember { RootCheck.rooted() }
    val strongBox = remember { try { KeystoreBinder(ctx).inStrongBox() } catch (_: Exception) { false } }

    // The phone can take the camera away again at any time, so this is looked at every time the screen comes back.
    var cameraOk by remember { mutableStateOf(IntruderCam.allowed(ctx)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        cameraOk = IntruderCam.allowed(ctx)
        onPauseOrDispose { }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        PrivatePrefs.updateIntruderPhoto(ok)
        cameraOk = ok
        if (!ok) PrivateUi.say("Without the camera, the break-in log still records each wrong try, just without a photo. If the phone did not ask, allow Camera for Torus Gallery in the phone's own settings, under Apps.")
    }
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pw = backupPw
        backupPw = null
        if (uri == null || pw == null) { pw?.fill('\u0000'); return@rememberLauncherForActivityResult }
        val app = ctx.applicationContext
        val started = PrivateUi.work("Backing up…") { progress ->
            val r = withContext(Dispatchers.IO) {
                val cr = app.contentResolver
                val r = runCatching {
                    Private.backupTo(
                        cr.openOutputStream(uri, "wt") ?: throw java.io.IOException("Not opened"), pw,
                        { done, all -> val p = (done * 100 / all).coerceIn(0, 100); progress(if (p >= 100) "Checking the backup…" else "Backing up…  $p%") },
                    ) { cr.openInputStream(uri) ?: throw java.io.IOException("Not opened") }
                }
                pw.fill('\u0000')
                // A backup that did not finish is no use, and must not be mistaken for one that did.
                if (r.isFailure) try { android.provider.DocumentsContract.deleteDocument(cr, uri) } catch (_: Exception) {}
                r
            }
            val left = r.getOrNull()?.left.orEmpty()
            PrivateUi.say(
                when {
                    r.isFailure -> (if (Private.isOpen) "The backup could not be saved." else "The Private album locked before the backup was finished, so it was not saved.") +
                        " Nothing inside was changed. If a file was left behind, do not rely on it."
                    left.isNotEmpty() -> "The backup is incomplete. ${plural(left.size)} could not be read, because the phone's copy is damaged or missing, and ${if (left.size == 1) "is" else "are"} not in it: " +
                        left.take(5).joinToString(", ") + (if (left.size > 5) "…" else "") + ".\n\nEverything else was saved and checked. Keep any earlier backup: it may still hold ${if (left.size == 1) "it" else "them"}."
                    else -> "Backup saved and checked. Keep the file somewhere off this phone too (a computer, a USB stick or a cloud drive): it is encrypted, " +
                        "and opens only with the backup password.\n\nTo restore on a new phone: install Torus Gallery, open Private and choose " +
                        "Restore from a backup file."
                },
            )
        }
        if (!started) pw.fill('\u0000')
    }

    Page(title = "Private album settings", nav = nav) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            SectionTitle("Unlocking")
            SettingRow(
                title = "Change ${word(Private.method)}",
                detail = "Or switch between a PIN and a password.",
                onClick = { nav.push(Screen.PrivateSecret("change")) },
            )
            if (!decoy) {
                val bioOn = remember(bioTick, Private.real.rev) { Private.hasBio }
                if (Bio.available(ctx) || bioOn) {
                    SwitchRow(
                        title = "Fingerprint",
                        detail = if (bioOn) "On. After the phone restarts, your ${word(Private.method)} is needed once first." else "Open the Private album with your fingerprint.",
                        checked = bioOn,
                    ) { on ->
                        if (on && activity != null) enrolBio(activity, onDone = { bioTick++ }, onProblem = { bioProblem = it })
                        else { Private.disableBio(); bioTick++ }
                    }
                }
                SettingRow(
                    title = "New recovery code",
                    detail = "Makes a new code. The old one stops working.",
                    onClick = { askNewCode = true },
                )
            }

            SectionTitle("Locking")
            SettingRow(
                title = "When left untouched",
                detail = idleLabel(PrivatePrefs.idleSeconds) + ". A playing video keeps it open.",
                onClick = { idleAsk = true },
            )
            SettingRow(
                title = "When you leave Torus Gallery",
                detail = leaveLabel(PrivatePrefs.leaveSeconds) + ". It always locks when the screen goes off.",
                onClick = { leaveAsk = true },
            )

            if (!decoy) {
                SectionTitle("Protection")
                SettingRow(
                    title = if (Private.hasDecoy) "Decoy PIN or password" else "Set up a decoy PIN or password",
                    detail = if (Private.hasDecoy) "On. It opens a separate, harmless Private album." else
                        "A second PIN that opens a separate Private album with nothing important in it, for when someone makes you open it. " +
                        "Nothing on screen shows which one is open.",
                    onClick = { nav.push(Screen.PrivateSecret("decoy")) },
                )
                if (Private.hasDecoy) SettingRow(title = "Remove the decoy", detail = "Deletes the decoy album and its PIN.", onClick = { askRemoveDecoy = true })
                SwitchRow(
                    title = "Break-in photo",
                    detail = if (PrivatePrefs.intruderPhoto && !cameraOk) "Not working: the phone has taken the camera away from Torus Gallery. Wrong tries are still written down. Tap to allow the camera again."
                    else "After a wrong PIN or password, take one picture with the front camera and keep it in the break-in log.",
                    checked = PrivatePrefs.intruderPhoto && cameraOk,
                ) { on ->
                    if (on && !IntruderCam.allowed(ctx)) camera.launch(Manifest.permission.CAMERA)
                    else PrivatePrefs.updateIntruderPhoto(on)
                }
                SettingRow(
                    title = "Break-in log",
                    detail = Private.intruderCount().let { if (it == 0) "No wrong tries recorded." else plural(it, "entry", "entries") + "." },
                    onClick = { nav.push(Screen.PrivateLog) },
                )
            }

            SectionTitle("Backup")
            val last = idx.lastBackup
            SettingRow(
                title = "Back up to a file",
                detail = (if (last == null) "Never backed up. " else "Last backed up ${SimpleDateFormat("d MMM yyyy", Locale.UK).format(Date(last))}. ") +
                    "One encrypted file holding everything in the Private album, opened only with a backup password you choose.",
                onClick = { askBackupPw = true },
            )

            SectionTitle("About the Private album")
            val live = idx.items.count { it.deletedAt == null }
            val binned = idx.items.size - live
            SettingRow(
                title = plural(live) + (if (binned > 0) ", and ${plural(binned)} in the bin" else ""),
                detail = "${sizeText(Private.usedBytes())} on the phone, all encrypted with AES-256-GCM. The key is locked with your " +
                    "${word(Private.method)} (Argon2id) and with a key held in the phone's " +
                    (if (strongBox) "separate security chip (StrongBox)" else "secure hardware") + ". Torus Gallery has no internet access.",
            )
            if (rooted) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Outlined.Warning, null, tint = MaterialTheme.colorScheme.onErrorContainer)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "This phone looks rooted. Software with root access can read the Private album while it is open. Keep it locked when you are not using it.",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            if (!decoy) {
                HorizontalDivider(Modifier.padding(top = 16.dp))
                SettingRow(
                    title = "Delete the Private album",
                    detail = "Everything in it, both PINs, the recovery code and the break-in log are deleted for good.",
                    onClick = { askDelete = true },
                )
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    bioProblem?.let { msg ->
        AlertDialog(onDismissRequest = { bioProblem = null }, confirmButton = { TextButton(onClick = { bioProblem = null }) { Text("OK") } }, text = { Text(msg) })
    }
    if (idleAsk) {
        ChoiceDialog(
            title = "Lock when left untouched",
            options = listOf(
                Choice("30", "After 30 seconds"), Choice("60", "After 1 minute"),
                Choice("300", "After 5 minutes"), Choice("0", "Never", "It still locks when you leave the app or the screen goes off."),
            ),
            selected = PrivatePrefs.idleSeconds.toString(),
            onDismiss = { idleAsk = false },
            onPick = { PrivatePrefs.updateIdle(it.toInt()) },
        )
    }
    if (leaveAsk) {
        ChoiceDialog(
            title = "Lock when you leave Torus Gallery",
            options = listOf(Choice("0", "Straight away"), Choice("30", "After 30 seconds"), Choice("300", "After 5 minutes")),
            selected = PrivatePrefs.leaveSeconds.toString(),
            onDismiss = { leaveAsk = false },
            onPick = { PrivatePrefs.updateLeave(it.toInt()) },
        )
    }
    if (askBackupPw) {
        BackupPasswordDialog(
            title = "Choose a backup password",
            text = "The backup file opens only with this password, which needs at least ${Private.MIN_PASSWORD} characters. " +
                "Nobody can reset it, so write it down with your recovery code.",
            confirmTwice = true,
            onDismiss = { askBackupPw = false },
        ) { pw ->
            askBackupPw = false
            backupPw = pw
            Private.holdOpen = true
            saveBackup.launch("Torus Gallery Private ${SimpleDateFormat("yyyy-MM-dd", Locale.UK).format(Date())}.tgp")
        }
    }
    if (askNewCode) {
        ConfirmDialog(
            title = "Make a new recovery code?",
            text = "The code you wrote down before will stop working straight away.",
            confirmLabel = "Make a new one",
            onDismiss = { askNewCode = false },
            onConfirm = { makeNewCode() },
        )
    }
    if (askRemoveDecoy) {
        ConfirmDialog(
            title = "Remove the decoy?",
            text = "The decoy PIN stops working and anything in the decoy album is deleted. Your real Private album is not touched.",
            confirmLabel = "Remove",
            destructive = true,
            onDismiss = { askRemoveDecoy = false },
            onConfirm = { PrivateUi.work("Removing the decoy…") { withContext(Dispatchers.IO) { Private.removeDecoy() } } },
        )
    }
    if (askDelete) DeleteAllDialog(onDismiss = { askDelete = false }) { PrivateUi.work("Deleting…") { withContext(Dispatchers.IO) { Private.deleteAll() }; PrivateUi.goTick++ } }
}

@Composable
private fun DeleteAllDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    var typed by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete the Private album?") },
        text = {
            Column {
                Text("Everything inside is deleted for good. A backup file you made can still be restored. Type DELETE to go ahead.")
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(value = typed, onValueChange = { typed = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = typed.trim().equals("DELETE", ignoreCase = true), onClick = { onConfirm(); onDismiss() }) {
                Text("Delete", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun idleLabel(s: Int) = when (s) {
    0 -> "Never"
    30 -> "After 30 seconds"
    60 -> "After 1 minute"
    else -> "After ${s / 60} minutes"
}

private fun leaveLabel(s: Int) = when (s) {
    0 -> "Straight away"
    30 -> "After 30 seconds"
    else -> "After ${s / 60} minutes"
}

/** Changing the PIN or password, or setting the decoy. */
@Composable
fun PrivateSecretScreen(nav: Nav, kind: String) {
    PrivateScreenMark()
    Page(title = if (kind == "decoy") "Decoy PIN or password" else "Change ${word(Private.method)}", nav = nav) { pad ->
        if (kind == "decoy") {
            SecretForm(
                pad = pad,
                title = if (Private.hasDecoy) "Choose a new decoy" else "Choose a decoy",
                body = "Typed on the lock screen, it opens a separate Private album instead of the real one. Put a few harmless photos in it " +
                    "so it looks used. It must be different from your real ${word(Private.realMethod)}.",
                confirmLabel = "Save",
                startMethod = Private.realMethod,
                onBack = { nav.back() },
            ) { method, secret ->
                val r = withContext(Dispatchers.Default) { Private.setDecoy(method, secret) }
                if (r == null) {
                    PrivateUi.say("Decoy saved. To put photos in it, lock the Private album and open it with the decoy.")
                    nav.back()
                }
                r
            }
        } else {
            SecretForm(
                pad = pad,
                title = "Choose a new ${word(Private.method)}",
                body = "Your recovery code stays the same.",
                confirmLabel = "Save",
                startMethod = Private.method,
                onBack = { nav.back() },
            ) { method, secret ->
                val r = withContext(Dispatchers.Default) { Private.changeSecret(method, secret) }
                if (r == null) {
                    PrivateUi.say("Saved. Use your new ${word(method)} from now on.")
                    nav.back()
                }
                r
            }
        }
    }
}

@Composable
fun PrivateLogScreen(nav: Nav) {
    PrivateScreenMark()
    var entries by remember { mutableStateOf<List<IntruderEntry>?>(null) }
    var askClear by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        entries = withContext(Dispatchers.IO) { Private.readIntruders() }
        Private.markIntrudersSeen()
    }
    Page(
        title = "Break-in log",
        nav = nav,
        actions = { if (!entries.isNullOrEmpty()) TextButton(onClick = { askClear = true }) { Text("Clear") } },
    ) { pad ->
        val list = entries
        if (list == null) return@Page
        if (list.isEmpty()) {
            CenteredPage(pad) {
                Text("No wrong tries recorded.", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Each wrong PIN, password or recovery code is written here, encrypted so only the Private album can read it." +
                        if (PrivatePrefs.intruderPhoto) "" else " Switch on Break-in photo in the settings to add a front-camera picture.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Page
        }
        val fmt = remember { SimpleDateFormat("EEE d MMM yyyy, HH:mm:ss", Locale.UK) }
        LazyColumn(contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 16.dp)) {
            items(list, key = { it.file.name }) { e ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (e.photo != null) {
                        AsyncImage(
                            model = e.photo, contentDescription = "Front-camera photo", contentScale = ContentScale.Crop,
                            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)),
                        )
                        Spacer(Modifier.width(14.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(e.source, style = MaterialTheme.typography.bodyLarge)
                        Text(fmt.format(Date(e.time)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (askClear) {
        ConfirmDialog(
            title = "Clear the break-in log?",
            text = "Every entry and photo is deleted.",
            confirmLabel = "Clear",
            destructive = true,
            onDismiss = { askClear = false },
            onConfirm = { Private.clearIntruders(); entries = emptyList() },
        )
    }
}
