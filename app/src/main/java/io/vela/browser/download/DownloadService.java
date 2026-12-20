package io.vela.browser.download;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.webkit.CookieManager;

import androidx.annotation.Nullable;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import io.vela.browser.DownloadsActivity;
import io.vela.browser.R;
import io.vela.browser.VelaApp;
import io.vela.browser.data.BrowserDatabase;
import io.vela.browser.data.DownloadItem;
import io.vela.browser.util.DownloadEvents;
import io.vela.browser.util.Formatters;
import io.vela.browser.util.MediaClassifier;
import io.vela.browser.util.UrlHelper;

/**
 * Foreground download engine. One item downloads at a time (battery friendly), direct
 * files resume with HTTP Range requests, and HLS VOD playlists are assembled locally
 * from their segments with optional AES-128 decryption.
 */
public class DownloadService extends Service {

    public static final String ACTION_ENQUEUE = "io.vela.browser.action.ENQUEUE";
    public static final String ACTION_PAUSE = "io.vela.browser.action.PAUSE";
    public static final String ACTION_RESUME = "io.vela.browser.action.RESUME";
    public static final String ACTION_CANCEL = "io.vela.browser.action.CANCEL";

    public static final String EXTRA_ID = "id";
    public static final String EXTRA_URL = "url";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_PAGE_URL = "page_url";
    public static final String EXTRA_KIND = "kind";
    public static final String EXTRA_MIME = "mime";

    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36 Vela/1.0";
    private static final int CONNECT_TIMEOUT_MS = 20_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int BUFFER_SIZE = 64 * 1024;
    private static final int MAX_REDIRECTS = 6;

    private final Object stateLock = new Object();
    private volatile boolean pauseRequested = false;
    private volatile boolean cancelRequested = false;
    private volatile long activeId = -1;
    private volatile boolean foregroundStarted = false;
    private volatile int lastStartId = -1;
    private volatile boolean recovered = false;
    private volatile long lastNotificationAt = 0;
    private int activeStarts = 0;

    private BrowserDatabase db;
    private ExecutorService executor;
    private NotificationManager notificationManager;
    private PowerManager.WakeLock wakeLock;

    // ------------------------------------------------------------ static API

    public static void enqueue(Context context, String url, String title, String pageUrl, String kind) {
        enqueue(context, url, title, pageUrl, kind, null);
    }

