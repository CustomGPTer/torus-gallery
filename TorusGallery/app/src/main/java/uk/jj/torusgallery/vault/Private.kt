// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.vault

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

enum class PState { NONE, LOCKED, OPEN }

/** "PIN" or "password", as it reads in a sentence. */
fun word(method: String): String = if (method == "PIN") "PIN" else "password"

sealed class Unlock {
    data object Ok : Unlock()
    data object Wrong : Unlock()
    class Wait(val ms: Long) : Unlock()
    class Failed(val message: String) : Unlock()
}

class IntruderEntry(val file: File, val time: Long, val source: String, val photo: ByteArray?)

/** The Private album's own settings. Nothing secret is kept here. */
object PrivatePrefs {
    private lateinit var sp: SharedPreferences
    fun init(c: Context) { sp = c.getSharedPreferences("private_settings", Context.MODE_PRIVATE).also { load(it) } }

    /** Seconds with no touch before the Private album locks itself. 0 = never. */
    var idleSeconds by mutableIntStateOf(30); private set
    /** Seconds away from the app before it locks. 0 = straight away. */
    var leaveSeconds by mutableIntStateOf(0); private set
    var intruderPhoto by mutableStateOf(false); private set
    /** The backup reminder is not shown again before this time. */
    var remindAfter by mutableStateOf(0L); private set
    var seenIntruders by mutableIntStateOf(0); private set
    /** A recovery code was shown but never confirmed as written down (the album locked first). */
    var codePending by mutableStateOf(false); private set

    private fun load(s: SharedPreferences) {
        idleSeconds = s.getInt("idleSeconds", 30)
        leaveSeconds = s.getInt("leaveSeconds", 0)
        intruderPhoto = s.getBoolean("intruderPhoto", false)
        remindAfter = s.getLong("remindAfter", 0L)
        seenIntruders = s.getInt("seenIntruders", 0)
        codePending = s.getBoolean("codePending", false)
    }

    fun updateIdle(v: Int) { idleSeconds = v; sp.edit().putInt("idleSeconds", v).apply() }
    fun updateLeave(v: Int) { leaveSeconds = v; sp.edit().putInt("leaveSeconds", v).apply() }
    fun updateIntruderPhoto(v: Boolean) { intruderPhoto = v; sp.edit().putBoolean("intruderPhoto", v).apply() }
    fun snoozeReminder(until: Long) { remindAfter = until; sp.edit().putLong("remindAfter", until).apply() }
    fun updateSeen(v: Int) { seenIntruders = v; sp.edit().putInt("seenIntruders", v).apply() }
    fun updateCodePending(v: Boolean) { codePending = v; sp.edit().putBoolean("codePending", v).apply() }
    fun reset() { sp.edit().clear().apply(); load(sp) }
}

/** One locked space: the real Private album, or the decoy that a second PIN opens. */
class Space(val files: VaultFiles) {
    var keyFile: KeyFile? = null
    val exists: Boolean get() = keyFile != null
}

/**
 * The Private album: photos and videos encrypted inside the app, opened only with the PIN or
 * password (or a fingerprint), with a recovery code for a forgotten PIN and an optional decoy PIN.
 *
 * The real album and the decoy are two separate stores with separate keys. Which one a PIN opens
 * is decided only by which key it unlocks, so nothing on screen says a decoy exists.
 */
object Private {
    const val MIN_PIN = 6
    const val MIN_PASSWORD = 8
    const val BIN_DAYS = 30
    private const val DAY = 24L * 3600 * 1000

    lateinit var app: Context
        private set
    private lateinit var guard: SharedPreferences
    lateinit var real: Space
        private set
    lateinit var decoy: Space
        private set

    var binderFactory: () -> DeviceBinder = { KeystoreBinder(app) }
    var bioKeyRemover: () -> Unit = { Bio.removeKey() }
    /** Makes a small preview picture of a photo or video file. Swapped in tests. */
    var thumbMaker: (File, Boolean) -> ByteArray? = { f, video -> Thumbs.make(f, video) }

