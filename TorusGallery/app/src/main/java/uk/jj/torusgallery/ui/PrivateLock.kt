// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jj.torusgallery.vault.Bio
import uk.jj.torusgallery.vault.IntruderCam
import uk.jj.torusgallery.vault.PState
import uk.jj.torusgallery.vault.Private
import uk.jj.torusgallery.vault.word
import uk.jj.torusgallery.vault.PrivatePrefs
import uk.jj.torusgallery.vault.RecoveryCode
import uk.jj.torusgallery.vault.Unlock
import uk.jj.torusgallery.vault.unb64

/** The Private tab: setting it up, unlocking it, or the album itself. */
@Composable
fun PrivateTab(nav: Nav, pad: PaddingValues) {
    PrivateScreenMark()
    val code = PrivateUi.newCode
    val open = Private.state == PState.OPEN
    when {
        open && code != null -> RecoveryCodePage(pad, code, firstTime = PrivateUi.offerBioAfterCode) {
            PrivateUi.newCode = null
            PrivatePrefs.updateCodePending(false)
        }
        open && PrivateUi.offerBio -> BioOfferPage(pad) { PrivateUi.offerBio = false }
        Private.state == PState.NONE -> PrivateSetup(pad)
        Private.state == PState.LOCKED -> PrivateUnlock(pad)
        Private.mustSetNewSecret -> NewSecretAfterRecovery(pad)
        else -> PrivateAlbum(nav, pad)
    }
}

/** While a Private screen shows, screenshots, screen recording and the recent-apps preview are blocked. */
@Composable
fun PrivateScreenMark() {
    DisposableEffect(Unit) {
        PrivateUi.screens++
        onDispose { PrivateUi.screens-- }
    }
}

// ------------------------------------------------------------------ Setting up

@Composable
private fun PrivateSetup(pad: PaddingValues) {
    val ctx = LocalContext.current
    var step by rememberSaveable { mutableStateOf("intro") }
    val restoredKey = PrivateUi.restoredKey
    // Unpacked from a backup and waiting for its new PIN, even if this screen was closed and opened again.
    LaunchedEffect(restoredKey) { if (restoredKey != null) step = "secret" }
    var restoreUri by remember { mutableStateOf<android.net.Uri?>(null) }

    val pickBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) restoreUri = uri
    }

    when (step) {
        "intro" -> PrivateIntro(
            pad,
            onSetUp = { step = "check" },
            onRestore = { pickBackup.launch(arrayOf("*/*")) },
        )
        "check" -> PrivateChecklist(pad, onBack = { step = "intro" }, onContinue = { step = "secret" })
        "secret" -> SecretForm(
            pad = pad,
            title = if (restoredKey != null) "Choose a PIN for the restored album" else "Choose how to unlock it",
            body = "A PIN of at least ${Private.MIN_PIN} numbers, or a password of at least ${Private.MIN_PASSWORD} characters. " +
                "Nobody can reset it for you, so pick one you will remember. You will also get a recovery code next.",
            confirmLabel = "Set up",
            onBack = { step = if (restoredKey != null) "intro" else "check" },
        ) { method, secret ->
            withContext(Dispatchers.Default) {
                val code = Private.create(method, secret, restoredKey)
                restoredKey?.fill(0)
                PrivateUi.restoredKey = null
                PrivateUi.offerBioAfterCode = true
                PrivatePrefs.updateCodePending(true)
                PrivateUi.newCode = code
            }
            null
        }
    }

    restoreUri?.let { uri ->
        BackupPasswordDialog(
            title = "Open the backup",
            text = "Type the password you chose when you made this backup file.",
            confirmTwice = false,
            onDismiss = { restoreUri = null },
        ) { pw ->
            restoreUri = null
            val app = ctx.applicationContext
            PrivateUi.work("Opening the backup…") { progress ->
                val r = withContext(Dispatchers.IO) {
                    try {
                        val total = app.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
                        val key = app.contentResolver.openInputStream(uri)!!.use { inp ->
                            Private.restoreFrom(inp, pw, total) { done, all ->
                                if (all > 0) progress("Restoring… ${(done * 100 / all).coerceIn(0, 100)}%")
                            }
                        }
                        Result.success(key)
                    } catch (e: Exception) {
                        Result.failure(e)
                    } finally {
                        pw.fill('\u0000')
                    }
                }
                r.onSuccess { PrivateUi.restoredKey?.fill(0); PrivateUi.restoredKey = it; step = "secret" }
                r.onFailure { PrivateUi.say(it.message ?: "The backup could not be opened.") }
            }
        }
    }
}

