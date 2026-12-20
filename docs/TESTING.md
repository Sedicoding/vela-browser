# Testing & Verification

This document records what was actually run, what passed, what was fixed as a result, and what still needs a physical device.

## 1. Environment

| Item | Value |
|---|---|
| Host | Windows 11, AMD Ryzen 5 5500, 16 GB RAM |
| JDK | Eclipse Temurin 17.0.21.1+2 |
| Gradle / AGP | Gradle 8.9 wrapper / Android Gradle Plugin 8.7.3 |
| Android SDK | Platform 35, Build-Tools 35.0.0, Platform-Tools 37.0.3 |
| Device under test | AVD `vela_test` (Pixel 6 profile), 1080×2400 @ 420 dpi, Android 15 (API 35), `aosp_atd` x86_64 system image |
| Emulator | Android Emulator 37.3.10, WHPX acceleration, `-gpu host`, `-no-audio` |
| WebView provider | `com.android.webview` 124.0.6367.219 |
| App under test | Vela Browser 1.0.0 release APK (R8, signed v2) + debug APK for CDP viewport diagnostics |
| Test media server | `scripts/test_server.py` on host `0.0.0.0:8765`, reached from emulator as `http://10.0.2.2:8765/` |

The `aosp_atd` image is an Automated Test Device build: it has WebView and a video decoder, but no SystemUI/PiP feature, so a few device-only flows (noted below) could not be exercised. It also renders its framebuffer black under the emulator's headless/host-GPU capture, so UI assertions used `uiautomator dump` hierarchies and WebView DevTools (CDP) rather than pixel screenshots.

## 2. Automated checks

