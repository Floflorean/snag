<p align="center">
  <a href="https://github.com/Floflorean/snag/releases/download/latest/Snag.apk">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="screenshots/header-dark.svg" />
      <source media="(prefers-color-scheme: light)" srcset="screenshots/header-light.svg" />
      <img src="screenshots/header-light.svg" alt="Snag — Fast X (Twitter) &amp; Instagram downloader built around the Share Sheet. Download APK" width="100%" />
    </picture>
  </a>
</p>

<div align="center">

[![Android](https://img.shields.io/badge/Android-8%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://github.com/Floflorean/snag/releases/latest)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://developer.android.com/compose)
[![Platforms](https://img.shields.io/badge/Media-X%20%26%20Instagram-0F1215?style=flat-square)](#features)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-0EA5E9?style=flat-square)](LICENSE)

<br />

<p align="center">
  <img src="screenshots/home-dark.png" alt="Snag AMOLED Dark Home" width="250" />
  &nbsp;&nbsp;
  <img src="screenshots/share-dark.png" alt="Snag Quick Share Sheet Overlay" width="250" />
  &nbsp;&nbsp;
  <img src="screenshots/home-light.png" alt="Snag Light Theme History" width="250" />
</p>

</div>

---

## Why Snag?

Downloading a video, GIF, carousel, or Reel from X (Twitter) or Instagram on Android shouldn't mean pasting links into ad-heavy websites or installing bloated spyware apps. Snag plugs straight into Android's **Share Sheet** — share a post, watch a lightweight borderless sheet save the highest-quality file directly to your gallery, and go right back to scrolling.

## Features

- **Quick Share Sheet overlay**: Share any X or Instagram link from the app or browser to **Download with Snag**. A translucent bottom sheet slides over your current app, asks **"Is this a GIF?"** (`No, MP4` / `Yes, GIF`) for video clips, saves straight to your gallery, and gives you 1-tap **Open** and **Share**.
- **Built-in FFmpeg GIF export**: Tap **Yes, GIF** to convert any X or Instagram clip to a crisp, looping `.gif` (`image/gif`) using 2-pass `palettegen` / `paletteuse` powered by `ffmpeg-kit-full-gpl` (same engine as Shift).
- **Multi-tier X (Twitter) extraction**: No login required. Resolves highest-bitrate `.mp4` videos, animated GIFs, `name=orig` multi-photo posts, quote-tweet media, and `t.co` links using FxTwitter → VxTwitter → Syndication API fallback.
- **Multi-tier Instagram extraction**: Fetches public posts, Reels, and carousels via GraphQL persisted queries, `/embed/captioned/`, and direct page metadata. Includes an optional in-app **Instagram Sign In** WebView for Stories and login-walled posts (cookies stay strictly on your device).
- **Scoped Gallery storage**: Saves photos to `Pictures/Snag` and videos/GIFs to `Movies/Snag` (or `Downloads/Snag` if you turn off Gallery albums) with zero broad storage permissions on Android 10+.
- **History & quick sharing**: Local download log with `All / X / Instagram` filters, 1-tap open/share, and undoable removal.
- **AMOLED & Light themes**: Borderless pure-black AMOLED mode (`#000000`) and clean Light mode (`#F5F5F7`) with an illustrated radial theme toggle at 120Hz.

## Install

1. Download the latest [**Snag.apk**](https://github.com/Floflorean/snag/releases/download/latest/Snag.apk) (`arm64-v8a` R8 release build).
2. Open the `.apk` on your Android device (Android 8 / API 26 or newer).
3. Allow installing from your browser or file manager if prompted — no storage permissions required on Android 10+.

## Privacy & Permissions

- **Minimal permissions**: Only `INTERNET` and `ACCESS_NETWORK_STATE` are declared in `AndroidManifest.xml` — no analytics, ads, trackers, or broad storage permissions.
- **Local optional login**: If you sign in to Instagram for Stories or restricted posts, your session stays inside Android's local `CookieManager` and is only sent directly to `instagram.com`. You can sign out and wipe cookies anytime in Settings.
- **Scoped storage**: Uses Android's `MediaStore` API on Android 10+ so Snag only writes the files you download.

## Build from Source

Requires **JDK 17** and Android SDK 35 (Gradle 8.9):

```bash
git clone https://github.com/Floflorean/snag.git
cd snag
gradle testDebugUnitTest assembleRelease
```

The optimized R8 `arm64-v8a` APK will be written to `app/build/outputs/apk/release/app-release.apk`.

## Sister Apps

- [**Shift**](https://github.com/Floflorean/shift) — Offline Android media converter built around the Share Sheet.
- [**Sift**](https://github.com/Floflorean/sift-gallery-cleaner) — Offline swipe cleaner for your Android photo & video gallery.
- [**Sift Files**](https://github.com/Floflorean/sift-files-cleaner) — Offline swipe cleaner with built-in previews for PDFs, spreadsheets, Word docs, and downloads.

## License

Licensed under the [GNU General Public License v3.0](LICENSE) (includes FFmpeg GPL encoders via `dev.ffmpegkit-maintained:ffmpeg-kit-full-gpl`).
