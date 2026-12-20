# Vela Browser — Architecture

Vela is a single-module Android app (`io.vela.browser`). It deliberately avoids a heavy UI framework: screens use platform widgets plus four theme attribute sets, one WebView renders the web, and Media3 handles native playback. Everything runs in one process.

## 1. Component map

```
MainActivity ────────────── owns the browser shell and the single WebView
 │  ├─ VelaWebViewClient   navigation, errors, traffic sniffing, page lifecycle
 │  ├─ VelaChromeClient    progress, titles, JS dialogs, fullscreen custom view
 │  ├─ VelaBridge          @JavascriptInterface "VelaNative.postMessage(json)"
 │  └─ BottomSheets        menu / tabs / videos / speed (platform Dialog)
 │
 ├─ assets/detect.js       injected detector + window.__vela control surface
 ├─ PlayerActivity         Media3/ExoPlayer (HTTP, HLS, DASH, content URIs)
 ├─ DownloadsActivity      live list + pause/resume/cancel/retry/open/delete
 ├─ BookmarksActivity
 ├─ HistoryActivity
 ├─ SettingsActivity       themes, search engine, speed, switches, clear data
 │
 ├─ DownloadService        foreground dataSync service, one worker thread
 │   ├─ direct downloader  HttpURLConnection + Range + .part files
 │   └─ HLS downloader     HlsPlaylistParser → segment fetch/decrypt/append
 │
 ├─ BrowserDatabase        SQLite: tabs, bookmarks, history, downloads
 ├─ Settings               SharedPreferences
 ├─ ThemeManager           System/Light/Dark/AMOLED + edge-to-edge system bars
 └─ Ui / Formatters / UrlHelper / MediaClassifier / FileNameSanitizer
```

Runtime dependencies: `androidx.core:core:1.15.0`, `androidx.webkit:webkit:1.12.1`, and Media3 1.5.1 (`exoplayer`, `exoplayer-hls`, `exoplayer-dash`, `ui`). Unit tests use JUnit 4.13.2 only.

## 2. Browser shell and tab model

Vela keeps **one WebView** for the lifetime of `MainActivity`.

Each in-memory `Tab` holds:

| Field | Purpose |
|---|---|
| `title`, `url` | Shown in the tab switcher and address pill; persisted for non-private tabs |
| `incognito` | Private flag; private tabs are never written to SQLite |
| `state` | `Bundle` populated by `WebView.saveState`, kept only in memory |

**Switching tabs** (`switchToTab(index, saveCurrent)`):

1. If saving, run `window.__vela.pauseAll()` and store `webView.saveState(bundle)` on the active `Tab` (skipped for the start page and error screen).
2. Clear per-page media detection state.
3. If the target tab's URL is the start page: show the native home overlay and load `about:blank`.
4. Otherwise hide home/error overlays and call `webView.restoreState(bundle)`; if that returns `null`, load the URL from scratch.

**Persistence:** `replaceTabs` rewrites the non-private tab list in SQLite on tab changes and in `onPause`. The active tab index (among non-private tabs) is stored in preferences. On next launch, tabs are recreated from their URLs; back-forward WebView state is intentionally not persisted across process death. Rotation, orientation changes during fullscreen, and PiP resizes are handled via `configChanges`, so they do not recreate the WebView.

**Private cleanup:** when the last private tab closes (or all tabs are closed and a private tab existed), Vela calls `CookieManager.removeAllCookies`, `CookieManager.flush`, `WebStorage.deleteAllData`, `WebViewDatabase.clearFormData`, `clearHttpAuthUsernamePassword`, and `webView.clearCache(true)`.

## 3. Address handling

`UrlHelper.toNavigableUrl(input, searchTemplate)` is pure Java and unit-tested:

- keeps explicit `http://` / `https://` URLs;
- treats host-like single tokens (contains a dot, `localhost`, IPv4, bracketed IPv6) as URLs — `https://` for domains, `http://` for localhost/IP literals and `host:port` forms;
- turns anything else, including `javascript:` and other schemes, into a search query using the selected engine (URL-encoded with `%20` spaces).

Search engines live in `Settings.SearchEngine` (Google, DuckDuckGo, Bing, Brave, Startpage). Default is DuckDuckGo.

## 4. Video detection

Two independent sources feed one ordered map of `MediaItem`s.

### 4.1 Injected script (`assets/detect.js`)

Registered with `WebViewCompat.addDocumentStartJavaScript(webView, script, {"*"})` when `WebViewFeature.DOCUMENT_START_SCRIPT` is supported; otherwise evaluated at `onPageStarted` and, as a final fallback, after `onPageFinished`. The script is prefixed with `window.__VELA_DEFAULT_SPEED__`.

What it does:

- **DOM scan:** `<video>` currentSrc/src and `<source>` children. Blob URLs and `srcObject` become a single non-downloadable `protected:stream` item. Direct video URLs without a known extension default to `direct`.
- **Events:** capturing listeners for `loadedmetadata`, `durationchange`, `play`, `playing`, `pause`, `ended`, `resize`, `emptied`, `seeked`, `ratechange` update metadata and playback state.
- **Network observers:** `PerformanceObserver("resource")`, a pass-through `fetch` wrapper, and `XMLHttpRequest.open/send` wrappers report URLs whose path or response `Content-Type` indicates HLS, DASH, or video.
- **MutationObserver:** debounced rescan when nodes likely to contain media are added.
- **Speed:** every `<video>` receives `defaultPlaybackRate` and `playbackRate`; the default is reapplied after metadata loads and on play.
- **State:** `{playing, width, height, duration, speed, fullscreen, hasVideo}` is reported (throttled) for PiP aspect ratio, auto-PiP eligibility, and the speed UI.

`window.__vela` exposes `rescan()`, `setSpeed(rate)`, `pauseAll()`, `requestFullscreen()`, `exitFullscreen()`, `getState()`, and `getMedia()`.

Bridge messages are JSON, capped at 220 KB, parsed on the UI thread, and validated: only `http(s)` URLs (or the synthetic protected stream) are accepted, at most 40 items are kept. The bridge exposes no file, intent, or preference methods.

### 4.2 Native request sniffing

`VelaWebViewClient.shouldInterceptRequest` never modifies a request. It classifies the URL with `MediaClassifier.classifyUrl` and posts hits to the UI thread, where they are merged with script results. `.ts`, `.m4s`, `.aac`, `.mp3`, `.key`, and `.vtt` segments are ignored. If the script later reports the same URL, the script's richer metadata (dimensions, duration, origin) wins.

### 4.3 Media kinds

| Kind | Classification | Downloadable | Playable natively |
|---|---|---|---|
| `hls` | `.m3u8` path or MIME `*mpegurl*` | Yes (VOD, AES-128/clear) | Yes |
| `direct` | `.mp4/.m4v/.webm/.mkv/.mov/.ogv/.3gp` or `video/*` | Yes | Yes |
| `dash` | `.mpd` or `application/dash+xml` | No | Yes |
| `stream` | blob/MSE/`srcObject` marker | No | No |

Clicking a link that resolves to a direct/HLS/DASH URL opens `PlayerActivity` instead of navigating the WebView.

## 5. Native playback (`PlayerActivity`)

- Receives `EXTRA_URI` (http(s), `content://`, or FileProvider URI), optional title, and optional page URL.
- For http(s) sources it builds `DefaultHttpDataSource.Factory` with a mobile UA, cookie from `CookieManager`, `Referer` of the page URL, cross-protocol redirect support, and 20 s/30 s timeouts, wraps it in `DefaultDataSource.Factory`, and passes it to `DefaultMediaSourceFactory` (HLS/DASH modules included).
- `AudioAttributes` (media/movie) with `handleAudioFocus = true` and `handleAudioBecomingNoisy = true`.
- Custom top bar: back, title, speed chip cycling 0.5×–2× (persisted as default speed), PiP chip. PlayerView supplies transport controls; buffering and errors use a centered overlay.
- Immersive fullscreen: system bars hidden with transient-bars-by-swipe behavior; re-hidden on window focus.
- PiP: aspect ratio derived from the video size, clamped to 2.39:1–1:2.39 and reduced by GCD, seamless resize on Android 12+. `onUserLeaveHint` enters PiP when auto-PiP is on and playback is active. PiP visibility is `started` but not `stopped`; when `onStop` arrives (including PiP dismissal) playback pauses.

## 6. download subsystem

### 6.1 Service lifecycle and queueing

`DownloadService` is a `foregroundServiceType="dataSync"` service with a single-thread executor. It downloads **one item at a time**; other rows stay `queued` in SQLite until the worker loops.

- `enqueue`/`resume` start the service with `ContextCompat.startForegroundService`; `onStartCommand` immediately calls `ServiceCompat.startForeground` with a placeholder notification so the five-second contract is always met.
- `onStartCommand` tracks `activeStarts` and `lastStartId`; `stopSelfSafely()` refuses to stop while a start command is being processed, then removes the foreground notification and calls `stopSelfResult(lastStartId)` only when no queued rows remain.
- A process killed mid-download leaves rows in `running`; on restart (`START_STICKY` with null intent or the next enqueue/resume) `requeueRunningDownloads()` moves them back to `queued`, and partial files resume from their on-disk size/boundary.
- A partial wake lock is held only while an item is actively being downloaded.
- `pause`: active item sets a flag checked between read chunks/segments; the partial file and byte counters are saved and the row becomes `paused`. Queued items move directly to `paused`.
- `cancel`: active item sets a flag; the partial file and row are deleted. Non-active non-completed items are deleted immediately.
- `resume`/`retry`: paused or failed rows return to `queued`, then the worker picks them up.