Command (from `docs/TESTING.md`'s parent directory, i.e. the repo root):

```bash
gradlew.bat --no-daemon clean testDebugUnitTest lintDebug assembleDebug assembleRelease
```

Latest result:

| Check | Result |
|---|---|
| `testDebugUnitTest` | **28 tests, 28 passed, 0 failed** |
| `lintDebug` | **0 errors**, 66 warnings (style/i18n/unused-resource/dependency-update notices; no correctness errors) |
| `assembleDebug` | **PASS** — `app/build/outputs/apk/debug/app-debug.apk`, **5,587 KB** (5.46 MiB), app ID `io.vela.browser.debug` |
| `assembleRelease` | **PASS** — `app/build/outputs/apk/release/app-release.apk`, **977 KB** (0.95 MiB), R8 + resource shrinking, signed with APK Signature Scheme v2 |
| `aapt dump badging` | `package io.vela.browser`, versionName `1.0.0`, versionCode `1`, minSdk `26`, targetSdk `34`, compileSdk `35` |
| `apksigner verify` | Verified, v2 scheme, 1 signer (`CN=Vela Browser, OU=Mobile, O=Vela, C=US`) |
| GitHub Actions `Android CI` | **PASS** on `ubuntu-latest` (SDK cmdline-tools install → platform/build-tools → tests + lint + debug build → debug APK artifact) |

### Unit test inventory (28)

| Test class | Tests | Coverage |
|---|---|---|
| `UrlHelperTest` | 9 | blank input, explicit http(s), bare domains → https, localhost/IP → http, query encoding, unknown scheme → search, host display, home URL detection, http scheme check |
| `MediaClassifierTest` | 6 | direct video extensions, HLS/DASH manifests, MIME-based classification, non-media rejection, segment filtering, downloadable kinds |
| `FileNameSanitizerTest` | 7 | traversal/illegal chars, reserved names, truncation, duplicate-extension prevention (including `.txt`), Content-Disposition parsing, URL extension lookup |
| `HlsPlaylistParserTest` | 6 | master variant selection + resolution, URI resolution forms, VOD playlist with AES-128 key / `EXT-X-MAP` / explicit + inferred byte ranges, live/clear TS playlist, `METHOD=NONE`, empty playlist rejection |

## 3. Functional verification on the Android emulator

All checks below were performed on the installed **release APK** unless marked debug. UI state was read from `uiautomator dump`; page-level metrics were additionally read from Chrome DevTools Protocol on the debug build (same code, WebView debugging enabled).

### 3.1 Launch, layout and performance

| Check | Evidence |
|---|---|
| Cold launch | `am start -W` → `LaunchState: COLD`, **TotalTime 797 ms**, WaitTime 806 ms (software-emulated CPU/GPU; includes `Application` + WebView creation) |
| Home screen hierarchy | Address hint, Vela brand/tagline, 6 quick-link cards, privacy footer, 5 bottom buttons, tab badge `1`, video menu accessible |
| Memory — home | `dumpsys meminfo io.vela.browser` → **TOTAL PSS 45,556 KB** (~44.5 MiB), RSS 222,260 KB, 1 WebView, 0 swap |
| Memory — loaded video page | **TOTAL PSS 50,492 KB** (~49.3 MiB), RSS 233,336 KB, Java heap 3,012 KB, native heap 14,836 KB |
| Screen sizes | Pixel-6-like 1080×2400; layout has no hard-coded widths and uses insets/keyboard lifting |
| Crash log | No `FATAL EXCEPTION` entries in `logcat` during the full test pass |

### 3.2 Navigation, address bar and video detection

| Check | Evidence |
|---|---|
| Address-bar URL entry | Typing `10.0.2.2:8765` + Go loaded `http://10.0.2.2:8765/`; address pill then showed the full URL and the WebView took focus (keyboard hidden). Initial test exposed that focus stayed in the EditText and the pill still showed the hint; fixed with `releaseAddressFocus()` (hide IME token + clear focus + `webView.requestFocus()`) and retested. |
| Test page render | WebView loaded the test page; 960×540 MP4 visible; page title used for tab title |
| Detection badge | Video button badge showed **4** for: the visible MP4, HLS master (`/hls/master.m3u8`), plain HLS media playlist, and a throttled `.mp4?slow=1` source. `window.__vela.getMedia().length === 4` via CDP. |
| Video sheet | Header `4 found • 4 ready to download`; items show kind, resolution (960×540), duration (0:05), source (`found in page`), and Play/Download actions. Speed chips 0.5×–2×. `Scan again` re-runs `window.__vela.rescan()`. |
| Protected streams | Blob/MSE pages are classified as `protected:stream` and never offered a Download action (logic path covered by parser/JS; no DRM test asset was used). |
| Native request sniffing | Implemented in `shouldInterceptRequest`; merged/deduped with the JS list. |

### 3.3 Playback, speed, fullscreen and PiP

| Check | Evidence |
|---|---|
| In-page WebView video | Logcat for `io.vela.browser` shows WebView's `c2.goldfish.h264.decoder` and AAudio output while playing the visible MP4. |
| Speed controls (sheet) | Tapped **1.5×** in the video sheet → UI label changed to `1.5×`; CDP on debug build reported `mainVideo.playbackRate === 1.5` and `defaultPlaybackRate === 1.5`. |
| Speed persistence | Fullscreen chip cycled `1×` → `1.25×`; `shared_prefs/vela_settings.xml` contained `<float name="default_speed" value="1.25" />`; Settings screen showed the saved value (1.5× at that point in the test run). |
| Fullscreen entry | Page button `mainVideo.requestFullscreen()` → activity rotated to landscape (2400×1080 bounds), WebView native fullscreen controls plus Vela overlay chips **PiP** and **1×** appeared. |
| Fullscreen speed chip | Tapped `1×` in fullscreen → `1.25×`, persisted as default. |
| Fullscreen exit | Back pressed → portrait restored, chrome visible. **Bug found:** after exit the WebView kept `visualViewport.scale = 0.4258` (overview zoom for the old landscape width), rendering the page tiny. Fixed by temporarily disabling `loadWithOverviewMode` during the orientation resize and restoring it after `onConfigurationChanged` (with a timeout fallback). Debug CDP after fix: `visualViewport.scale = 1`, `visualViewport.width = 412.2`, `button.offsetWidth = 94`; final release UIAutomator after exit: `Go fullscreen` restored to `[21,618][270,678]` (same as before fullscreen). |
| Native Vela Player (HLS download) | Play on the completed HLS row opened `PlayerActivity`; logcat showed H.264 video + audio `MediaCodec` creation. |
| Native Vela Player (MP4 link) | Clicking `Open an MP4 link in Vela Player` opened `PlayerActivity` with an ExoPlayer `Init ... [AndroidXMedia3/1.5.1]` log, H.264 decoder setup, and audio output (`AudioTrack: stop ... 161792 frames delivered` after the clip finished). |
| **Picture-in-picture** | **Not executable on this image:** `pm list features` contains no `picture_in_picture` entry and the ATD image has no SystemUI. Vela correctly hides the PiP chip in `PlayerActivity` and shows an unavailable message from the fullscreen chip. The PiP implementation (`PictureInPictureParams`, aspect-ratio clamping, `onUserLeaveHint` auto-PiP, `onPictureInPictureModeChanged` chrome hiding, inline fallback) compiles and is feature-gated, but requires a PiP-capable device/image to verify end-to-end. Listed in the physical-device checklist. |

### 3.4 Downloads and storage

| Check | Result / evidence |
|---|---|
| Encrypted HLS VOD from master | Downloaded the **second** video-sheet item (`/hls/master.m3u8`). Server log: `master.m3u8` → `enc/index.m3u8` (highest bandwidth, AES-128) → `key.bin` → `seg0..seg4.ts`. Output saved to public storage as `/sdcard/Download/Vela/Vela Test Page.ts.m2ts`, **1,456,436 bytes**. SHA-256 on device `8ddd6f18faa5983eb53ab68750c5601f77743ac06cb8e101ad4a1d1ce150ac08` equals SHA-256 of the concatenated plain reference segments → master selection, relative URI resolution, key fetch, AES-128 decryption, segment assembly and MediaStore publish all correct. MediaStore changed the display name extension from `.ts` to `.m2ts` for `video/mp2t`; the file still plays in Vela Player. |
| Direct download + pause | Downloaded the throttled MP4 (`/media/flower.mp4?slow=1&rate=55000&d=slow`, 1.1 MB). Downloads screen showed `Downloading • 16% • 177 KB of 1.1 MB` then, after Pause, `Paused • 83% • 912 KB of 1.1 MB`; value remained unchanged across two dumps 2 s apart. |
| Resume via HTTP Range | Tapped Resume. Server log recorded `GET /media/flower.mp4?slow=1&rate=55000&d=slow HTTP/1.1 206` after the aborted `200` stream. Row reached `Completed • 1.1 MB • saved to Downloads/Vela`; public file `/sdcard/Download/Vela/Vela Test Page.mp4` is **1,128,375 bytes**, exactly the source size. |
| WebView download listener | Clicking the `text/plain` attachment link enqueued a non-video download. First run saved `vela-test-notes.txt.txt` (double extension). Fixed `FileNameSanitizer.withExtension` to strip a matching existing extension, added unit tests, and retested (debug build via CDP anchor click): MediaStore log shows `.pending-…-vela-test-notes.txt` moved to `vela-test-notes.txt`; public file is **171 bytes** with the expected text. |
| Cancel in-progress download | Started the throttled MP4 again, opened Downloads (`2 downloads • 1 in progress`), tapped Cancel at 14% (153 KB of 1.1 MB). Row disappeared, summary returned to `Completed • 171 B`, and `Download/Vela` contained only the completed notes file — no public artifact or stray row. |
| Completion summary | After both HLS and direct downloads: `2 downloads • 2.5 MB saved`; DB `downloads` rows: `hls completed 1456436`, `direct completed 1128375`, later `direct completed 171`, each with a `content://media/external_primary/downloads/...` URI. |
| Notification channel/permission | Channel `vela_downloads` created at app start; `POST_NOTIFICATIONS` granted for the emulator run via `pm grant`. FGS placeholder/progress notifications are used; the ATD image has no notification shade, so shade rendering was not visually inspected (physical-device checklist). |

### 3.5 Browser essentials and private mode

| Check | Evidence |
|---|---|
| Bookmarks | Menu → `Bookmark this page` → reopening menu showed `Remove bookmark`; SQLite `bookmarks` count = 1. |
| History | History screen listed the visits with host and relative time; `history` count = 3 (test page, page 2, test page). |
| Bookmark/history navigation | Opening from those screens is wired through `MainActivity.EXTRA_OPEN_URL` with `CLEAR_TOP|SINGLE_TOP` (code path exercised indirectly by tab/page transitions; direct tap from History/Bookmarks should be rechecked in manual QA). |
| Tabs | Tabs sheet showed `1 tab`, row subtitle `10.0.2.2`, close button, New tab / New private tab. After adding a private tab: `2 tabs • 1 private`; switching back to the normal tab restored its page state and video badge (`4` found) within ~2 s. SQLite `tabs` count stayed **1** (private tab never persisted). |
| Private tab UI | Address hint changed to `Search privately or enter address`; home showed the private banner and hid Recent; menu had no bookmark row; video sheet showed `Downloads are off in private tabs` with **Play** only (no Download). |
| Private history isolation | Visiting the test page in a private tab did not increase `history` (stayed 3). |
| Private cleanup | Closing the private tab reduced the sheet to one normal tab, SQLite `tabs` = 1, and ran cookie/cache/WebStorage/form/auth cleanup (`Private browsing data cleared`). No crash. |
| Themes | Selected **AMOLED** in Settings → preference `theme=amoled`; Settings recreated in the new theme; returning to `MainActivity` recreated it, restored the active tab URL, and kept video detection working (badge 4). Light, Dark and System use the same code path and resource set. |
| Settings screen | All sections rendered: theme chips, search engine (DuckDuckGo), default speed, auto-PiP, save history, desktop site, clear browsing data, about card. |
| Search engine selection | Dialog wiring is implemented; address-query encoding is unit-tested for the DuckDuckGo template and engine URLs are straightforward `%s` templates. Not exercised against live search providers in the emulator. |

### 3.6 Defects found and fixed during verification

1. **Home screen crash** — `GridLayout.LayoutParams` constructor arguments were swapped; column indices exceeded `columnCount` for quick-link cards 4–6. Fixed row/column specs (`row=i/2`, `column=(i%2, span 1, weight 1)`) and verified home renders on the emulator.
2. **Address pill stayed on hint + keyboard open after navigation** — EditText retained focus. Fixed with `releaseAddressFocus()` and retested: URL displayed, WebView focused, bottom bar returned to screen bottom.
3. **Fullscreen exit left WebView zoomed out** — `visualViewport.scale=0.4258` after forced landscape → portrait. Fixed with overview-mode pause around resize; verified with CDP (`scale=1`) and UIAutomator on final release.
4. **Double extension for attachment downloads** — `vela-test-notes.txt.txt`. Fixed sanitizer; unit tests added; MediaStore log verified `vela-test-notes.txt`.
5. **Earlier static review fixes** — background borderless attribute namespace, `WebView.saveState(Bundle)` return type, `onReceivedTitle` moved to `WebChromeClient`, API-level lint errors (URLEncoder overload, theme attrs), unreachable catch removal, FGS start/stop race hardening before first run.

## 4. Not verified here — physical-device checklist

Use a real Android phone (ideally one Android 8/9 device and one Android 12+ device) with Google System WebView:

- [ ] **Picture-in-picture:** enter from fullscreen chip; auto-PiP on Home while fullscreen; auto-PiP while inline (page fallback); PiP resize; close PiP returns/pauses correctly; PiP from Vela Player; Android 12+ gesture navigation; check `setAutoEnterEnabled`/`sourceRectHint` if using system auto-enter (Vela currently uses `onUserLeaveHint`).
- [ ] **Notifications:** progress bar, Pause action, completion notification tap opens Downloads, Android 13 permission prompt (deny path: progress only in-app).
- [ ] **Android 8–9 storage:** completed files land in `Android/data/io.vela.browser/files/Downloads`; `MediaScannerConnection` behavior; open and delete via FileProvider.
- [ ] **Android 8.0 navigation bar:** dark bar fallback for missing light-nav icons.
- [ ] **Capture orientation lock:** fullscreen with device rotation locked vs auto-rotate; exiting while physically landscape; PiP during rotation.
- [ ] **Video sites:** a DRM site (protected stream shown, no download), an HLS site with AES-128 VOD, a site with CORS/cookies (Referer/Cookie forwarding), a site with separate audio HLS (must show explanatory failure), a DASH `.mpd` page (plays, download unavailable).
- [ ] **Network transitions:** Wi-Fi ↔ mobile during direct download; pause/resume; retry after airplane mode; process kill during download (row requeued, `.part` resumed).
- [ ] **Large files / storage full:** multi-GB MP4, low-storage failure, delete frees public MediaStore file.
- [ ] **Performance/battery:** cold/warm launch, PSS on a physical device, 10-minute playback battery/thermal observation, tab stress (10–20 tabs) memory.
- [ ] **Accessibility / fonts:** large font scale (Settings theme scroller, sheets, downloads buttons), TalkBack labels, landscape narrow width, gesture navigation insets.
- [ ] **Desktop site mode:** toggle in menu and Settings, reload, UA-dependent sites.
- [ ] **Share page, external `mailto:`/`tel:`/`intent:` links, JS alert/confirm dialogs.**
- [ ] **Private tab cleanup evidence:** cookie-dependent site stays logged in on normal tab until last private tab closes, then session is cleared as documented.

## 5. Reproducing the emulator test locally

1. Build and install the APK:
   ```bash
   gradlew.bat assembleRelease
   adb install -r app/build/outputs/apk/release/app-release.apk
   adb shell pm grant io.vela.browser android.permission.POST_NOTIFICATIONS
   ```
2. Prepare fixtures in any folder:
   - `media/flower.mp4` — e.g. MDN's CC0 1.1 MB flower clip (`https://interactive-examples.mdn.mozilla.net/media/cc0-videos/flower.mp4`).
   - `hls/plain/index.m3u8` + `seg0.ts`…`seg4.ts` — any clear TS segments. For a byte-for-byte test, Apple's public bipbop `gear1/fileSequence0..4.ts` with `#EXT-X-PLAYLIST-TYPE:VOD`, `#EXT-X-MEDIA-SEQUENCE:0`, `#EXT-X-ENDLIST` works.
   - `hls/enc/` — a random 16-byte `key.bin`, the same segments encrypted with OpenSSL AES-128-CBC/PKCS7 using IV = 16-byte big-endian sequence number, and `index.m3u8` with `#EXT-X-KEY:METHOD=AES-128,URI="key.bin"` (no `IV` attribute; sequence-derived IV).
   - `hls/master.m3u8` — two `#EXT-X-STREAM-INF` entries (e.g. plain 400000, enc 900000) so Vela picks the higher-bandwidth encrypted variant.
   - `docs/notes.txt` — any small text file; the server sends it as an attachment named `vela-test-notes.txt`.
3. Start the server:
   ```bash
   python scripts/test_server.py --root /path/to/fixtures --port 8765
   ```
4. Emulator reaches it at `http://10.0.2.2:8765/`. For UI automation on Windows, `scripts/emulator_ui.ps1` (requires `ANDROID_HOME` or the default SDK path) wraps `uiautomator dump` and `adb input`:
   ```powershell
   .\scripts\emulator_ui.ps1 -Action nodes
   .\scripts\emulator_ui.ps1 -Action tap -Match '^Go fullscreen$'
   ```
   Note: WebView accessibility bounds for adjacent links can be compressed; page-level actions were also driven through Chrome DevTools on debug builds (`WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)`).
5. Verify downloaded files as root on a userdebug/ATD image:
   ```bash
   adb root
   adb shell ls -l /sdcard/Download/Vela
   adb shell "sqlite3 /data/data/io.vela.browser/databases/vela.db 'select id,title,kind,status,total_bytes from downloads;'"
   adb shell cat /data/data/io.vela.browser/shared_prefs/vela_settings.xml
   ```

## 6. Known test gaps

- PiP runtime behavior (feature missing on the ATD image).
- Android 8–9 storage path (only API 35 emulator available).
- Real video sites' DRM/CORS/cookie behaviors (public CC0 fixture and self-hosted playlists used instead).
- Notification shade visuals (no SystemUI on ATD).
- Long-duration battery/thermal profiling.
