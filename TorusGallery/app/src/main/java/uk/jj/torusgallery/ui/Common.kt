// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import uk.jj.torusgallery.core.Naming
import java.io.File
import kotlinx.coroutines.launch

/** Sharing and opening photos in other apps. */
object Actions {
    private const val AUTHORITY = "uk.jj.torusgallery.files"

    fun uriFor(ctx: Context, f: File): Uri = FileProvider.getUriForFile(ctx, AUTHORITY, f)

    fun mime(f: File): String {
        val ext = Naming.ext(f.name)
        if (ext == "dng") return "image/x-adobe-dng"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: if (Naming.isVideo(f.name)) "video/*" else "image/*"
    }

    /** Hands files to the phone's share menu. Torus Gallery's own "Share safe" is left out of the list. */
    fun share(ctx: Context, files: List<File>) {
        if (files.isEmpty()) return
        try {
            keepShared(ctx, files)
            val uris = ArrayList(files.map { uriFor(ctx, it) })
            val types = files.map { mime(it).substringBefore('/') }.toSet()
            val type = if (types.size == 1) types.first() + "/*" else "*/*"
            val send = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).setType(mime(files[0])).putExtra(Intent.EXTRA_STREAM, uris[0])
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).setType(type)
                    .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
            val clip = ClipData.newRawUri("", uris[0])
            for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
            send.clipData = clip
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val chooser = Intent.createChooser(send, null)
                .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(ctx, ShareSafeActivity::class.java), ComponentName(ctx.packageName, ctx.packageName + ".AddToPrivate")))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(chooser)
        } catch (e: Exception) {
            toast(ctx, "Could not share.")
        }
    }

    /** Opens a photo or video in another app of the user's choosing. */
    fun openWith(ctx: Context, f: File) {
        try {
            val view = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uriFor(ctx, f), mime(f))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val chooser = Intent.createChooser(view, "Open with")
                .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(ctx, ViewActivity::class.java)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(chooser)
        } catch (e: Exception) {
            toast(ctx, "No app on this phone can open that file.")
        }
    }

    /** "Set as": wallpaper, contact photo and whatever else the phone offers. */
    fun setAs(ctx: Context, f: File) {
        try {
            val i = Intent(Intent.ACTION_ATTACH_DATA)
                .setDataAndType(uriFor(ctx, f), mime(f))
                .putExtra("mimeType", mime(f))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ctx.startActivity(Intent.createChooser(i, "Set as").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            toast(ctx, "Nothing on this phone can use that picture.")
        }
    }

    /** Shows a place in the phone's maps app. The maps app goes online, not Torus Gallery. */
    fun openMap(ctx: Context, lat: Double, lon: Double) {
        try {
            val uri = Uri.parse("geo:$lat,$lon?q=$lat,$lon")
            ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            toast(ctx, "There is no maps app on this phone.")
        }
    }

    /** Opens a web address in the phone's browser. Torus Gallery itself never goes online. */
    fun openUrl(ctx: Context, url: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            toast(ctx, "There is no browser on this phone.")
        }
    }

    /** Starts an email. With no mail app on the phone the address is copied instead, so it can still be used. */
    fun email(ctx: Context, address: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$address")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            try { ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Email address", address)) } catch (_: Exception) {}
            toast(ctx, "There is no email app on this phone. The address has been copied.")
        }
    }

    fun copyText(ctx: Context, label: String, text: String) {
        try {
            ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
            toast(ctx, "Copied.")
        } catch (e: Exception) {
            toast(ctx, "Could not copy.")
        }
    }

    fun toast(ctx: Context, msg: String) {
        Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
    }
}

fun plural(count: Int, one: String = "item", many: String = one + "s"): String =
    if (count == 1) "1 $one" else "%,d %s".format(count, many)