### 6.2 Direct downloads

1. Target name: sanitized title + extension from URL (fallback `mp4`), made unique against existing files and `.part` files.
2. Existing `.part` size is the resume offset; request sends `Range: bytes=N-`.
3. `206` appends; `200` restarts from zero; `416` restarts once from zero.
4. `HttpURLConnection` follows up to six redirects manually (including cross-protocol), adding `User-Agent`, `Accept`, `Referer`, and `Cookie` where available.
5. Loop checks cancel/pause before each 64 KB write; saves progress to SQLite and notification at most every ~400 ms (DB) / ~450 ms (notification).
6. On EOF: if a known total exceeds the file size, the item fails with the partial file preserved so Retry can Range-resume. Otherwise `.part` is renamed to the final name.
7. MIME is taken from the response or guessed from the extension. Completed items are published to MediaStore (below).

`FileNameSanitizer` removes control characters, path separators, and Windows-illegal characters; strips leading dots; prefixes reserved device names; limits the base to 90 code points; avoids duplicate extensions.

### 6.3 HLS downloads

`HlsPlaylistParser` is pure Java (unit-tested) and supports:

- master playlists (`#EXT-X-STREAM-INF` with `BANDWIDTH`/`AVERAGE-BANDWIDTH`, `RESOLUTION`); the highest-bandwidth variant is chosen;
- media playlists: `#EXT-X-MEDIA-SEQUENCE`, `#EXT-X-TARGETDURATION`, `#EXTINF`, `#EXT-X-ENDLIST`, `#EXT-X-BYTERANGE` (explicit or inferred offsets), `#EXT-X-KEY` (`METHOD`, `URI`, `IV`; `METHOD=NONE` clears a previous key), `#EXT-X-MAP` (`URI`, `BYTERANGE`);
- relative URL resolution, scheme-relative URLs, and absolute URLs.

Download flow:

1. Fetch playlist text. Reject live playlists (no `ENDLIST`). Reject master playlists with `#EXT-X-MEDIA:TYPE=AUDIO` (separate audio cannot be muxed without a media muxer). Resolve a master to its best media playlist.
2. Reject non-`AES-128`/`NONE` keys (e.g. `SAMPLE-AES`) with a clear error.
3. Determine output: fMP4 input (`EXT-X-MAP` or `.m4s`) → `.mp4` / `video/mp4`; otherwise `.ts` / `video/mp2t`. Allocate a unique target.
4. Resume state: `segmentsDone` and boundary byte count are stored in SQLite. On resume, `.part` is truncated to the stored boundary (if shorter, restart from zero).
5. Write the init segment once (`EXT-X-MAP`) before the first media segment.
6. For each segment: fetch (Range when byteranged), decrypt if `AES-128` (key bytes cached by URI; IV from `IV` attribute or 16-byte big-endian media sequence number), then append. Progress is updated per segment; this is also the resume boundary.
7. After the last segment, rename `.part` → target, mark completed, publish.

Limitations by design: no live recording, no separate audio muxing, no SAMPLE-AES, no DASH download. These cases fail with a human-readable reason instead of creating corrupt files.

### 6.4 Public storage

On Android 10+ (`Q`), after completion:

1. Insert a pending row in `MediaStore.Downloads` (`RELATIVE_PATH = Download/Vela`, display name, MIME, `IS_PENDING=1`).
2. Copy the file to the returned content URI in 128 KB chunks.
3. Clear `IS_PENDING`; store `publicUri`; delete the app-private copy when deletion succeeds (one copy of large videos), otherwise keep `filePath` as fallback.
4. If any step fails, the MediaStore row is deleted and the private copy stays playable via `FileProvider`.

On Android 8–9 the file remains in `getExternalFilesDir(DIRECTORY_DOWNLOADS)` and is offered to `MediaScannerConnection`; it can be opened with `FileProvider`.

`DownloadsActivity` opens completed videos in `PlayerActivity` via the public content URI or FileProvider; other files use `ACTION_VIEW` with a read grant. Deletion removes the MediaStore row, private file, and `.part` file.

### 6.5 Notifications

One low-importance channel (`vela_downloads`), no sound/vibration. Foreground progress notification (`4101`) shows title, percent/bytes or segment count, a determinate or indeterminate progress bar, and a Pause action. A separate auto-cancelling notification (`4102`) announces completion or failure when notifications are enabled. On Android 13+ Vela requests `POST_NOTIFICATIONS` when the first download starts; downloads still work without it, with progress visible in-app.

## 7. Fullscreen and PiP in the WebView