@Composable
private fun PrivateIntro(pad: PaddingValues, onSetUp: () -> Unit, onRestore: () -> Unit) {
    CenteredPage(pad) {
        BigIcon(Icons.Outlined.Lock)
        Spacer(Modifier.height(22.dp))
        Text("Private album", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        Text(
            "Photos and videos you move here are encrypted inside Torus Gallery and taken out of the gallery, " +
                "so they no longer show in Photos, Albums, Search, other apps or the home-screen widget. " +
                "Only your PIN, password or fingerprint opens it.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Bullet("Encrypted with AES-256, with a key held in the phone's security chip.")
        Bullet("Locks itself when the screen goes off and when you leave the app.")
        Bullet("No internet access. Nothing can be sent anywhere.")
        Spacer(Modifier.height(28.dp))
        Button(onClick = onSetUp, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Set up the Private album") }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = onRestore, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Restore from a backup file") }
    }
}

/** Rec 13: what can go wrong, read and ticked before anything is set up. */
@Composable
private fun PrivateChecklist(pad: PaddingValues, onBack: () -> Unit, onContinue: () -> Unit) {
    val ticks = remember { mutableStateOf(setOf<Int>()) }
    val lines = listOf(
        "Uninstalling Torus Gallery, or clearing its storage, deletes the Private album for good, unless I have a backup file. " +
            "The phone's own backup leaves it out on purpose.",
        "Nobody can reset my PIN or password. Without it and the recovery code, what is inside cannot be got back.",
        "Copies already in a cloud service (Google Photos, OneDrive, Samsung Cloud) or another app are not removed. I will delete those myself.",
    )
    androidx.activity.compose.BackHandler { onBack() }
    CenteredPage(pad) {
        Text("Before you start", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "Tick each one to show you have read it.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        lines.forEachIndexed { i, line ->
            val on = i in ticks.value
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(16.dp))
                    .clickable { ticks.value = if (on) ticks.value - i else ticks.value + i },
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
                    Checkbox(checked = on, onCheckedChange = { ticks.value = if (on) ticks.value - i else ticks.value + i })
                    Spacer(Modifier.width(6.dp))
                    Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
                }
            }
        }
        Spacer(Modifier.height(22.dp))
        Button(
            onClick = onContinue,
            enabled = ticks.value.size == lines.size,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text("Continue") }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back") }
    }
}

/**
 * Choosing a PIN or password, typed twice. [onSubmit] runs off the main thread's queue and returns null
 * when done, or what was wrong.
 */
@Composable
fun SecretForm(
    pad: PaddingValues,
    title: String,
    body: String,
    confirmLabel: String,
    allowPassword: Boolean = true,
    startMethod: String = "PIN",
    onBack: (() -> Unit)? = null,
    onSubmit: suspend (String, CharArray) -> String?,
) {
    val scope = rememberCoroutineScope()
    var method by rememberSaveable { mutableStateOf(startMethod) }
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var stage by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    if (onBack != null) androidx.activity.compose.BackHandler(enabled = !working) { if (stage == 1) { stage = 0; second = "" } else onBack() }

    fun next() {
        if (working) return
        if (stage == 0) {
            val p = Private.secretProblem(method, first.toCharArray())
            if (p != null) { error = p; return }
            error = null
            stage = 1
            return
        }
        if (second != first) {
            error = "Those did not match. Type it again."
            second = ""
            return
        }
        working = true
        scope.launch {
            val secret = first.toCharArray()
            val r = try { onSubmit(method, secret) } catch (e: Exception) { e.message ?: "That did not work." }
            secret.fill('\u0000')
            working = false
            if (r != null) {
                error = r
                stage = 0
                first = ""
                second = ""
            }
        }
    }

    CenteredPage(pad) {
        BigIcon(Icons.Outlined.Lock, size = 60)
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            if (stage == 0) body else "Type it again to check.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(18.dp))
        if (allowPassword && stage == 0) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("PIN" to "PIN", "Password" to "Password").forEachIndexed { i, (key, label) ->
                    SegmentedButton(
                        selected = method == key,
                        onClick = { method = key; first = ""; error = null },
                        shape = SegmentedButtonDefaults.itemShape(i, 2),
                    ) { Text(label) }
                }
            }
            Spacer(Modifier.height(18.dp))
        }
        val value = if (stage == 0) first else second
        val setValue: (String) -> Unit = { if (stage == 0) first = it else second = it; error = null }
        if (method == "PIN") {
            PinDots(value.length)
            Spacer(Modifier.height(14.dp))
            PinPad(
                onDigit = { if (value.length < 16) setValue(value + it) },
                onBack = { setValue(value.dropLast(1)) },
                onOk = { next() },
            )
        } else {
            PasswordBox(value, setValue, if (stage == 0) "Password" else "Password again") { next() }
            Spacer(Modifier.height(16.dp))
            Button(onClick = { next() }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text(if (stage == 0) "Next" else confirmLabel)
            }
        }
        error?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
        if (working) {
            Spacer(Modifier.height(14.dp))
            CircularProgressIndicator(strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
        }
    }
}

