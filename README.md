<p align="center"><img src="screens/torus-gallery-icon.svg" width="96" height="96" alt="Torus Gallery icon"></p>

<h1 align="center">Torus Gallery</h1>

<p align="center"><b>A private gallery with an encrypted Private album.</b><br>A free Android app. No adverts, no tracking, no internet access.</p>

<p align="center"><a href="https://torusapps.com/torus-gallery/"><b>Download Torus Gallery APK</b></a> &nbsp;·&nbsp; <a href="https://torusapps.com/apps/">All Torus apps</a> &nbsp;·&nbsp; <a href="https://torusapps.com/torus-gallery/privacy/">Privacy policy</a></p>

<p align="center"><img src="screens/torus-gallery-1.webp" width="220" alt="Torus Gallery screen 1"> <img src="screens/torus-gallery-2.webp" width="220" alt="Torus Gallery screen 2"> <img src="screens/torus-gallery-3.webp" width="220" alt="Torus Gallery screen 3"></p>

## Open source

Torus Gallery is free and open source under the [GNU GPL version 3](LICENSE), with the additional terms in [NOTICE](NOTICE). Anyone can read the code, check what it does and build it themselves.

- **Source code:** the [`TorusGallery/`](TorusGallery/) folder.
- **How it is secured:** [SECURITY.md](SECURITY.md) explains what it protects against and how.
- **Every release is checked:** the [Verify release](../../actions/workflows/verify.yml) workflow builds Torus Gallery from this code and confirms the published APK matches it file for file (apart from its signature).
- **Forks are welcome,** but they must keep the credit "Based on Torus Gallery by Jonathan Jackson – torusapps.com" in their About screen, use their own name and icon, and stay under GPL-3.0.
- **Questions and ideas:** [Torus Apps community](https://github.com/CustomGPTer/torus-community/discussions).

### Build it yourself

JDK 21 and the Android SDK:

```
cd TorusGallery
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew :app:assembleRelease
python3 ../.github/verify_apk.py TorusGallery.apk app/build/outputs/apk/release/app-release-unsigned.apk
```

Without the signing files the build is left unsigned. The last line compares your build with an APK downloaded from torusapps.com or the Releases page.

## About Torus Gallery

Torus Gallery shows every photo and video on your phone, finds them by what is in them, who is in them and where they were taken, edits and tidies them, and keeps the ones you choose in a Private album, encrypted inside the app. Everything is worked out on the phone: it has no internet permission at all.

### Private album

- **Encrypted inside the app:** photos and videos moved in are encrypted with AES-256 and taken out of the gallery and other apps.
- **PIN, password or fingerprint:** with a recovery code, growing waits after wrong tries, and an optional decoy PIN.
- **Locks itself:** when the screen goes off and when you leave the app; kept out of screenshots and the recent-apps view.
- **Encrypted backup:** one file, to restore onto a new phone.

### Finding photos

- **Faces and people:** grouped on the phone while it charges; name them and search by name.
- **On this day and trips:** photos from this date in other years, and trip albums made from dates and places.
- **Search inside photos:** by the words in them and the things in them, and a map of places.

### Editing and tidying

- **Editor:** crop, straighten, perspective, tone curves, filters, drawing, text and blur.
- **Blur before sharing:** faces and number plates are found and blurred in the copy you send.
- **Clean up:** duplicates, look-alikes with the best one marked, bursts, blurry shots and big videos.
- **Batch tools:** resize or convert, rename a set, zip and PDF report.
- **Slideshows with music,** lossless video frames, and two home-screen widgets.

## Downloads

Each release has the app file, TorusGallery.apk, signed with the Torus signing key. The source code is not published here.
