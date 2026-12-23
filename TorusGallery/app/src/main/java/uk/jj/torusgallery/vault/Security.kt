// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.vault

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val KS = "AndroidKeyStore"
private const val BIND_ALIAS = "torusgallery_private_bind_v1"
private const val BIO_ALIAS = "torusgallery_private_bio_v1"

private fun keyStore(): KeyStore = KeyStore.getInstance(KS).apply { load(null) }

private fun generate(spec: (Boolean) -> KeyGenParameterSpec, context: Context, tryStrongBox: Boolean = true): SecretKey {
    val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KS)
    val hasStrongBox = tryStrongBox && context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
    if (hasStrongBox) {
        try {
            gen.init(spec(true))
            return gen.generateKey()
        } catch (_: StrongBoxUnavailableException) {
        } catch (_: Exception) {
        }
    }
    gen.init(spec(false))
    return gen.generateKey()
}

/**
 * A key that never leaves the phone's security chip. The Private album's main key is locked with it
 * as well as with the PIN or password, so a copy of the phone's storage is useless on another device.
 */
class KeystoreBinder(private val context: Context) : DeviceBinder {
    private fun key(create: Boolean): SecretKey {
        (keyStore().getKey(BIND_ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) throw IllegalStateException("Device key is missing")
        return generate({ strong ->
            KeyGenParameterSpec.Builder(BIND_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .apply { if (strong) setIsStrongBoxBacked(true) }
                .build()
        }, context)
    }

    override fun wrap(data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(true))
        return c.iv + c.doFinal(data)
    }

    override fun unwrap(data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, data, 0, 12))
        return c.doFinal(data, 12, data.size - 12)
    }

    override fun destroy() {
        try { keyStore().deleteEntry(BIND_ALIAS) } catch (_: Exception) {}
    }

    fun inStrongBox(): Boolean = try {
        val k = keyStore().getKey(BIND_ALIAS, null) as? SecretKey
        if (k == null) false else {
            val f = javax.crypto.SecretKeyFactory.getInstance(k.algorithm, KS)
            val info = f.getKeySpec(k, android.security.keystore.KeyInfo::class.java) as android.security.keystore.KeyInfo
            if (Build.VERSION.SDK_INT >= 31) info.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX else false
        }
    } catch (_: Exception) {
        false
    }
}

/**
 * Fingerprint unlock for the Private album. The main key is locked with a key the phone's security
 * chip only releases after a successful scan. Adding or removing a fingerprint on the phone cancels it.
 */
object Bio {
    fun available(c: Context): Boolean = try {
        c.getSystemService(BiometricManager::class.java)
            ?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    } catch (_: Exception) {
        false
    }

    fun removeKey() {
        try { keyStore().deleteEntry(BIO_ALIAS) } catch (_: Exception) {}
    }

    private fun newKey(c: Context): SecretKey {
        removeKey()
        return generate({ _ ->
            KeyGenParameterSpec.Builder(BIO_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true)
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                .build()
        }, c, tryStrongBox = false)
    }

    fun enrolCipher(c: Context): Cipher {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, newKey(c))
        return cipher
    }

    fun slotFrom(cipher: Cipher, mk: ByteArray): BioSlot = BioSlot(cipher.iv.b64(), cipher.doFinal(mk).b64())

    /**
     * Null when fingerprints were added or removed since it was switched on (or its key has gone); it must then be set up
     * again. Any other trouble is thrown, because it may well work on the next try.
     */
    @Throws(Exception::class)
    fun unlockCipher(slot: BioSlot): Cipher? = try {
        val key = keyStore().getKey(BIO_ALIAS, null) as? SecretKey
        if (key == null) null else Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, slot.iv.unb64()))
        }
    } catch (_: KeyPermanentlyInvalidatedException) {
        null
    }

    /** Asks for a fingerprint that releases [cipher]. [onFail] gets null when the person simply cancelled. */
    fun prompt(
        activity: Activity, title: String, subtitle: String, cipher: Cipher,
        onOk: (Cipher) -> Unit, onFail: (String?) -> Unit,
    ) {
        try {
            val p = BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButton("Use PIN or password", activity.mainExecutor) { _, _ -> onFail(null) }
                .setConfirmationRequired(false)
                .build()
            p.authenticate(
                BiometricPrompt.CryptoObject(cipher), CancellationSignal(), activity.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        val c = result.cryptoObject?.cipher
                        if (c != null) onOk(c) else onFail("The fingerprint sensor did not release the key.")
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        val quiet = errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
                            errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                        onFail(if (quiet) null else errString.toString())
                    }
                },
            )
        } catch (e: Exception) {
            onFail(e.message)
        }
    }
}

/** A rough check for a rooted phone, where other software could read the Private album while it is open. */
object RootCheck {
    fun rooted(): Boolean {
        val paths = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/system/app/Superuser.apk",
            "/data/adb/magisk", "/sbin/magisk", "/system/bin/magisk", "/data/adb/ksu", "/data/adb/ap",
            "/vendor/bin/su", "/product/bin/su", "/debug_ramdisk/su",
        )
        if (paths.any { try { File(it).exists() } catch (_: Exception) { false } }) return true
        if (Build.TAGS?.contains("test-keys") == true) return true
        val path = System.getenv("PATH") ?: ""
        return path.split(":").any { try { File(it, "su").exists() } catch (_: Exception) { false } }
    }
}
