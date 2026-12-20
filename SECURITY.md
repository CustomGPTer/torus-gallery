# Torus Gallery security

This page explains how Torus Gallery protects photos in its Private album, in plain terms, with pointers to the code so anyone can check it.

## What the Private album protects against

- **Someone picking up your phone.** The Private album opens only with its own PIN or password, with optional fingerprint unlock, and can show a decoy album for a different PIN.
- **Someone copying the app's files.** Photos and videos moved into the Private album are encrypted, and are useless without your password and your phone.
- **Leaks through the system.** Private screens are hidden from screenshots and the recent-apps preview.

## How the Private album is encrypted

1. **Your password is stretched with Argon2id** (up to 64 MiB of memory and 3 passes, with a random salt) (`vault/Crypto.kt`, `vault/Store.kt`).
2. **Files are encrypted with AES-256-GCM in streaming chunks** (Google Tink), so videos play without being decrypted in full first (`vault/Crypto.kt`).
3. **A second lock in the phone's security chip.** The album key is wrapped again by a key in Android Keystore (StrongBox where the phone has one) (`vault/Security.kt`).

## On-device features

Text search, labels and face grouping run on the phone (Google ML Kit, and SFace with ONNX Runtime). Places use a built-in offline map. Torus Gallery has no internet permission, so none of this leaves your phone.

## Check the APK matches this code

Every release is checked automatically: the **Verify release** workflow builds Torus Gallery from this source and compares every file inside the published APK with its own build. The only files allowed to differ are the signature files, which only the original signing key can make, and Android's start-up speed hints in `assets/dexopt/`, which the build tools write slightly differently on each machine. You can run the same check yourself with `.github/verify_apk.py`.

## Reporting a problem

If you find a security problem, please email **hello@torusapps.com** with "Torus Gallery security" in the subject, rather than opening a public issue. Reports are read by the developer, and confirmed issues are fixed and credited (with your permission) on torusapps.com.
