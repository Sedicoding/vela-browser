# Vela Browser

[![Android CI](https://github.com/Sedicoding/vela-browser/actions/workflows/android.yml/badge.svg)](https://github.com/Sedicoding/vela-browser/actions/workflows/android.yml)

**A lightweight, video-first browser for Android.** Vela wraps a single hardware-accelerated WebView in a fast native shell, adds real video detection and resumable downloads, and stays out of the way while you watch.

**Repository:** [github.com/Sedicoding/vela-browser](https://github.com/Sedicoding/vela-browser) · **Release:** [Vela Browser v1.0.0](https://github.com/Sedicoding/vela-browser/releases/tag/v1.0.0)

- **v1.0.0** · Android 8.0+ (API 26–34 target, compiled against API 35)
- **~1 MB** minified release APK (5.5 MB debug)
- **Native Java + Android WebView + Media3/ExoPlayer** — no Electron, no Chromium fork, no analytics SDK
- **28 JVM unit tests**, Android Lint clean, R8-shrunk release build

> Vela is an independent project. It is not affiliated with Google, YouTube, or any site listed as a shortcut. Only download content you have the right to save.

---

## Features

### Watch
- Smooth HTML5 video in a hardware-accelerated WebView with a tuned mobile user agent.
- **Fullscreen** playback with automatic landscape/portrait orientation and an immersive, edge-to-edge video surface.
- **Picture-in-picture** from fullscreen, from the video menu, or automatically when you leave the app while a video is playing (configurable in Settings).
- **Playback speed** controls (0.5× to 2×) from the video sheet or a one-tap chip in fullscreen; the chosen speed is remembered as your default.
- **Native Vela Player** (Media3/ExoPlayer) for direct MP4/WebM links, HLS, DASH, and completed downloads, with its own fullscreen, speed, PiP, and audio-focus handling.

### Find and save videos
- **Video detection** on every page: an injected document-start script inspects `<video>`/`<source>` elements, network requests, and `fetch`/XHR responses; native request sniffing catches `.mp4`, `.m3u8`, and `.mpd` traffic.
- Video button badge shows how many media resources were found. Tapping it opens the **Videos on this page** sheet with Play and Download actions.
- **Direct downloads** (MP4, WebM, MKV, MOV, and other linked files) with HTTP Range resume, `Content-Disposition` filenames, cookie/referer forwarding, and redirect handling.
- **HLS VOD downloads**: master-playlist variant selection, segment assembly, `EXT-X-MAP` init segments, byte-range segments, and AES-128 decryption. Tracks/segments are saved as `.ts` or `.mp4`.
- **Download manager**: foreground-service progress in the notification shade, live in-app progress, pause, resume, cancel, retry, open, delete, and storage summary.
- Completed files are published to **Downloads/Vela** on Android 10+ through MediaStore, so they survive uninstalling Vela. On Android 8–9 they stay in Vela's app-specific Downloads folder.

### Browse
- One address pill for URLs and searches (Google, DuckDuckGo, Bing, Brave, Startpage), with HTTPS/private icons.
- **Tabs**: up to 40 open tabs, titles/URLs persisted, lightweight WebView state bundles for background tabs, and a one-tap tab switcher with private-tab labels.
- **Bookmarks**, **history** (500 most recent shown), and an in-app **Downloads** screen.
- **Private tabs**: no history, bookmarks, downloads, or persisted tabs; cookies, cache, form data, HTTP auth, and site storage are cleared when the last private tab closes.
- Start page with quick links to video sites and recent history.
- Error screen with retry, desktop-site toggle, share page, JS alert/confirm support, and external-app handoff for `mailto:`, `tel:`, and `intent:` links.
- **Four themes**: System, Light, Dark, and **AMOLED** (true-black backgrounds). System follows the device's light/dark setting.

### Lightweight by design
- One WebView instance renders the active tab; background tabs are swapped via `saveState`/`restoreState`.
- One download worker at a time keeps CPU, radio, and battery use predictable. Pausing frees the foreground notification and moves to the next queued item.
- No third-party ad, analytics, or crash-reporting SDKs. Only three runtime libraries: AndroidX Core, AndroidX WebKit, and Media3.
- `largeHeap` is off, hardware acceleration is on, and the release build is R8-minified with resource shrinking.

---

## Install

A signed release APK is attached to the [v1.0.0 GitHub release](https://github.com/Sedicoding/vela-browser/releases/tag/v1.0.0) and built locally at:

```
dist/vela-browser-1.0.0.apk
```

Install it on a device with Android 8.0 or newer (download directly from the release page, or):

```bash
adb install -r dist/vela-browser-1.0.0.apk
```

Or copy the APK to the phone and open it with a file manager (allow "Install unknown apps" for that file manager).

---

## Build from source

### Requirements

| Tool | Version |
|---|---|
| JDK | 17 (Temurin 17 recommended) |
| Android SDK Platform | 35 |
| Android SDK Build-Tools | 35.0.0 |
| Android Platform-Tools | any recent version (for installing) |
| Gradle | bundled wrapper (Gradle 8.9) |
| Android Gradle Plugin | 8.7.3 |

You do **not** need Android Studio. The project builds with the Gradle wrapper and command-line SDK tools.

### 1. Point Gradle at your SDK

Either set `ANDROID_HOME`, or create a `local.properties` file in the project root (already git-ignored):

```properties
sdk.dir=C\:\\Users\\you\\AppData\\Local\\Android\\Sdk
```

### 2. Build, test, and lint

```bash
# Windows
gradlew.bat testDebugUnitTest lintDebug assembleDebug

# macOS / Linux
./gradlew testDebugUnitTest lintDebug assembleDebug
```

The debug APK lands at `app/build/outputs/apk/debug/app-debug.apk` (application ID `io.vela.browser.debug`).

### 3. Build a signed release

Create a keystore (once) and a git-ignored `keystore.properties` in the project root:

```properties
storeFile=C\:\\path\\to\\vela-release.jks
storePassword=your-store-password
keyAlias=vela
keyPassword=your-key-password
```

```bash
gradlew.bat assembleRelease
# app/build/outputs/apk/release/app-release.apk
```

Without `keystore.properties`, `assembleRelease` produces an unsigned APK; `assembleDebug` always works. Never commit your keystore or `keystore.properties`.

---

## Using Vela

| I want to… | Do this |
|---|---|
| Search or open a site | Tap the address pill, type a query or address, press the keyboard **Go** key. Bare domains get `https://`; `localhost` and IP literals use `http://`. |
| See videos on the page | Tap the **video icon** (top right). Its badge shows the number of detected resources. If the page just started playing, tap **Scan again**. |
| Save a detected video | Open the video sheet and tap **Download** on a video or HLS stream. Progress appears in the notification shade and the bottom-bar Downloads badge. |
| Pause / resume / retry | Bottom-bar **Downloads** → Pause, Resume, Cancel, Retry. |
| Change playback speed | Video sheet → **Playback speed**, or tap the **1×** chip in fullscreen, or the speed chip inside the native player. |
| Enter picture-in-picture | In fullscreen, tap **PiP**. From an inline video, open the menu → **Picture-in-picture** (Vela asks the page to fullscreen the video first). Or just press Home while a video is playing and auto-PiP is on. |
| Switch tabs | Bottom bar **Tabs** icon. Tap a tab to switch, × to close, or use **New tab** / **New private tab**. |
| Bookmark a page | Menu (⋮) → **Bookmark this page**. |
| Browse privately | Tabs sheet → **New private tab**. Closing the last private tab clears private browsing data. |
| Change theme | Menu → **Settings** → System / Light / Dark / AMOLED. |
| Use the desktop version of a site | Menu → **Desktop site** (or Settings → Desktop site). |
| Clear cookies/cache/history | Settings → **Clear browsing data**. Bookmarks, downloads, and files are kept. |

### What can be downloaded?

| Source type | Detect | Play in Vela Player | Download | Notes |
|---|---|---|---|---|
| Direct file URL (`.mp4`, `.m4v`, `.webm`, `.mkv`, `.mov`, `.ogv`, `.3gp`) | Yes (page, network) | Yes | Yes, resumable via Range | Best-supported case, e.g. self-hosted or CC-licensed MP4/WebM. |
| HLS VOD (`.m3u8`, TS or fMP4, AES-128 or clear) | Yes (page, `fetch`/XHR, network) | Yes | Yes, assembled locally | Best-bandwidth variant; live playlists and separate audio renditions are rejected with a clear message. |
| HLS with SAMPLE-AES / separate audio | Yes | Yes (live/VOD in player) | No | Download fails with an explanatory message rather than saving a broken file. |
| DASH (`.mpd`) | Yes | Yes | No | Playback only. |
| Blob/MSE streams (YouTube, many DRM players) | Shown as **Protected stream** | No | No | The media is generated inside the page or protected; Vela explicitly marks it non-downloadable. |
| Normal non-video files (e.g. PDF/ZIP links) | n/a | n/a | Yes via WebView download listener | Saved to Downloads/Vela on Android 10+. |

### Private browsing semantics (important)

Vela uses one WebView cookie jar. Private tabs are isolated at the app layer: they never write history, bookmarks, downloads, or persisted tabs, and closing the **last** private tab clears all cookies, WebView cache, local/session storage, form data, and HTTP auth. While a private tab and a normal tab are open together, they share cookies with the WebView engine, so private tabs are not equivalent to a separate browser profile. See [docs/PRIVACY.md](docs/PRIVACY.md).

### Known limitations
- Protected/DRM streams and blob-only players cannot be downloaded; no browser can legitimately extract those without the site's cooperation.
- Live HLS is not recorded. HLS master playlists with separate audio groups are rejected for download (playback still works).
- DASH download is not implemented.
- Android 8–9 has no public Downloads insertion without legacy storage permissions, so completed files remain in `Android/data/io.vela.browser/files/Downloads`.
- WebView features depend on the device's Android System WebView version. On very old WebView builds Vela falls back to injecting the detector at page start.
- Picture-in-picture from an inline video depends on the page allowing programmatic fullscreen; otherwise the PiP window shows the page (with Vela's chrome hidden) while the video keeps playing.
- Sites that block automated/media requests, require proprietary DRM, or demand a specific browser session may not play or download.

---

## Testing and verification

```bash
gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleRelease
```

- **28/28 JVM unit tests pass** across URL/address handling, media classification, filename sanitization, and HLS playlist parsing.
- **Android Lint** completes with 0 errors (66 non-blocking warnings).
- Debug (5.46 MiB) and R8-minified, signed release (0.95 MiB) APKs build successfully.
- **Emulator run (Android 15 / API 35, release APK):** cold launch 797 ms; memory 44.5 MiB PSS at home and 49.3 MiB PSS with a video page loaded. Verified: video detection (4 resources found), 1.5× speed applied to the real `<video>` element, fullscreen enter/exit, encrypted AES-128 HLS download whose SHA-256 matches the plain reference segments, direct MP4 pause at 83% → resume via HTTP 206 Range → completed byte-for-byte, cancel cleanup, WebView attachment download, native Media3 playback of HLS and MP4, bookmarks, history, tab switching, private-tab isolation/cleanup, and AMOLED theme recreation.
- Picture-in-picture could not be exercised on the AOSP ATD emulator image because it ships without the `android.software.picture_in_picture` feature or SystemUI; PiP is feature-gated and listed for physical-device validation in [docs/TESTING.md](docs/TESTING.md).

Full evidence, bugs found and fixed, and the physical-device QA checklist are in [docs/TESTING.md](docs/TESTING.md).

---

## Project layout

```
vela-browser/
├── app/
│   ├── build.gradle                     Android config, signing, dependencies
│   ├── proguard-rules.pro               Bridge + Media3 keep rules
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── assets/detect.js         Injected video detection + playback bridge
│       │   ├── java/io/vela/browser/
│       │   │   ├── MainActivity.java    Browser shell, tabs, fullscreen, PiP, bridge
│       │   │   ├── PlayerActivity.java  Media3 native player
│       │   │   ├── DownloadsActivity.java
│       │   │   ├── BookmarksActivity.java, HistoryActivity.java
│       │   │   ├── SettingsActivity.java
│       │   │   ├── data/                SQLite store and models
│       │   │   ├── download/            DownloadService, HLS parser, filename sanitizer
│       │   │   └── util/                Theme, settings, URL/media helpers, UI helpers
│       │   └── res/                     Themes, layouts, vector icons, launcher icon
│       └── test/                        28 pure-JVM unit tests
├── docs/ARCHITECTURE.md
├── docs/TESTING.md
├── docs/PRIVACY.md
├── .github/workflows/android.yml        CI: tests + lint + debug build
└── dist/vela-browser-1.0.0.apk          Local signed artifact (git-ignored)
```

---

## Architecture in one minute

- **Browser engine:** `MainActivity` owns one `WebView`. Each tab keeps its title, URL, private flag, and an optional `Bundle` from `WebView.saveState`. Switching tabs pauses page video, saves the active tab's state, and restores the target tab.
- **Detection:** `detect.js` is injected at document start via AndroidX WebKit, hooks media events/network APIs, and pushes JSON to `VelaNative.postMessage`. Native `shouldInterceptRequest` adds extension-based detections. Both feed one `LinkedHashMap` of `MediaItem`s.
- **Downloads:** `DownloadService` is a `dataSync` foreground service with one worker thread. Direct downloads use Range requests and `.part` files. HLS playlists are parsed by a dependency-free parser and assembled segment-by-segment (AES-128 supported). Completed files are published to MediaStore `Downloads/Vela`.
- **Playback:** In-page videos play in WebView. Direct/HLS/DASH URLs and completed files open in `PlayerActivity` (Media3) with speed, audio focus, fullscreen, and PiP.
- **Persistence:** One SQLite database (`vela.db`) stores tabs, bookmarks, history, and download records. Settings live in `SharedPreferences`.

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for data flow, state machines, schema, and security notes.

---

## License

[MIT](LICENSE) © 2026 Vela Browser contributors.