    var state by mutableStateOf(PState.NONE)
        private set
    /** True while the decoy, not the real album, is the one open. */
    var decoyOpen by mutableStateOf(false)
        private set
    /** Goes up each time the album is opened, so pictures from an earlier opening are never reused. */
    var generation by mutableIntStateOf(0)
        private set

    @Volatile var store: VaultStore? = null
        private set
    private val emptyIndex = MutableStateFlow(VaultIndex())
    val index: StateFlow<VaultIndex> get() = store?.index ?: emptyIndex
    @Volatile private var mk: ByteArray? = null
    private var openSpace: Space? = null

    /** After opening with the recovery code: ask for a new PIN or password before anything else. */
    var mustSetNewSecret by mutableStateOf(false)

    val onLock = ArrayList<() -> Unit>()

    // ---------- Auto-lock ----------
    @Volatile private var lastTouch = 0L
    @Volatile private var leftAt = -1L
    /** Set while the app has handed over to the phone for a moment (choosing a backup file), so leaving does not lock. */
    @Volatile var holdOpen = false
    /** Set while a private video is playing, so the album does not lock under it. */
    @Volatile var keepAwake = false
    /**
     * Set while the album is moving, copying or backing up files. Sitting idle does not lock it then (a long
     * move would otherwise stop part way); the screen going off, leaving the app or Lock still do.
     */
    @Volatile var working = false

    fun init(context: Context) {
        if (::app.isInitialized && app === context.applicationContext) return
        store?.close(); store = null; mk = null; openSpace = null
        app = context.applicationContext
        PrivatePrefs.init(app)
        guard = app.getSharedPreferences("private_guard", Context.MODE_PRIVATE)
        val root = File(app.filesDir, "private")
        real = Space(VaultFiles(File(root, "main")))
        decoy = Space(VaultFiles(File(root, "other")))
        reload()
    }

    /** Reads the key files again. Used at start and by the tests. */
    fun reload() {
        for (s in listOf(real, decoy)) {
            val tmp = File(s.files.root, "keys.tmp")
            if (!s.files.keys.exists() && tmp.exists()) tmp.renameTo(s.files.keys)
            s.keyFile = readKeyFile(s.files.keys) ?: readKeyFile(File(s.files.root, "keys.bak"))
        }
        // Files with no key file are the remains of a restore that was never finished.
        if (!real.files.exists() && real.files.root.exists()) real.files.root.deleteRecursively()
        if (!decoy.files.exists() && decoy.files.root.exists()) decoy.files.root.deleteRecursively()
        if (!real.exists && decoy.files.root.exists()) decoy.files.root.deleteRecursively().also { decoy.keyFile = null }
        state = if (real.files.exists()) PState.LOCKED else PState.NONE
        decoyOpen = false
    }

    private fun readKeyFile(f: File): KeyFile? = try {
        if (f.exists()) J.decodeFromString(KeyFile.serializer(), f.readText()) else null
    } catch (_: Exception) {
        null
    }

    private fun saveKeyFile(s: Space, kf: KeyFile) {
        s.files.mkdirs()
        val bytes = J.encodeToString(KeyFile.serializer(), kf).toByteArray()
        val tmp = File(s.files.root, "keys.tmp")
        SyncOnClose(FileOutputStream(tmp)).use { it.write(bytes) }
        if (!tmp.renameTo(s.files.keys)) throw java.io.IOException("Could not save the keys")
        try { SyncOnClose(FileOutputStream(File(s.files.root, "keys.bak"))).use { it.write(bytes) } } catch (_: Exception) {}
        s.keyFile = kf
    }

    val isOpen: Boolean get() = state == PState.OPEN
    val hasDecoy: Boolean get() = decoy.exists
    val method: String get() = (openSpace ?: real).keyFile?.method ?: "PIN"
    val realMethod: String get() = real.keyFile?.method ?: "PIN"
    val hasBio: Boolean get() = real.keyFile?.bio != null