- `VelaChromeClient.onShowCustomView` reparents the page's fullscreen view into `fullscreenContainer` (above all browser chrome), hides system bars, keeps the screen on, and requests landscape/portrait sensor orientation from the last reported video dimensions.
- Two translucent overlay chips stay above the video: **PiP** and **speed**. The speed chip cycles the shared speeds list.
- `onHideCustomView` (page-initiated or from Vela's exit fallback) restores chrome, orientation, system bars, and calls the custom-view callback.
- PiP entry paths:
  - fullscreen → **PiP** chip or auto-PiP on Home;
  - inline video → menu → **Picture-in-picture** requests fullscreen via `window.__vela.requestFullscreen()`, then enters PiP from `onShowCustomView`; if the page rejects programmatic fullscreen, a 650 ms fallback enters PiP with the page itself and Vela's chrome hidden;
  - auto-PiP: `onUserLeaveHint` enters PiP when enabled and a video is playing or fullscreen is active.
- Aspect ratio is taken from reported `videoWidth/videoHeight`, then the custom view, then 16:9, clamped to Android's permitted range.
- `onPictureInPictureModeChanged` hides/restores toolbar, bottom bar, chips, home/error overlays, and updates PiP params.

## 8. Persistence schema (`vela.db`, version 1)

```sql
tabs(id INTEGER PK AUTOINCREMENT, title TEXT, url TEXT, position INTEGER, updated_at INTEGER)

bookmarks(id INTEGER PK AUTOINCREMENT, title TEXT NOT NULL, url TEXT NOT NULL UNIQUE, created_at INTEGER NOT NULL)

history(id INTEGER PK AUTOINCREMENT, title TEXT, url TEXT NOT NULL, visited_at INTEGER NOT NULL)
  INDEX idx_history_visited(visited_at DESC)

downloads(id INTEGER PK AUTOINCREMENT, url TEXT NOT NULL, page_url TEXT, title TEXT,
          kind TEXT, mime TEXT, status TEXT, total_bytes INTEGER, downloaded_bytes INTEGER,
          segments_done INTEGER, segments_total INTEGER, file_path TEXT, public_uri TEXT,
          created_at INTEGER, updated_at INTEGER, error TEXT)
```

- Download statuses: `queued`, `running`, `paused`, `completed`, `failed`.
- History inserts collapse consecutive visits to the same URL; private tabs never call `recordVisit`.
- Bookmarks use `CONFLICT_REPLACE` on URL.
- Database writes are synchronized on the helper or serialized by SQLite; WAL is enabled.

`SharedPreferences` keys: `theme` (`system|light|dark|amoled`), `search_engine`, `auto_pip`, `save_history`, `default_speed`, `active_tab`, `desktop_site`, `clear_cache_requested`.

## 9. Theming and insets

- `ThemeManager.styleFor` resolves System (via `Configuration.UI_MODE_NIGHT_MASK`), Light, Dark, or AMOLED to one of `Theme.Vela.Light`, `Theme.Vela.Dark`, `Theme.Vela.Amoled`.
- Activities call `ThemeManager.apply(this)` **before** `super.onCreate`; all XML and programmatic views read custom attributes (`velaBg`, `velaSurface`, `velaSurfaceAlt`, `velaText`, `velaTextMuted`, `velaAccent`, `velaAccentSoft`, `velaOnAccent`, `velaDivider`, `velaField`, `velaSuccess`, `velaDanger`, `velaWarning`, `velaHomeCard`).
- Theme changes in Settings recreate that screen immediately. `MainActivity` compares `ThemeManager.styleFor(this)` with the style it applied in `onResume` and recreates once when it differs; the active tab's URL/title survives through SQLite.
- `ThemeManager.applySystemBars` enables edge-to-edge, transparent bars, dark/light bar icons, short-edge cutout mode (API 28+), no bar contrast enforcement (API 29+), and a dark navigation bar on API 26 where light nav icons are unavailable.
- Insets are applied as padding via `Ui.applyInsets`. The bottom bar uses `applyInsetsWithIme` so the browser content area shrinks above the keyboard.

## 10. Security and robustness notes

- WebView file/content access is disabled; mixed content is allowed only in compatibility mode (needed for some embedded video CDNs).
- `onPermissionRequest` denies camera/microphone/etc. requests.
- Non-http(s) navigations are handed to external apps; `intent:` URIs are parsed with explicit component/selector stripped and `CATEGORY_BROWSABLE` added.
- Download URLs are restricted to http(s); filenames are sanitized; write targets are confined to Vela's downloads directory; MediaStore writes go to `Downloads/Vela`.
- JS bridge: only one method, size-capped, UI-thread parsed, URL-scheme validated, no privileged operations.
- `allowBackup=false`; no exported services or providers; activities other than the launcher are not exported.
- ProGuard keeps `@JavascriptInterface` methods and `MainActivity$VelaBridge`.
- All page messages, WebView callbacks, and download error paths are guarded so malformed page data or network failures do not crash the browser.