    public static void enqueue(Context context, String url, String title, String pageUrl, String kind, String mime) {
        Intent intent = new Intent(context, DownloadService.class)
                .setAction(ACTION_ENQUEUE)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_PAGE_URL, pageUrl)
                .putExtra(EXTRA_KIND, kind)
                .putExtra(EXTRA_MIME, mime);
        ContextCompat.startForegroundService(context, intent);
    }

    public static void pause(Context context, long id) {
        Intent intent = new Intent(context, DownloadService.class)
                .setAction(ACTION_PAUSE).putExtra(EXTRA_ID, id);
        context.startService(intent);
    }

    public static void resume(Context context, long id) {
        Intent intent = new Intent(context, DownloadService.class)
                .setAction(ACTION_RESUME).putExtra(EXTRA_ID, id);
        ContextCompat.startForegroundService(context, intent);
    }

    public static void cancel(Context context, long id) {
        Intent intent = new Intent(context, DownloadService.class)
                .setAction(ACTION_CANCEL).putExtra(EXTRA_ID, id);
        context.startService(intent);
    }

    /** Folder that holds in-progress partial files (and finished files before MediaStore export). */
    public static File getDownloadDir(Context context) {
        File dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir == null) dir = new File(context.getFilesDir(), "Downloads");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    // -------------------------------------------------------------- lifecycle

    @Override
    public void onCreate() {
        super.onCreate();
        db = BrowserDatabase.get(this);
        executor = Executors.newSingleThreadExecutor();
        notificationManager = getSystemService(NotificationManager.class);
        PowerManager powerManager = getSystemService(PowerManager.class);
        if (powerManager != null) {
            wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vela:download");
            wakeLock.setReferenceCounted(false);
        }
        getDownloadDir(this);
        if (getApplication() instanceof VelaApp) {
            ((VelaApp) getApplication()).createDownloadChannel();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        synchronized (stateLock) {
            lastStartId = startId;
            activeStarts++;
        }
        String action = intent == null ? null : intent.getAction();
        try {
            if (intent == null) {
                // System restarted the service (START_STICKY).
                startForegroundPlaceholder("Resuming downloads", "Preparing…");
                ensureRecovered();
                return START_STICKY;
            }

            if (ACTION_ENQUEUE.equals(action)) {
                startForegroundPlaceholder("Preparing download", "Starting…");
                String url = intent.getStringExtra(EXTRA_URL);
                if (!UrlHelper.isHttpUrl(url)) return START_NOT_STICKY;
                DownloadItem item = new DownloadItem();
                item.url = url;
                item.pageUrl = intent.getStringExtra(EXTRA_PAGE_URL);
                item.title = cleanTitle(intent.getStringExtra(EXTRA_TITLE), url);
                item.kind = intent.getStringExtra(EXTRA_KIND);
                if (item.kind == null || item.kind.isEmpty()) item.kind = "direct";
                item.mime = intent.getStringExtra(EXTRA_MIME);
                item.status = DownloadItem.STATUS_QUEUED;
                item.createdAt = System.currentTimeMillis();
                item.updatedAt = item.createdAt;
                ensureRecovered();
                db.insertDownload(item);
                DownloadEvents.notifyChanged();
                return START_STICKY;
            }

            if (ACTION_RESUME.equals(action)) {
                startForegroundPlaceholder("Preparing download", "Resuming…");
                ensureRecovered();
                long id = intent.getLongExtra(EXTRA_ID, -1);
                DownloadItem item = db.getDownload(id);
                if (item != null && (DownloadItem.STATUS_PAUSED.equals(item.status)
                        || DownloadItem.STATUS_FAILED.equals(item.status))) {
                    item.status = DownloadItem.STATUS_QUEUED;
                    item.error = null;
                    db.updateDownload(item);
                    DownloadEvents.notifyChanged();
                }
                return START_STICKY;
            }

            if (ACTION_PAUSE.equals(action)) {
                long id = intent.getLongExtra(EXTRA_ID, -1);
                if (activeId == id) {
                    pauseRequested = true;
                } else {
                    DownloadItem item = db.getDownload(id);
                    if (item != null && DownloadItem.STATUS_QUEUED.equals(item.status)) {
                        item.status = DownloadItem.STATUS_PAUSED;
                        db.updateDownload(item);
                        DownloadEvents.notifyChanged();
                    }
                }
                return START_NOT_STICKY;
            }

            if (ACTION_CANCEL.equals(action)) {
                long id = intent.getLongExtra(EXTRA_ID, -1);
                if (activeId == id) {
                    cancelRequested = true;
                } else {
                    DownloadItem item = db.getDownload(id);
                    if (item != null && !DownloadItem.STATUS_COMPLETED.equals(item.status)) {
                        deletePartialFiles(item);
                        db.deleteDownloadRow(id);
                        DownloadEvents.notifyChanged();
                    }
                }
                return START_NOT_STICKY;
            }

            return START_NOT_STICKY;
        } finally {
            // Every command (including pause/cancel) schedules a queue pass so an idle
            // service can shut itself down even if a processQueue task is finishing.
            synchronized (stateLock) {
                activeStarts = Math.max(0, activeStarts - 1);
            }
            scheduleProcessing();
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (executor != null) executor.shutdown();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void ensureRecovered() {
        if (!recovered) {
            recovered = true;
            db.requeueRunningDownloads();
        }
    }

    private void scheduleProcessing() {
        if (executor == null) return;
        try {
            executor.execute(this::processQueue);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // The service has already shut down; any new start arrives on a fresh instance.
        }
    }

    private void processQueue() {
        while (true) {
            DownloadItem next = db.nextQueuedDownload();
            if (next == null) break;
            activeId = next.id;
            pauseRequested = false;
            cancelRequested = false;
            acquireWakeLock();
            try {
                if (MediaClassifier.HLS.equals(next.kind)) {
                    downloadHls(next);
                } else {
                    downloadDirect(next);
                }
            } catch (Exception e) {
                markFailed(next, friendlyError(e));
            } finally {
                releaseWakeLock();
                activeId = -1;
            }
        }
        stopSelfSafely();
    }

    private void stopSelfSafely() {
        synchronized (stateLock) {
            // A start command is still inserting/resuming an item; its follow-up pass will stop us.
            if (activeStarts > 0) return;
            if (db.nextQueuedDownload() != null) return;
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
            foregroundStarted = false;
            stopSelfResult(lastStartId);
        }
    }

    private void startForegroundPlaceholder(String title, String text) {
        Notification notification = buildPlainNotification(title, text);
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ? ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC : 0;
        ServiceCompat.startForeground(this, VelaApp.NOTIFICATION_PROGRESS, notification, type);
        foregroundStarted = true;
    }

    private void acquireWakeLock() {
        if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire(10 * 60 * 1000L);
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
    }

    // --------------------------------------------------------------- direct

    private void downloadDirect(DownloadItem item) {
        File dir = getDownloadDir(this);
        File target;
        if (!TextUtils.isEmpty(item.filePath)) {
            target = new File(item.filePath);
            if (target.getParentFile() != null) target.getParentFile().mkdirs();
        } else {
            String name = FileNameSanitizer.withExtension(item.title,
                    FileNameSanitizer.extensionFromUrl(item.url, "mp4"), "vela-video");
            target = uniqueFile(dir, name);
            item.filePath = target.getAbsolutePath();
        }
        File part = new File(target.getAbsolutePath() + ".part");
        long offset = part.exists() ? part.length() : 0;
        long totalWritten = offset;
        HttpURLConnection conn = null;

        try {
            String range = offset > 0 ? "bytes=" + offset + "-" : null;
            conn = openFollowingRedirects(item.url, range, item);
            int code = conn.getResponseCode();
            if (code == 416 && offset > 0) {
                // The partial file no longer matches the remote object; start over.
                conn.disconnect();
                conn = null;
                offset = 0;
                totalWritten = 0;
                if (part.exists()) part.delete();
                conn = openFollowingRedirects(item.url, null, item);
                code = conn.getResponseCode();
            }
            if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                throw new IOException("Server returned HTTP " + code);
            }
            if (offset > 0 && code == HttpURLConnection.HTTP_OK) {
                offset = 0;
                totalWritten = 0;
                if (part.exists()) part.delete();
            }

            long contentLength = conn.getContentLengthLong();
            if (contentLength > 0) {
                item.totalBytes = offset + contentLength;
            } else if (offset == 0) {
                item.totalBytes = 0;
            }
            String contentType = conn.getContentType();
            if (!TextUtils.isEmpty(contentType)) {
                int semi = contentType.indexOf(';');
                item.mime = (semi >= 0 ? contentType.substring(0, semi) : contentType).trim();
            }
            item.status = DownloadItem.STATUS_RUNNING;
            item.error = null;
            item.downloadedBytes = offset;
            db.updateDownload(item);
            DownloadEvents.notifyChanged();
            updateProgressNotification(item, true);

            boolean append = offset > 0 && part.exists();
            try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(part, append)) {
                byte[] buffer = new byte[BUFFER_SIZE];
                int read;
                long lastSaved = SystemClock.elapsedRealtime();
                while ((read = in.read(buffer)) != -1) {
                    if (cancelRequested) {
                        out.flush();
                        finishCanceled(item, part, target);
                        return;
                    }
                    if (pauseRequested) {
                        out.flush();
                        finishPaused(item, part.length());
                        return;
                    }
                    out.write(buffer, 0, read);
                    totalWritten += read;
                    long now = SystemClock.elapsedRealtime();
                    if (now - lastSaved >= 400) {
                        lastSaved = now;
                        item.downloadedBytes = totalWritten;
                        db.updateDownload(item);
                        updateProgressNotification(item, false);
                    }
                }
                out.flush();
            }
            if (conn != null) {
                conn.disconnect();
                conn = null;
            }

            if (cancelRequested) {
                finishCanceled(item, part, target);
                return;
            }
            if (pauseRequested) {
                finishPaused(item, part.length());
                return;
            }
            long actual = part.length();
            if (item.totalBytes > 0 && actual < item.totalBytes) {
                // Keep the bytes already downloaded so Retry/Resume can continue with a Range request.
                throw new IOException("Connection closed early (" + Formatters.bytes(actual) + " of "
                        + Formatters.bytes(item.totalBytes) + ")");
            }
            if (item.totalBytes <= 0) item.totalBytes = actual;
            item.downloadedBytes = actual;

            if (!part.renameTo(target)) {
                copyFile(part, target);
                part.delete();
            }
            item.status = DownloadItem.STATUS_COMPLETED;
            item.filePath = target.getAbsolutePath();
            item.error = null;
            item.downloadedBytes = target.length();
            item.totalBytes = Math.max(item.totalBytes, item.downloadedBytes);
            db.updateDownload(item);
            DownloadEvents.notifyChanged();
            publishCompleted(item);
            notifyCompleted(item);
        } catch (Exception e) {
            if (cancelRequested) {
                finishCanceled(item, part, target);
            } else if (pauseRequested) {
                finishPaused(item, part.exists() ? part.length() : offset);
            } else {
                item.downloadedBytes = part.exists() ? part.length() : 0;
                markFailed(item, friendlyError(e));
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ------------------------------------------------------------------ HLS

    private void downloadHls(DownloadItem item) {
        try {
            String firstText = httpGetText(item.url, item);
            String mediaBase = item.url;
            String mediaText = firstText;
            if (HlsPlaylistParser.isMasterPlaylist(firstText)) {
                if (firstText.toUpperCase(Locale.ROOT).contains("#EXT-X-MEDIA:")
                        && firstText.toUpperCase(Locale.ROOT).contains("TYPE=AUDIO")) {
                    throw new IOException("HLS streams that keep audio in a separate playlist aren't supported yet");
                }
                String bestUrl = HlsPlaylistParser.pickBestVariant(
                        HlsPlaylistParser.parseMaster(firstText, item.url)).url;
                mediaBase = bestUrl;
                mediaText = httpGetText(bestUrl, item);
            }
            HlsPlaylistParser.MediaPlaylist playlist = HlsPlaylistParser.parseMedia(mediaText, mediaBase);
            if (!playlist.endList) {
                throw new IOException("This looks like a live HLS stream, which cannot be saved as a file");
            }
            for (HlsPlaylistParser.Segment segment : playlist.segments) {
                if (segment.key != null && !"AES-128".equals(segment.key.method) && !"NONE".equals(segment.key.method)) {
                    throw new IOException("HLS " + segment.key.method + " encryption is not supported");
                }
            }

            boolean mp4Output = playlist.fmp4;
            String ext = mp4Output ? "mp4" : "ts";
            File dir = getDownloadDir(this);
            File target;
            if (TextUtils.isEmpty(item.filePath)) {
                String name = FileNameSanitizer.withExtension(item.title, ext, "vela-video");
                target = uniqueFile(dir, name);
                item.filePath = target.getAbsolutePath();
            } else {
                target = new File(item.filePath);
                if (target.getParentFile() != null) target.getParentFile().mkdirs();
            }
            if (playlist.fmp4) {
                item.mime = "video/mp4";
            } else {
                item.mime = "video/mp2t";
            }
            File part = new File(target.getAbsolutePath() + ".part");

            int totalSegments = playlist.segments.size();
            item.segmentsTotal = totalSegments;
            int done = Math.max(0, Math.min(item.segmentsDone, totalSegments));
            long resumePoint = Math.max(0, item.downloadedBytes);
            if (part.exists()) {
                if (part.length() < resumePoint) {
                    // Partial data was lost; start this file over.
                    resumePoint = 0;
                    done = 0;
                } else if (part.length() > resumePoint) {
                    truncate(part, resumePoint);
                }
            } else if (resumePoint > 0) {
                resumePoint = 0;
                done = 0;
            }
            item.segmentsDone = done;
            item.downloadedBytes = resumePoint;
            item.status = DownloadItem.STATUS_RUNNING;
            item.error = null;
            db.updateDownload(item);
            DownloadEvents.notifyChanged();
            updateProgressNotification(item, true);

            long written = resumePoint;
            Map<String, byte[]> keyCache = new HashMap<>();
            boolean initWritten = resumePoint > 0 && done > 0;

            try (FileOutputStream out = new FileOutputStream(part, resumePoint > 0)) {
                for (int i = done; i < totalSegments; i++) {
                    if (cancelRequested) {
                        out.flush();
                        finishCanceled(item, part, target);
                        return;
                    }
                    if (pauseRequested) {
                        out.flush();
                        finishPaused(item, written);
                        item.segmentsDone = i;
                        return;
                    }
                    HlsPlaylistParser.Segment segment = playlist.segments.get(i);

                    if (!initWritten && segment.map != null) {
                        byte[] init = fetchHlsBytes(segment.map.url, segment.map.byteRange, item);
                        out.write(init);
                        written += init.length;
                        initWritten = true;
                    }

                    byte[] data = fetchHlsBytes(segment.url, segment.byteRange, item);
                    if (segment.key != null && "AES-128".equals(segment.key.method)) {
                        data = decryptAes128(data, segment, item, keyCache);
                    }
                    if (cancelRequested) {
                        out.flush();
                        finishCanceled(item, part, target);
                        return;
                    }
                    if (pauseRequested) {
                        out.flush();
                        item.segmentsDone = i;
                        finishPaused(item, written);
                        return;
                    }
                    out.write(data);
                    written += data.length;
                    item.segmentsDone = i + 1;
                    item.downloadedBytes = written;
                    db.updateDownload(item);
                    updateProgressNotification(item, false);
                }
                out.flush();
            }

            if (cancelRequested) {
                finishCanceled(item, part, target);
                return;
            }
            if (pauseRequested) {
                finishPaused(item, written);
                return;
            }
            if (!part.renameTo(target)) {
                copyFile(part, target);
                part.delete();
            }
            item.status = DownloadItem.STATUS_COMPLETED;
            item.filePath = target.getAbsolutePath();
            item.error = null;
            item.segmentsDone = totalSegments;
            item.downloadedBytes = target.length();
            item.totalBytes = target.length();
            db.updateDownload(item);
            DownloadEvents.notifyChanged();
            publishCompleted(item);
            notifyCompleted(item);
        } catch (AbortedException e) {
            DownloadItem latest = db.getDownload(item.id);
            if (latest != null) {
                File part = new File(latest.filePath == null ? "" : latest.filePath + ".part");
                File target = latest.filePath == null ? null : new File(latest.filePath);
                if (cancelRequested) {
                    finishCanceled(latest, part, target);
                } else {
                    finishPaused(latest, latest.downloadedBytes);
                }
            }
        } catch (Exception e) {
            if (cancelRequested) {
                DownloadItem latest = db.getDownload(item.id);
                if (latest != null && latest.filePath != null) {
                    finishCanceled(latest, new File(latest.filePath + ".part"), new File(latest.filePath));
                }
            } else if (pauseRequested) {
                DownloadItem latest = db.getDownload(item.id);
                if (latest != null) finishPaused(latest, latest.downloadedBytes);
            } else {
                markFailed(item, friendlyError(e));
            }
        }
    }

    private byte[] decryptAes128(byte[] data, HlsPlaylistParser.Segment segment,
                                 DownloadItem item, Map<String, byte[]> keyCache) throws Exception {
        HlsPlaylistParser.Key key = segment.key;
        if (TextUtils.isEmpty(key.uri)) {
            throw new IOException("HLS AES-128 key is missing a URI");
        }
        byte[] keyBytes = keyCache.get(key.uri);
        if (keyBytes == null) {
            keyBytes = fetchHlsBytes(key.uri, null, item);
            if (keyBytes.length != 16) {
                throw new IOException("Invalid HLS AES-128 key length");
            }
            keyCache.put(key.uri, keyBytes);
        }
        byte[] iv = new byte[16];
        boolean parsed = false;
        if (!TextUtils.isEmpty(key.ivHex)) {
            try {
                String hex = key.ivHex.trim().replace("\"", "");
                if (hex.startsWith("0x") || hex.startsWith("0X")) hex = hex.substring(2);
                BigInteger value = new BigInteger(hex, 16);
                byte[] raw = value.toByteArray();
                int copy = Math.min(raw.length, 16);
                System.arraycopy(raw, raw.length - copy, iv, 16 - copy, copy);
                parsed = true;
            } catch (Exception ignored) {
                parsed = false;
            }
        }
        if (!parsed) {
            long sequence = segment.sequence;
            for (int i = 15; i >= 0; i--) {
                iv[i] = (byte) (sequence & 0xFF);
                sequence >>= 8;
            }
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new IvParameterSpec(iv));
            return cipher.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IOException("Could not decrypt HLS segment: " + e.getMessage());
        }
    }

    private byte[] fetchHlsBytes(String url, HlsPlaylistParser.ByteRange range, DownloadItem item) throws Exception {
        String rangeHeader = null;
        if (range != null && range.length > 0) {
            long start = Math.max(0, range.offset);
            rangeHeader = "bytes=" + start + "-" + (start + range.length - 1);
        }
        HttpURLConnection conn = null;
        try {
            conn = openFollowingRedirects(url, rangeHeader, item);
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                throw new IOException("HLS request returned HTTP " + code);
            }
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(
                        Math.max(16 * 1024, conn.getContentLength() > 0 ? conn.getContentLength() : 64 * 1024));
                byte[] buffer = new byte[BUFFER_SIZE];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (cancelRequested || pauseRequested) throw new AbortedException();
                    out.write(buffer, 0, read);
                }
                byte[] data = out.toByteArray();
                if (range != null && range.length > 0) {
                    if (code == HttpURLConnection.HTTP_PARTIAL) {
                        return data.length > range.length ? java.util.Arrays.copyOf(data, (int) range.length) : data;
                    }
                    long start = Math.max(0, range.offset);
                    int begin = (int) Math.min(start, data.length);
                    int end = (int) Math.min(data.length, start + range.length);
                    return java.util.Arrays.copyOfRange(data, begin, Math.max(begin, end));
                }
                return data;
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private String httpGetText(String url, DownloadItem item) throws Exception {
        byte[] bytes = fetchHlsBytes(url, null, item);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    // ----------------------------------------------------------- HTTP helpers

    private HttpURLConnection openFollowingRedirects(String url, String rangeHeader, DownloadItem item) throws IOException {
        String current = url;
        for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
            if (rangeHeader != null) conn.setRequestProperty("Range", rangeHeader);
            if (!TextUtils.isEmpty(item.pageUrl) && UrlHelper.isHttpUrl(item.pageUrl)) {
                conn.setRequestProperty("Referer", item.pageUrl);
            }
            try {
                String cookie = CookieManager.getInstance().getCookie(current);
                if (!TextUtils.isEmpty(cookie)) conn.setRequestProperty("Cookie", cookie);
            } catch (Exception ignored) {
                // Cookie access is best-effort; many media servers are public.
            }
            conn.connect();
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER || code == 307 || code == 308) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (TextUtils.isEmpty(location)) throw new IOException("Redirect without a Location header");
                current = HlsPlaylistParser.resolve(current, location);
                continue;
            }
            return conn;
        }
        throw new IOException("Too many redirects");
    }

    // ------------------------------------------------------- state transitions

    private static class AbortedException extends Exception {
    }

    private void finishPaused(DownloadItem item, long persistedBytes) {
        item.status = DownloadItem.STATUS_PAUSED;
        item.downloadedBytes = Math.max(0, persistedBytes);
        db.updateDownload(item);
        DownloadEvents.notifyChanged();
    }

    private void finishCanceled(DownloadItem item, File part, File target) {
        if (part != null && part.exists()) part.delete();
        if (target != null && target.exists() && !DownloadItem.STATUS_COMPLETED.equals(item.status)) {
            // Only remove the target if it is an in-progress file, never a published download.
            if (TextUtils.isEmpty(item.publicUri)) target.delete();
        }
        db.deleteDownloadRow(item.id);
        DownloadEvents.notifyChanged();
    }

    private void markFailed(DownloadItem item, String message) {
        DownloadItem latest = db.getDownload(item.id);
        if (latest == null) return;
        latest.status = DownloadItem.STATUS_FAILED;
        latest.downloadedBytes = Math.max(latest.downloadedBytes, item.downloadedBytes);
        latest.error = message;
        db.updateDownload(latest);
        DownloadEvents.notifyChanged();
        notifyFailed(latest);
    }

    private String friendlyError(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        if (error instanceof UnknownHostException) return "No connection or host not found";
        if (error instanceof SocketTimeoutException) return "The server timed out";
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) message = "Download failed";
        return message.length() > 180 ? message.substring(0, 177) + "…" : message;
    }

    // ------------------------------------------------------------- publishing

    /**
     * Copies a finished file into the public Downloads/Vela collection on Android 10+ so it
     * survives uninstalling Vela and is visible to other apps. On older releases the file
     * remains in the app-specific Downloads folder.
     */
    private void publishCompleted(DownloadItem item) {
        if (TextUtils.isEmpty(item.filePath)) return;
        File source = new File(item.filePath);
        if (!source.exists()) return;
        if (TextUtils.isEmpty(item.mime) || "application/octet-stream".equals(item.mime)) {
            item.mime = mimeForFile(source.getName());
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            MediaScannerConnection.scanFile(this, new String[]{source.getAbsolutePath()}, new String[]{item.mime}, null);
            db.updateDownload(item);
            return;
        }
        Uri collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, source.getName());
        values.put(MediaStore.Downloads.MIME_TYPE, item.mime);
        values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Vela");
        values.put(MediaStore.Downloads.IS_PENDING, 1);
        Uri uri = null;
        try {
            uri = getContentResolver().insert(collection, values);
            if (uri == null) throw new IOException("Could not create a file in Downloads");
            try (InputStream in = new FileInputStream(source);
                 OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException("Could not open Downloads output");
                byte[] buffer = new byte[128 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                out.flush();
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Downloads.IS_PENDING, 0);
            getContentResolver().update(uri, done, null, null);
            item.publicUri = uri.toString();
            // Keep only one copy of large videos: the published public file.
            if (source.delete()) {
                item.filePath = null;
            } else {
                item.filePath = source.getAbsolutePath();
            }
            db.updateDownload(item);
            DownloadEvents.notifyChanged();
        } catch (Exception e) {
            if (uri != null) {
                try {
                    getContentResolver().delete(uri, null, null);
                } catch (Exception ignored) {
                    // The tombstone entry may still be cleaned by MediaStore.
                }
            }
            // Keep the private copy playable and let the user delete it from Downloads.
            item.publicUri = null;
            item.filePath = source.getAbsolutePath();
            db.updateDownload(item);
        }
    }

    private String mimeForFile(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".ts")) return "video/mp2t";
        if (lower.endsWith(".mp4") || lower.endsWith(".m4v")) return "video/mp4";
        if (lower.endsWith(".webm")) return "video/webm";
        if (lower.endsWith(".mkv")) return "video/x-matroska";
        if (lower.endsWith(".mov")) return "video/quicktime";
        if (lower.endsWith(".mp3")) return "audio/mpeg";
        if (lower.endsWith(".m4a")) return "audio/mp4";
        int dot = lower.lastIndexOf('.');
        if (dot >= 0) {
            String ext = lower.substring(dot + 1);
            String guess = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (!TextUtils.isEmpty(guess)) return guess;
        }
        return "application/octet-stream";
    }

    // ------------------------------------------------------------ notifications

    private Notification buildPlainNotification(String title, String text) {
        PendingIntent content = PendingIntent.getActivity(this, 0, downloadsIntent(),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, VelaApp.CHANNEL_DOWNLOADS)
                .setSmallIcon(R.drawable.ic_notification_download)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(content)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setProgress(0, 0, true)
                .build();
    }

    private Intent downloadsIntent() {
        return new Intent(this, DownloadsActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    private void updateProgressNotification(DownloadItem item, boolean force) {
        if (!foregroundStarted) return;
        long now = SystemClock.elapsedRealtime();
        if (!force && now - lastNotificationAt < 450) return;
        lastNotificationAt = now;
        notificationManager.notify(VelaApp.NOTIFICATION_PROGRESS, buildProgressNotification(item));
    }

    private Notification buildProgressNotification(DownloadItem item) {
        int percent = Formatters.progress(item);
        String text;
        if (item.totalBytes > 0) {
            text = percent + "% • " + Formatters.bytes(item.downloadedBytes) + " of " + Formatters.bytes(item.totalBytes);
        } else if (item.segmentsTotal > 0) {
            text = "Segment " + Math.min(item.segmentsDone, item.segmentsTotal) + " of " + item.segmentsTotal
                    + " • " + Formatters.bytes(item.downloadedBytes) + " saved";
        } else {
            text = Formatters.bytes(item.downloadedBytes) + " saved";
        }
        PendingIntent content = PendingIntent.getActivity(this, 0, downloadsIntent(),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent pauseIntent = new Intent(this, DownloadService.class).setAction(ACTION_PAUSE).putExtra(EXTRA_ID, item.id);
        PendingIntent pause = PendingIntent.getService(this, 1, pauseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Action pauseAction = new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_pause), "Pause", pause).build();
        Notification.Builder builder = new Notification.Builder(this, VelaApp.CHANNEL_DOWNLOADS)
                .setSmallIcon(R.drawable.ic_notification_download)
                .setContentTitle(cleanTitle(item.title, item.url))
                .setContentText(text)
                .setContentIntent(content)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(pauseAction);
        if (item.totalBytes > 0 || item.segmentsTotal > 0) {
            builder.setProgress(100, percent, false);
        } else {
            builder.setProgress(0, 0, true);
        }
        return builder.build();
    }

    private void notifyCompleted(DownloadItem item) {
        if (notificationManager == null || !notificationManager.areNotificationsEnabled()) return;
        String text = TextUtils.isEmpty(item.publicUri)
                ? Formatters.bytes(item.totalBytes) + " • Saved in Vela's Downloads folder"
                : Formatters.bytes(item.totalBytes) + " • Saved to Downloads/Vela";
        Notification notification = new Notification.Builder(this, VelaApp.CHANNEL_DOWNLOADS)
                .setSmallIcon(R.drawable.ic_notification_download)
                .setContentTitle("Download complete")
                .setContentText(cleanTitle(item.title, item.url) + " — " + text)
                .setStyle(new Notification.BigTextStyle().bigText(cleanTitle(item.title, item.url) + "\n" + text))
                .setContentIntent(PendingIntent.getActivity(this, 2, downloadsIntent(),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .build();
        notificationManager.notify(VelaApp.NOTIFICATION_DONE, notification);
    }

    private void notifyFailed(DownloadItem item) {
        if (notificationManager == null || !notificationManager.areNotificationsEnabled()) return;
        Notification notification = new Notification.Builder(this, VelaApp.CHANNEL_DOWNLOADS)
                .setSmallIcon(R.drawable.ic_notification_download)
                .setContentTitle("Download failed")
                .setContentText(cleanTitle(item.title, item.url) + " — " + (item.error == null ? "Unknown error" : item.error))
                .setContentIntent(PendingIntent.getActivity(this, 2, downloadsIntent(),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_ERROR)
                .build();
        notificationManager.notify(VelaApp.NOTIFICATION_DONE, notification);
    }

    // -------------------------------------------------------------- file utils

    private File uniqueFile(File dir, String filename) {
        File candidate = new File(dir, filename);
        if (!candidate.exists() && !new File(candidate.getAbsolutePath() + ".part").exists()) return candidate;
        int dot = filename.lastIndexOf('.');
        String base = dot > 0 ? filename.substring(0, dot) : filename;
        String ext = dot > 0 ? filename.substring(dot) : "";
        for (int i = 1; i < 5000; i++) {
            candidate = new File(dir, base + " (" + i + ")" + ext);
            if (!candidate.exists() && !new File(candidate.getAbsolutePath() + ".part").exists()) return candidate;
        }
        return new File(dir, base + "-" + System.currentTimeMillis() + ext);
    }

    private void deletePartialFiles(DownloadItem item) {
        if (item == null || TextUtils.isEmpty(item.filePath)) return;
        File target = new File(item.filePath);
        File part = new File(item.filePath + ".part");
        if (part.exists()) part.delete();
        if (target.exists() && TextUtils.isEmpty(item.publicUri)) target.delete();
    }

    private static void truncate(File file, long length) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
            raf.setLength(length);
        }
    }

    private static void copyFile(File source, File target) throws IOException {
        try (InputStream in = new FileInputStream(source); OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[128 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        }
    }

    private static String cleanTitle(String title, String url) {
        String value = title == null ? "" : title.trim();
        if (!value.isEmpty()) return value;
        String last = url == null ? "" : url;
        int query = last.indexOf('?');
        if (query >= 0) last = last.substring(0, query);
        int slash = last.lastIndexOf('/');
        if (slash >= 0) last = last.substring(slash + 1);
        return last.isEmpty() ? "Download" : last;
    }
}