@Composable
private fun RecoveryCodePage(pad: PaddingValues, code: String, firstTime: Boolean, onDone: () -> Unit) {
    var kept by remember { mutableStateOf(false) }
    CenteredPage(pad) {
        Text("Your recovery code", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "If you forget your ${word(Private.realMethod)}, this code is the only way in. Write it on paper and keep it " +
                "somewhere safe, away from the phone. It will not be shown again.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(22.dp))
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(18.dp)),
        ) {
            // Four groups that move to the next line whole, so none of it is ever cut off on a narrow screen or in large text.
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.padding(vertical = 22.dp, horizontal = 12.dp).fillMaxWidth().testTag("recovery-code"),
            ) {
                val groups = code.split('-')
                groups.forEachIndexed { i, g ->
                    Text(
                        if (i < groups.size - 1) "$g-" else g,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 19.sp,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { kept = !kept }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = kept, onCheckedChange = { kept = it })
            Text("I have written it down somewhere safe", style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = {
                if (firstTime && Bio.available(Private.app) && !Private.decoyOpen) PrivateUi.offerBio = true
                PrivateUi.offerBioAfterCode = false
                onDone()
            },
            enabled = kept,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text("Done") }
    }
}

@Composable
private fun BioOfferPage(pad: PaddingValues, onDone: () -> Unit) {
    val activity = LocalActivity.current ?: return
    var problem by remember { mutableStateOf<String?>(null) }
    CenteredPage(pad) {
        BigIcon(Icons.Outlined.Fingerprint)
        Spacer(Modifier.height(20.dp))
        Text("Open it with your fingerprint too?", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            "Your fingerprint never leaves the phone's sensor. The phone's security chip only hands over the key after a match. " +
                "After the phone restarts, your ${word(Private.realMethod)} is needed once first.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(26.dp))
        Button(
            onClick = { enrolBio(activity, onDone = { onDone() }, onProblem = { problem = it }) },
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text("Use my fingerprint") }
        Spacer(Modifier.height(10.dp))
        TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Not now") }
        problem?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
    }
}

fun enrolBio(activity: Activity, onDone: () -> Unit, onProblem: (String) -> Unit) {
    val cipher = try { Bio.enrolCipher(activity) } catch (e: Exception) {
        onProblem("The phone would not make a fingerprint key.")
        return
    }
    Bio.prompt(
        activity, "Fingerprint for the Private album", "Touch the sensor to switch it on", cipher,
        onOk = { c ->
            try {
                Private.enableBio { mk -> Bio.slotFrom(c, mk) }
                onDone()
            } catch (e: Exception) {
                onProblem("Fingerprint could not be switched on.")
            }
        },
        onFail = { msg -> if (msg != null) onProblem(msg) },
    )
}

@Composable
private fun NewSecretAfterRecovery(pad: PaddingValues) {
    SecretForm(
        pad = pad,
        title = "Choose a new ${word(Private.method)}",
        body = "You opened the Private album with the recovery code. Choose a new PIN or password now. " +
            "Your recovery code stays the same.",
        confirmLabel = "Save",
        startMethod = Private.method,
    ) { method, secret ->
        withContext(Dispatchers.Default) { Private.changeSecret(method, secret) }
    }
}

// ------------------------------------------------------------------ Unlocking

@Composable
private fun PrivateUnlock(pad: PaddingValues) {
    val ctx = LocalContext.current
    val activity = LocalActivity.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val method = Private.realMethod
    var typed by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var waitMs by remember { mutableLongStateOf(Private.remainingWaitMs()) }
    var recovery by remember { mutableStateOf(false) }
    val bio = remember(Private.real.rev, waitMs == 0L) { Private.bioAllowedNow && Bio.available(ctx) }
    // Both ways of typing are always on offer, whichever is in use, so nothing here hints at a decoy.
    var letters by remember { mutableStateOf(method != "PIN") }

    LaunchedEffect(waitMs > 0) {
        while (waitMs > 0) {
            delay(1000)
            waitMs = Private.remainingWaitMs()
        }
    }

    fun tryBio() {
        val a = activity ?: return
        val slot = Private.real.keyFile?.bio
        if (slot == null) { error = "Fingerprint unlock is switched off. Use your ${word(method)}."; return }
        val cipher = try { Bio.unlockCipher(slot) } catch (_: Exception) {
            error = "The fingerprint sensor did not answer. Try again, or use your ${word(method)}."
            return
        }
        if (cipher == null) {
            error = "Fingerprints on the phone have changed, so fingerprint unlock was switched off. Use your ${word(method)}."
            Private.disableBio()
            return
        }
        Bio.prompt(
            a, "Open the Private album", "Touch the sensor", cipher,
            onOk = { c ->
                scope.launch {
                    val key = try { c.doFinal(slot.ct.unb64()) } catch (e: Exception) { null }
                    if (key == null) { error = "The fingerprint key could not be used. Use your ${word(method)}."; return@launch }
                    val r = withContext(Dispatchers.Default) { Private.unlockWithBio(key) }
                    key.fill(0)
                    if (r is Unlock.Failed) error = r.message
                }
            },
            onFail = { msg -> if (msg != null) error = msg },
        )
    }
    LaunchedEffect(Unit) { if (bio && waitMs == 0L) tryBio() }

    fun submit() {
        if (checking || typed.isEmpty() || waitMs > 0) return
        checking = true
        val secret = typed.toCharArray()
        typed = ""
        scope.launch {
            val r = withContext(Dispatchers.Default) {
                Private.unlock(secret) { entry ->
                    if (PrivatePrefs.intruderPhoto && activity != null) {
                        activity.runOnUiThread {
                            IntruderCam.capture(activity, owner) { jpeg -> Private.attachIntruderPhoto(entry, jpeg) }
                        }
                    }
                }
            }
            secret.fill('\u0000')
            checking = false
            when (r) {
                is Unlock.Ok -> error = null
                is Unlock.Wrong -> {
                    waitMs = Private.remainingWaitMs()
                    error = "Wrong ${word(method)}."
                }
                is Unlock.Wait -> waitMs = r.ms
                is Unlock.Failed -> error = r.message
            }
        }
    }

    if (recovery) {
        RecoveryPage(pad, onBack = { recovery = false }) { code ->
            val r = withContext(Dispatchers.Default) { Private.unlockWithRecovery(code) }
            when (r) {
                is Unlock.Ok -> null
                is Unlock.Wrong -> { waitMs = Private.remainingWaitMs(); "That code is not right." }
                is Unlock.Wait -> { waitMs = r.ms; "Too many wrong tries. Wait ${clock(r.ms)}." }
                is Unlock.Failed -> r.message
            }
        }
        return
    }

    CenteredPage(pad) {
        BigIcon(Icons.Outlined.Lock, size = 64)
        Spacer(Modifier.height(14.dp))
        Text("Private album", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(6.dp))
        Text(
            if (waitMs > 0) "Too many wrong tries. Try again in ${clock(waitMs)}."
            else "Enter your ${word(method)}" + if (bio) " or use your fingerprint." else ".",
            style = MaterialTheme.typography.bodyMedium,
            color = if (waitMs > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        if (!letters) {
            PinDots(typed.length)
            Spacer(Modifier.height(14.dp))
            PinPad(
                enabled = waitMs == 0L && !checking,
                onDigit = { if (typed.length < 16) { typed += it; error = null } },
                onBack = { typed = typed.dropLast(1) },
                onOk = { submit() },
            )
        } else {
            PasswordBox(typed, { typed = it; error = null }, if (method == "PIN") "PIN or password" else "Password", enabled = waitMs == 0L && !checking) { submit() }
            Spacer(Modifier.height(14.dp))
            Button(onClick = { submit() }, enabled = waitMs == 0L && !checking, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Open") }
        }
        if (checking) {
            Spacer(Modifier.height(14.dp))
            CircularProgressIndicator(strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
        }
        error?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
            if (bio && waitMs == 0L) {
                TextButton(onClick = { tryBio() }) {
                    Icon(Icons.Outlined.Fingerprint, null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Fingerprint")
                }
            }
            TextButton(onClick = { recovery = true }) { Text("Forgot it?") }
        }
        TextButton(onClick = { letters = !letters; typed = ""; error = null }, enabled = !checking) { Text(if (letters) "Use the number pad" else "Use the keyboard") }
    }

}

@Composable
private fun RecoveryPage(pad: PaddingValues, onBack: () -> Unit, check: suspend (String) -> String?) {
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = !working) { onBack() }
    CenteredPage(pad) {
        BigIcon(Icons.Outlined.Lock)
        Spacer(Modifier.height(18.dp))
        Text("Use your recovery code", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            "Type the 20-character code you wrote down when you set up the Private album. Dashes and spaces do not matter. " +
                "You will choose a new PIN or password straight after.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(18.dp))
        OutlinedTextField(
            value = code,
            onValueChange = { code = it.uppercase(); error = null },
            singleLine = true,
            label = { Text("Recovery code") },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            isError = error != null,
            enabled = !working,
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(16.dp))
        Button(
            enabled = RecoveryCode.looksComplete(code) && !working,
            onClick = {
                working = true
                scope.launch {
                    val r = check(code)
                    working = false
                    if (r != null) error = r
                }
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text("Open") }
        if (working) {
            Spacer(Modifier.height(14.dp))
            CircularProgressIndicator(strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onBack, enabled = !working, modifier = Modifier.fillMaxWidth()) { Text("Back") }
    }
}

/** Asks for a backup file's password: once to open a backup, twice to make one. */
@Composable
fun BackupPasswordDialog(title: String, text: String, confirmTwice: Boolean, onDismiss: () -> Unit, onOk: (CharArray) -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(text)
                Spacer(Modifier.height(12.dp))
                PasswordBox(a, { a = it; error = null }, "Backup password") {}
                if (confirmTwice) {
                    Spacer(Modifier.height(8.dp))
                    PasswordBox(b, { b = it; error = null }, "Backup password again") {}
                }
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    confirmTwice && a.length < Private.MIN_PASSWORD -> error = "Use at least ${Private.MIN_PASSWORD} characters."
                    confirmTwice && a != b -> error = "Those did not match."
                    a.isEmpty() -> error = "Type the password."
                    else -> onOk(a.toCharArray())
                }
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ------------------------------------------------------------------ Pieces

@Composable
fun CenteredPage(pad: PaddingValues, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { content() }
    }
}

@Composable
fun BigIcon(icon: ImageVector, size: Int = 84) {
    Box(
        Modifier.size(size.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size((size * 0.45f).dp)) }
}

@Composable
private fun Bullet(text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp).padding(top = 2.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun PinDots(count: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.height(18.dp)) {
        val shown = maxOf(count, 6)
        for (i in 0 until shown) {
            val filled = i < count
            Box(
                Modifier.size(14.dp).clip(CircleShape)
                    .background(if (filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest)
            )
        }
    }
}

@Composable
fun PinPad(enabled: Boolean = true, onDigit: (Char) -> Unit, onBack: () -> Unit, onOk: () -> Unit) {
    val rows = listOf("123", "456", "789")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        for (r in rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) { for (c in r) PadKey(c.toString(), enabled) { onDigit(c) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            PadIcon(Icons.AutoMirrored.Rounded.Backspace, "Delete", enabled, tonal = false, onBack)
            PadKey("0", enabled) { onDigit('0') }
            PadIcon(Icons.Rounded.Check, "OK", enabled, tonal = true, onOk)
        }
    }
}

@Composable
private fun PadKey(label: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.size(66.dp).clip(CircleShape).clickable(enabled = enabled, onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) { Text(label, fontSize = 28.sp, fontWeight = FontWeight.Medium) }
    }
}

@Composable
private fun PadIcon(icon: ImageVector, label: String, enabled: Boolean, tonal: Boolean, onClick: () -> Unit) {
    Surface(
        shape = CircleShape,
        color = if (tonal) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
        contentColor = if (tonal) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(66.dp).clip(CircleShape).clickable(enabled = enabled, onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, label, modifier = Modifier.size(28.dp)) }
    }
}

@Composable
fun PasswordBox(value: String, onValue: (String) -> Unit, label: String, enabled: Boolean = true, onDone: () -> Unit) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        trailingIcon = {
            IconButton(onClick = { show = !show }) {
                Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (show) "Hide" else "Show")
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

fun clock(ms: Long): String {
    val s = (ms + 999) / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