/** The small "Safe" pill that sits on a photo holding nothing beyond what the settings allow. */
@Composable
fun SafePill(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .background(Mint, RoundedCornerShape(50))
            .padding(start = 5.dp, end = 7.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(Icons.Rounded.Shield, null, tint = MintInk, modifier = Modifier.size(11.dp))
        Text("Safe", color = MintInk, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    destructive: Boolean = false,
    dismissLabel: String = "Cancel",
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) {
                Text(
                    confirmLabel,
                    color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismissLabel) } },
    )
}

class Choice(val key: String, val label: String, val detail: String = "")

/** Pick one of a few options, each with a line saying what it means. */
@Composable
fun ChoiceDialog(
    title: String,
    options: List<Choice>,
    selected: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                for (o in options) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = o.key == selected,
                                role = Role.RadioButton,
                                onClick = { onPick(o.key); onDismiss() },
                            )
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        RadioButton(selected = o.key == selected, onClick = null, modifier = Modifier.padding(top = 2.dp))
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(o.label, style = MaterialTheme.typography.bodyLarge)
                            if (o.detail.isNotEmpty()) {
                                Text(
                                    o.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/**
 * Asks for a line of text (a name). [onSubmit] returns null when the text was
 * taken, or the reason it was not, which is then shown under the box.
 */
@Composable
fun TextPrompt(
    title: String,
    initial: String,
    label: String,
    confirmLabel: String,
    /** How much of [initial] starts off selected, so typing replaces it (a file's name without its ending). */
    selectUpTo: Int = initial.length,
    onDismiss: () -> Unit,
    /** Called on the main thread; anything slow in it goes elsewhere. Gives back what was wrong, or null. */
    onSubmit: suspend (String) -> String?,
) {
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, selectUpTo.coerceIn(0, initial.length)))) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    fun submit() {
        if (working) return
        working = true
        scope.launch {
            val problem = try { onSubmit(value.text) } finally { working = false }
            if (problem == null) onDismiss() else error = problem
        }
    }
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it; error = null },
                    label = { Text(label) },
                    singleLine = true,
                    isError = error != null,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                val e = error
                if (e != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(e, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { submit() }, enabled = !working) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !working) { Text("Cancel") } },
    )
    LaunchedEffect(Unit) { try { focus.requestFocus() } catch (_: Exception) {} }
}

/** A screen with a title bar and a back arrow. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Page(
    title: String,
    nav: Nav,
    actions: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                },
                actions = { actions() },
            )
        },
        content = content,
    )
}

/** A small heading above a group of settings. */
@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 6.dp),
    )
}

/** One line in a settings page: a title, a line saying what it does, and something on the right. */
@Composable
fun SettingRow(
    title: String,
    detail: String = "",
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null && enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(18.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
            )
            if (detail.isNotEmpty()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.4f),
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

@Composable
fun SwitchRow(title: String, detail: String = "", checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    SettingRow(
        title = title,
        detail = detail,
        enabled = enabled,
        onClick = { onChange(!checked) },
        trailing = { Switch(checked = checked, onCheckedChange = onChange, enabled = enabled) },
    )
}

/** The round camera button. Bright violet in both themes, so it is always the obvious thing to tap. */
@Composable
fun ShootButton(label: String, onClick: () -> Unit) {
    val dark = isDarkNow()
    androidx.compose.material3.FloatingActionButton(
        onClick = onClick,
        containerColor = if (dark) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
        contentColor = if (dark) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
    ) { Icon(androidx.compose.material.icons.Icons.Rounded.PhotoCamera, label) }
}

/** Today, as a number that changes at midnight, on coming back to the app, and when the phone's time zone changes. */
@Composable
fun rememberDay(): Long {
    var day by remember { mutableStateOf(java.time.LocalDate.now().toEpochDay()) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        day = java.time.LocalDate.now().toEpochDay()
        onPauseOrDispose { }
    }
    LaunchedEffect(day) {
        val now = java.time.ZonedDateTime.now()
        val next = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
        kotlinx.coroutines.delay(java.time.Duration.between(now, next).toMillis() + 500)
        day = java.time.LocalDate.now().toEpochDay()
    }
    return day
}