    private fun bootCount(): Int = try {
        Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT)
    } catch (_: Exception) {
        -1
    }

    /** Fingerprint is only offered once the PIN or password has been used since the phone was switched on. */
    val bioAllowedNow: Boolean
        get() = hasBio && guard.getInt("secretBoot", -2) == bootCount() && remainingWaitMs() == 0L

    /** Waits use the phone's running clock, which cannot be changed, so altering the date does not shorten them. */
    private fun rt(): Long = SystemClock.elapsedRealtime()

    fun remainingWaitMs(): Long {
        val len = guard.getLong("lockLen", 0)
        if (len <= 0L) return 0
        val start = guard.getLong("lockStart", 0)
        val boot = guard.getInt("lockBoot", -2)
        val now = rt()
        val b = bootCount()
        if (b != boot || now < start) {
            guard.edit().putLong("lockStart", now).putInt("lockBoot", b).apply()
            return len
        }
        return (len - (now - start)).coerceAtLeast(0)
    }

    val failCount: Int get() = guard.getInt("fails", 0)

    fun secretProblem(method: String, secret: CharArray): String? = when {
        method == "PIN" && secret.any { it !in '0'..'9' } -> "A PIN is numbers only."
        method == "PIN" && secret.size < MIN_PIN -> "Use at least $MIN_PIN digits."
        method == "PIN" && secret.toSet().size == 1 -> "Use more than one number."
        method == "PIN" && String(secret) in WEAK_PINS -> "That PIN is one of the first anyone would try."
        method != "PIN" && secret.size < MIN_PASSWORD -> "Use at least $MIN_PASSWORD characters."
        else -> null
    }

    private val WEAK_PINS = setOf("123456", "654321", "123123", "121212", "112233", "123321", "012345", "234567", "1234567", "12345678", "87654321", "696969", "159753", "147258", "102030")

    // ---------- Creating, opening, locking ----------

    /** Makes the Private album. With [restoredMk] the files of a restored backup are already in place. Returns the recovery code. */
    @Synchronized
    fun create(method: String, secret: CharArray, restoredMk: ByteArray? = null): String {
        real.files.mkdirs()
        val key = restoredMk ?: Rng.bytes(32)
        val vaultId = Rng.bytes(16)
        val primary = KeySlots.create(secret, key, vaultId, "primary", binderFactory())
        val code = RecoveryCode.generate()
        val recovery = KeySlots.create(RecoveryCode.normalise(code), key, vaultId, "recovery", null)
        val s = VaultStore(real.files, key)
        s.load()
        var pub = s.index.value.sealPub
        if (pub == null || s.index.value.sealPriv == null) {
            val (p, q) = SealedBox.newKeyPair()
            s.update { it.copy(sealPub = p.b64(), sealPriv = q.b64()) }
            pub = p.b64()
        }
        saveKeyFile(real, KeyFile(vaultId = vaultId.b64(), method = method, primary = primary, recovery = recovery, sealPub = pub))
        guard.edit().clear().putInt("secretBoot", bootCount()).apply()
        becomeOpen(real, s, key, usedSecret = true)
        return code
    }

    /**
     * Tries the PIN or password against the real album, then the decoy. [onWrong] runs after a wrong try
     * (it takes the break-in photo when that is switched on) and gets the log entry the photo belongs to.
     */
    @Synchronized
    fun unlock(secret: CharArray, onWrong: ((File?) -> Unit)? = null): Unlock {
        val kf = real.keyFile ?: return Unlock.Failed("The Private album's key file could not be read. Restart the phone and try again. Nothing has been deleted.")
        if (isOpen) return Unlock.Ok
        val wait = remainingWaitMs()
        if (wait > 0) return Unlock.Wait(wait)
        val binder = binderFactory()
        try {
            val key = KeySlots.open(kf.primary, secret, kf.vaultId.unb64(), "primary", binder)
            if (key != null) return openWith(real, key, usedSecret = true)
            val dk = decoy.keyFile
            if (dk != null) {
                val dkey = KeySlots.open(dk.primary, secret, dk.vaultId.unb64(), "primary", binder)
                if (dkey != null) {
                    logIntruder("The decoy PIN or password was used", null)
                    return openWith(decoy, dkey, usedSecret = false)
                }
            }
        } catch (_: DeviceKeyException) {
            return Unlock.Failed("This phone's security key could not be used. Use your recovery code instead.")
        } catch (_: OutOfMemoryError) {
            System.gc()
            return Unlock.Failed("The phone is short of memory. Close other apps and try again.")
        } catch (e: Exception) {
            return Unlock.Failed("Could not check: ${e.message}")
        }
        val fails = failCount + 1
        val w = Throttle.waitSeconds(fails) * 1000
        guard.edit().putInt("fails", fails).putLong("lockLen", w).putLong("lockStart", rt()).putInt("lockBoot", bootCount()).apply()
        val entry = logIntruder("A wrong ${word(kf.method)} was typed", null)
        onWrong?.invoke(entry)
        return Unlock.Wrong
    }

    /** Opens the real album with the recovery code. A new PIN or password must be chosen straight after. */
    @Synchronized
    fun unlockWithRecovery(code: String): Unlock {
        val kf = real.keyFile ?: return Unlock.Failed("There is no Private album on this phone.")
        val wait = remainingWaitMs()
        if (wait > 0) return Unlock.Wait(wait)
        val slot = kf.recovery ?: return Unlock.Failed("There is no recovery code for this album.")
        val key = try {
            KeySlots.open(slot, RecoveryCode.normalise(code), kf.vaultId.unb64(), "recovery", null)
        } catch (e: Exception) {
            return Unlock.Failed("Could not check: ${e.message}")
        }
        if (key == null) {
            val fails = failCount + 1
            guard.edit().putInt("fails", fails).putLong("lockLen", Throttle.waitSeconds(fails) * 1000).putLong("lockStart", rt()).putInt("lockBoot", bootCount()).apply()
            logIntruder("A wrong recovery code was typed", null)
            return Unlock.Wrong
        }
        val r = openWith(real, key, usedSecret = false)
        if (r == Unlock.Ok) mustSetNewSecret = true
        return r
    }

    /** Opens the real album with the key the fingerprint sensor released. */
    @Synchronized
    fun unlockWithBio(key: ByteArray): Unlock = openWith(real, key, usedSecret = false)

    private fun openWith(space: Space, key: ByteArray, usedSecret: Boolean): Unlock = try {
        val s = VaultStore(space.files, key)
        s.load()
        becomeOpen(space, s, key, usedSecret)
        Unlock.Ok
    } catch (e: Exception) {
        Unlock.Failed(e.message ?: "The Private album could not be opened.")
    }

    private fun becomeOpen(space: Space, s: VaultStore, key: ByteArray, usedSecret: Boolean) {
        store = s
        mk = key
        openSpace = space
        val e = guard.edit().putInt("fails", 0).putLong("lockLen", 0)
        if (usedSecret && space === real) e.putInt("secretBoot", bootCount())
        e.apply()
        purgeBin()
        lastTouch = rt()
        leftAt = -1L
        generation++
        decoyOpen = space === decoy
        state = PState.OPEN
    }

    @Synchronized
    fun lock() {
        if (state != PState.OPEN) return
        store?.close()
        store = null
        mk?.fill(0)
        mk = null
        openSpace = null
        mustSetNewSecret = false
        keepAwake = false
        decoyOpen = false
        state = PState.LOCKED
        onLock.toList().forEach { try { it() } catch (_: Exception) {} }
    }

    // ---------- Auto-lock ----------

    fun touch() { lastTouch = rt() }

    /** Called about once a second while the app is on screen. */
    fun checkIdle() {
        if (!isOpen || keepAwake || working) { lastTouch = rt(); return }
        val idle = PrivatePrefs.idleSeconds
        if (idle > 0 && rt() - lastTouch >= idle * 1000L) lock()
    }

    fun onAppStop() {
        leftAt = rt()
        if (isOpen && PrivatePrefs.leaveSeconds == 0 && !holdOpen) lock()
    }

    fun onAppStart() {
        if (isOpen && !holdOpen && leftAt >= 0 && rt() - leftAt >= PrivatePrefs.leaveSeconds * 1000L) lock()
        holdOpen = false
        leftAt = -1L
        lastTouch = rt()
    }

    fun onScreenOff() = lock()

    // ---------- Changing the keys ----------

    /** True when [secret] already opens the space that is not open now. Stops the real and decoy PINs being the same. */
    private fun clashesWithOther(secret: CharArray): Boolean {
        val other = if (openSpace === decoy) real else decoy
        val kf = other.keyFile ?: return false
        return try {
            KeySlots.open(kf.primary, secret, kf.vaultId.unb64(), "primary", binderFactory()) != null
        } catch (_: Exception) {
            false
        }
    }

    /** Returns null when done, or why not. */
    @Synchronized
    fun changeSecret(method: String, secret: CharArray): String? {
        val space = openSpace ?: return "The Private album is locked."
        val kf = space.keyFile ?: return "The Private album is locked."
        val key = mk ?: return "The Private album is locked."
        secretProblem(method, secret)?.let { return it }
        if (clashesWithOther(secret)) return "Choose a different ${if (method == "PIN") "PIN" else "password"}."
        val primary = KeySlots.create(secret, key, kf.vaultId.unb64(), "primary", binderFactory())
        saveKeyFile(space, kf.copy(method = method, primary = primary))
        if (space === real) guard.edit().putInt("secretBoot", bootCount()).apply()
        mustSetNewSecret = false
        return null
    }

    @Synchronized
    fun newRecoveryCode(): String {
        check(openSpace === real) { "Not available" }
        val kf = real.keyFile ?: throw IllegalStateException("No Private album")
        val key = mk ?: throw IllegalStateException("Locked")
        val code = RecoveryCode.generate()
        saveKeyFile(real, kf.copy(recovery = KeySlots.create(RecoveryCode.normalise(code), key, kf.vaultId.unb64(), "recovery", null)))
        return code
    }

    /** Hands the main key to [seal], which encrypts it with the fingerprint-protected key. */
    @Synchronized
    fun enableBio(seal: (ByteArray) -> BioSlot) {
        check(openSpace === real) { "Not available" }
        val kf = real.keyFile ?: throw IllegalStateException("No Private album")
        val key = mk ?: throw IllegalStateException("Locked")
        saveKeyFile(real, kf.copy(bio = seal(key)))
    }

    @Synchronized
    fun disableBio() {
        val kf = real.keyFile ?: return
        if (kf.bio != null) saveKeyFile(real, kf.copy(bio = null))
        bioKeyRemover()
    }

    /** Sets up, or changes, the decoy PIN or password. Only from the real album. Returns null when done, or why not. */
    @Synchronized
    fun setDecoy(method: String, secret: CharArray): String? {
        if (openSpace !== real || !isOpen) return "Open the Private album first."
        secretProblem(method, secret)?.let { return it }
        val kf = real.keyFile ?: return "Open the Private album first."
        val same = try {
            KeySlots.open(kf.primary, secret, kf.vaultId.unb64(), "primary", binderFactory()) != null
        } catch (_: Exception) {
            false
        }
        if (same) return "The decoy must be different from your real ${word(kf.method)}."
        val existing = decoy.keyFile
        if (existing != null) {
            // Keep what is already in the decoy: lock its key again with the new secret.
            val old = decoyKey() ?: return "The decoy could not be changed. Remove it and set it up again."
            val primary = KeySlots.create(secret, old, existing.vaultId.unb64(), "primary", binderFactory())
            saveKeyFile(decoy, existing.copy(method = method, primary = primary))
            old.fill(0)
            return null
        }
        val key = Rng.bytes(32)
        val vaultId = Rng.bytes(16)
        val primary = KeySlots.create(secret, key, vaultId, "primary", binderFactory())
        decoy.files.mkdirs()
        VaultStore(decoy.files, key).also { it.load(); it.update { i -> i }; it.close() }
        saveKeyFile(decoy, KeyFile(vaultId = vaultId.b64(), method = method, primary = primary, recovery = null, sealPub = kf.sealPub))
        guard.edit().putString("decoySealed", Aead.seal(mk!!, key, DECOY_AAD).b64()).apply()
        key.fill(0)
        return null
    }

    /** The decoy's key, kept sealed with the real album's key, so only the real album can change the decoy PIN. */
    private fun decoyKey(): ByteArray? {
        val sealed = guard.getString("decoySealed", null) ?: return null
        val key = mk ?: return null
        return Aead.open(key, sealed.unb64(), DECOY_AAD)
    }

    private val DECOY_AAD = "torusgallery/decoy".toByteArray()

    @Synchronized
    fun removeDecoy() {
        if (openSpace !== real) return
        decoy.files.root.deleteRecursively()
        decoy.keyFile = null
        guard.edit().remove("decoySealed").apply()
    }

    // ---------- Backup ----------

    fun backupTo(out: OutputStream, password: CharArray, progress: (Long, Long) -> Unit = { _, _ -> }) {
        val key = mk ?: throw IllegalStateException("Locked")
        val s = store ?: throw IllegalStateException("Locked")
        val space = openSpace ?: throw IllegalStateException("Locked")
        s.update { it.copy(lastBackup = System.currentTimeMillis()) }
        Backup.write(out, password, key, space.files, progress)
    }

    /** Unpacks a backup into the empty real album and returns its main key; [create] must follow with a new PIN. */
    fun restoreFrom(inp: InputStream, password: CharArray, total: Long, progress: (Long, Long) -> Unit = { _, _ -> }): ByteArray {
        check(!real.exists) { "There is already a Private album on this phone" }
        if (real.files.root.exists()) real.files.root.deleteRecursively()
        return Backup.restore(inp, password, real.files, total, progress)
    }

    fun backupDue(now: Long = System.currentTimeMillis()): Boolean {
        if (decoyOpen) return false
        val idx = index.value
        val live = idx.items.filter { it.deletedAt == null }
        if (live.isEmpty() || now < PrivatePrefs.remindAfter) return false
        val last = idx.lastBackup
        return if (last == null) now - live.minOf { it.added } >= 7 * DAY else now - last >= 30 * DAY
    }

    // ---------- Removing it all ----------

    /** Destroys the keys first, so the stored files cannot be read even before they are deleted. */
    @Synchronized
    fun deleteAll() {
        store?.close(); store = null
        mk?.fill(0); mk = null
        openSpace = null
        for (s in listOf(real, decoy)) {
            s.files.keys.delete()
            File(s.files.root, "keys.bak").delete()
            File(s.files.root, "keys.tmp").delete()
            s.keyFile = null
        }
        try { binderFactory().destroy() } catch (_: Exception) {}
        try { bioKeyRemover() } catch (_: Exception) {}
        File(app.filesDir, "private").deleteRecursively()
        guard.edit().clear().apply()
        PrivatePrefs.reset()
        mustSetNewSecret = false
        decoyOpen = false
        state = PState.NONE
        onLock.toList().forEach { try { it() } catch (_: Exception) {} }
    }

    // ---------- Break-in log: written while locked, readable only inside the real album ----------

    fun logIntruder(source: String, photo: ByteArray?, time: Long = System.currentTimeMillis()): File? {
        val pub = real.keyFile?.sealPub ?: return null
        return try {
            val bos = ByteArrayOutputStream()
            DataOutputStream(bos).use {
                it.writeLong(time); it.writeUTF(source)
                it.writeInt(photo?.size ?: 0)
                if (photo != null) it.write(photo)
            }
            real.files.intruder.mkdirs()
            val f = File(real.files.intruder, "$time-${Rng.bytes(4).hex()}.bin")
            f.writeBytes(SealedBox.seal(pub.unb64(), bos.toByteArray()))
            val all = real.files.intruder.listFiles()?.sortedBy { it.name }
            if (all != null && all.size > 100) all.take(all.size - 100).forEach { it.delete() }
            f
        } catch (_: Exception) {
            null
        }
    }

    /** Adds the photo to the entry just written for the same wrong try. */
    fun attachIntruderPhoto(entry: File?, photo: ByteArray) {
        val time = entry?.name?.substringBefore('-')?.toLongOrNull() ?: System.currentTimeMillis()
        val source = readOne(entry)?.source ?: "A wrong PIN or password was typed"
        if (logIntruder(source, photo, time) != null) entry?.delete()
    }

    private fun readOne(f: File?): IntruderEntry? {
        f ?: return null
        val idx = if (openSpace === real) store?.index?.value else null
        val priv = idx?.sealPriv?.unb64() ?: return IntruderEntry(f, 0, "A wrong PIN or password was typed", null)
        val pub = idx.sealPub?.unb64() ?: return null
        val plain = SealedBox.open(priv, pub, f.readBytes()) ?: return null
        return try {
            val d = DataInputStream(plain.inputStream())
            val time = d.readLong(); val src = d.readUTF(); val n = d.readInt()
            val photo = if (n > 0) ByteArray(n).also { d.readFully(it) } else null
            IntruderEntry(f, time, src, photo)
        } catch (_: Exception) {
            null
        }
    }

    fun intruderCount(): Int = real.files.intruder.listFiles()?.size ?: 0

    fun readIntruders(): List<IntruderEntry> {
        if (openSpace !== real) return emptyList()
        return real.files.intruder.listFiles()?.sortedByDescending { it.name }?.mapNotNull { readOne(it) } ?: emptyList()
    }

    fun clearIntruders() {
        real.files.intruder.listFiles()?.forEach { it.delete() }
        PrivatePrefs.updateSeen(0)
    }

    // ---------- What is inside ----------

    fun requireStore(): VaultStore = store ?: throw IllegalStateException("The Private album is locked.")

    private fun purgeBin() {
        val s = store ?: return
        val cutoff = System.currentTimeMillis() - BIN_DAYS * DAY
        val old = s.index.value.items.filter { it.deletedAt != null && it.deletedAt < cutoff }
        if (old.isEmpty()) return
        try {
            val ids = old.map { it.id }.toSet()
            s.update { idx -> idx.copy(items = idx.items.filter { it.id !in ids }) }
            old.forEach { s.deleteBlob(it.id) }
        } catch (_: Exception) {
        }
        s.removeOrphans()
    }

    fun trash(ids: Collection<String>) {
        val now = System.currentTimeMillis()
        val set = ids.toSet()
        requireStore().update { idx -> idx.copy(items = idx.items.map { if (it.id in set) it.copy(deletedAt = now) else it }) }
    }

    fun untrash(ids: Collection<String>) {
        val set = ids.toSet()
        requireStore().update { idx -> idx.copy(items = idx.items.map { if (it.id in set) it.copy(deletedAt = null) else it }) }
    }

    fun deleteForever(ids: Collection<String>) {
        val s = requireStore()
        val set = ids.toSet()
        s.update { idx -> idx.copy(items = idx.items.filter { it.id !in set }) }
        set.forEach { s.deleteBlob(it) }
    }

    fun setFavourite(ids: Collection<String>, on: Boolean) {
        val set = ids.toSet()
        requireStore().update { idx -> idx.copy(items = idx.items.map { if (it.id in set) it.copy(favourite = on) else it }) }
    }

    fun item(id: String): VItem? = index.value.items.firstOrNull { it.id == id }

    fun openStream(id: String): InputStream = requireStore().openBlob(id)
    fun openSeekable(id: String) = requireStore().openSeekable(id)
    fun thumb(id: String): ByteArray? = store?.readThumb(id)

    fun usedBytes(): Long = store?.usedBytes() ?: 0L

    /** One file going in: its bytes, its details, and whether its original should be removed once it is safely inside. */
    class Incoming(
        val name: String,
        val mime: String,
        val video: Boolean,
        val modified: Long,
        val taken: Long,
        val width: Int,
        val height: Int,
        val durationMs: Long,
        val origPath: String?,
        val open: () -> InputStream,
        val thumb: () -> ByteArray?,
        /** The gallery file to delete once it is stored, or null to leave the original alone. */
        val removeAfter: File?,
    )

    /** [stopped]: how many were not reached because the album locked part way (they are left where they were). */
    class AddResult(val added: Int, val failed: List<String>, val removed: List<File>, val notRemoved: List<File>, val stopped: Int = 0)

    /**
     * Encrypts each file into the album, reads it back to check it, saves the list, and only then
     * deletes the original. Works in batches so a crash part-way never loses a photo.
     */
    fun add(incoming: List<Incoming>, progress: (Int, Int) -> Unit = { _, _ -> }): AddResult {
        val s = requireStore()
        val failed = ArrayList<String>()
        val removed = ArrayList<File>()
        val notRemoved = ArrayList<File>()
        var added = 0
        var stopped = 0
        incoming.chunked(8).forEachIndexed { batchNo, batch ->
            val made = ArrayList<Pair<VItem, File?>>()
            batch.forEachIndexed { i, inc ->
                // Locked part way (screen off, Lock pressed): the rest are left exactly where they are.
                if (store !== s) {
                    stopped++
                    return@forEachIndexed
                }
                progress(batchNo * 8 + i, incoming.size)
                val id = Rng.id()
                try {
                    val size = inc.open().use { s.addBlob(id, it) }
                    val t = try { inc.thumb() } catch (_: Throwable) { null }
                    if (t != null) s.writeThumb(id, t)
                    made.add(
                        VItem(
                            id = id, name = inc.name, mime = inc.mime, size = size,
                            kind = if (inc.video) Kind.VIDEO else Kind.PHOTO,
                            added = System.currentTimeMillis(), modified = inc.modified, taken = inc.taken,
                            origPath = inc.origPath, width = inc.width, height = inc.height,
                            durationMs = inc.durationMs, hasThumb = t != null,
                        ) to inc.removeAfter,
                    )
                } catch (e: Throwable) {
                    s.deleteBlob(id)
                    if (store !== s) stopped++ else failed.add(inc.name)
                }
            }
            if (made.isNotEmpty()) {
                try {
                    s.update { idx -> idx.copy(items = idx.items + made.map { it.first }) }
                } catch (e: IllegalStateException) {
                    // Locked between storing and listing them: they were not listed, so their originals stay.
                    for ((item, _) in made) s.deleteBlob(item.id)
                    stopped += made.size
                    return@forEachIndexed
                }
                added += made.size
                for ((_, f) in made) {
                    if (f == null) continue
                    if (f.delete() || !f.exists()) removed.add(f) else notRemoved.add(f)
                }
            }
        }
        progress(incoming.size, incoming.size)
        return AddResult(added, failed, removed, notRemoved, stopped)
    }

    /** Decrypts an item to [dest] (written under a hidden name first, so no gallery shows it half done). */
    fun writeOut(item: VItem, dest: File) {
        val tmp = File(dest.parentFile, ".making_" + dest.name)
        dest.parentFile?.mkdirs()
        try {
            openStream(item.id).use { inp -> SyncOnClose(FileOutputStream(tmp)).use { inp.copyTo(it, 1 shl 18) } }
            if (tmp.length() != item.size) throw java.io.IOException("Size check failed")
            if (!tmp.renameTo(dest)) throw java.io.IOException("Could not name the file")
            dest.setLastModified(item.modified)
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
    }
}
