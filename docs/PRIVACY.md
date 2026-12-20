# Privacy

Vela is built to need as little of your data as possible.

## What Vela does not do

- No accounts, sign-in, sync, or cloud backup (`android:allowBackup="false"`).
- No analytics, crash reporting, advertising, or telemetry SDKs.
- No remote configuration, push messaging, or background network calls of its own.
- No history, bookmarks, download records, or tabs are written for private tabs.
- No page data is shared with Vela's developer — there is no server component.

## Data stored on your device

| Data | Where | Why |
|---|---|---|
| Tabs (non-private) | SQLite `vela.db` (`tabs`) | Restore your tabs next launch |
| Bookmarks | SQLite (`bookmarks`) | Local bookmark list |
| History | SQLite (`history`) | Local recent pages, shown on home and History |
| Download records | SQLite (`downloads`) | Progress, pause/resume, listing |
| Download files (in progress) | App-specific external files `Android/data/io.vela.browser/files/Downloads` | Partial files; removed when a download finishes or is canceled |
| Download files (completed, Android 10+) | Shared storage `Download/Vela` via MediaStore | So you keep the file if you uninstall Vela |
| Settings | `SharedPreferences` (`vela_settings`) | Theme, search engine, speed, switches |
| WebView data (cookies, cache, local/session storage) | Managed by Android System WebView | Normal browsing and logins |

Downloads on Android 8–9 remain in Vela's app-specific `files/Downloads` folder.

## Private tabs

Private tabs:

- never record history;
- never create bookmarks, downloads, or persisted tabs;
- refuse download actions with a message instead of silently saving a file;
- are not restored on the next launch.

When you close the **last** private tab, Vela clears cookies, WebView cache, local/session storage, form data, and HTTP authentication for the WebView profile and shows "Private browsing data cleared".

### Honest limitation

Android WebView exposes one cookie jar per app process to normal apps. While a private tab and a normal tab are open at the same time, they use that shared jar. Vela does not claim to be a hardened anti-forensics tool; network observers, your device administrator, or sites themselves may still see your traffic. For strong isolation, close all normal tabs before using private tabs, or use a dedicated private browser.

## Permissions

| Permission | Why it is needed |
|---|---|
| `INTERNET` | Load pages and media; download files |
| `ACCESS_NETWORK_STATE` | Standard WebView/Media3 support |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` | Keep active downloads running reliably in the background |
| `POST_NOTIFICATIONS` (Android 13+, runtime) | Show download progress and completion notifications. Downloads still work if denied; progress remains visible in the app. |
| `WAKE_LOCK` | Keep the CPU awake only while a download is actively transferring |

Vela does **not** request storage, location, camera, microphone, contacts, or account permissions. Public Downloads access on Android 10+ uses MediaStore, which requires no storage permission.

## Network requests Vela makes

- Pages and video URLs you open in the WebView.
- Direct/HLS media downloads you start, with your WebView cookies and the page as `Referer` where the server expects them.
- Native playback requests for URLs you choose to play in Vela Player.
- The search engine you selected, when you search (Google, DuckDuckGo, Bing, Brave Search, or Startpage; DuckDuckGo is the default).
- The start page's quick links are plain links — nothing is phoned home until you tap one.

## Clearing your data

- **Settings → Clear browsing data** removes history, cookies, WebView cache, site storage, and HTTP auth. Bookmarks, downloads, and saved files are kept.
- **Downloads → Delete** removes the file from `Download/Vela` (or Vela's private folder) and the record.
- **History → trash icon / row ×** removes individual or all history entries.
- Uninstalling Vela removes the app database, preferences, and app-specific partial files. Completed files in `Download/Vela` remain yours.

## Children and sensitive data

Vela has no age gates, accounts, or data collection. Do not use it to download material you are not legally allowed to save.
