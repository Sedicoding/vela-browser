package io.vela.browser.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Single SQLite store for tabs, bookmarks, history and download records.
 * Writes are serialized to keep the UI thread and download worker consistent.
 */
public final class BrowserDatabase extends SQLiteOpenHelper {

    private static final String DB_NAME = "vela.db";
    private static final int DB_VERSION = 1;

    private static volatile BrowserDatabase instance;

    public static BrowserDatabase get(Context context) {
        if (instance == null) {
            synchronized (BrowserDatabase.class) {
                if (instance == null) {
                    instance = new BrowserDatabase(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private BrowserDatabase(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE tabs (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "title TEXT," +
                "url TEXT," +
                "position INTEGER DEFAULT 0," +
                "updated_at INTEGER)");
        db.execSQL("CREATE TABLE bookmarks (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "title TEXT NOT NULL," +
                "url TEXT NOT NULL UNIQUE," +
                "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE history (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "title TEXT," +
                "url TEXT NOT NULL," +
                "visited_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX idx_history_visited ON history(visited_at DESC)");
        db.execSQL("CREATE TABLE downloads (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "url TEXT NOT NULL," +
                "page_url TEXT," +
                "title TEXT," +
                "kind TEXT," +
                "mime TEXT," +
                "status TEXT," +
                "total_bytes INTEGER DEFAULT 0," +
                "downloaded_bytes INTEGER DEFAULT 0," +
                "segments_done INTEGER DEFAULT 0," +
                "segments_total INTEGER DEFAULT 0," +
                "file_path TEXT," +
                "public_uri TEXT," +
                "created_at INTEGER," +
                "updated_at INTEGER," +
                "error TEXT)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Version 1: no migrations yet.
    }

    // ---------------------------------------------------------------- tabs

    public synchronized List<TabItem> getTabs() {
        List<TabItem> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("tabs",
                new String[]{"id", "title", "url", "position"},
                null, null, null, null, "position ASC, id ASC")) {
            while (c.moveToNext()) {
                TabItem tab = new TabItem();
                tab.id = c.getLong(0);
                tab.title = c.getString(1);
                tab.url = c.getString(2);
                tab.position = c.getInt(3);
                result.add(tab);
            }
        }
        return result;
    }

    /** Replaces persisted tabs with the current non-private tabs. */
    public synchronized void replaceTabs(List<TabItem> tabs) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("tabs", null, null);
            int position = 0;
            for (TabItem tab : tabs) {
                if (tab.incognito) continue;
                ContentValues values = new ContentValues();
                values.put("title", tab.title == null ? "" : tab.title);
                values.put("url", tab.url == null ? "" : tab.url);
                values.put("position", position++);
                values.put("updated_at", System.currentTimeMillis());
                db.insert("tabs", null, values);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    // ------------------------------------------------------------ bookmarks

    public synchronized boolean isBookmarked(String url) {
        if (url == null || url.isEmpty()) return false;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM bookmarks WHERE url=? LIMIT 1", new String[]{url})) {
            return c.moveToFirst();
        }
    }

    public synchronized void addBookmark(String title, String url) {
        if (url == null || url.isEmpty()) return;
        ContentValues values = new ContentValues();
        values.put("title", title == null || title.trim().isEmpty() ? url : title.trim());
        values.put("url", url);
        values.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("bookmarks", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized void removeBookmark(String url) {
        if (url == null) return;
        getWritableDatabase().delete("bookmarks", "url=?", new String[]{url});
    }

    public synchronized List<BookmarkItem> getBookmarks() {
        List<BookmarkItem> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("bookmarks",
                new String[]{"id", "title", "url", "created_at"},
                null, null, null, null, "created_at DESC")) {
            while (c.moveToNext()) {
                result.add(new BookmarkItem(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3)));
            }
        }
        return result;
    }

    // -------------------------------------------------------------- history

    public synchronized void recordVisit(String title, String url) {
        if (url == null || url.isEmpty()) return;
        long now = System.currentTimeMillis();
        SQLiteDatabase db = getWritableDatabase();
        try (Cursor c = db.rawQuery("SELECT id, url FROM history ORDER BY visited_at DESC, id DESC LIMIT 1", null)) {
            if (c.moveToFirst() && url.equals(c.getString(1))) {
                ContentValues values = new ContentValues();
                if (title != null && !title.trim().isEmpty()) values.put("title", title.trim());
                values.put("visited_at", now);
                db.update("history", values, "id=?", new String[]{String.valueOf(c.getLong(0))});
                return;
            }
        }
        ContentValues values = new ContentValues();
        values.put("title", title == null ? "" : title.trim());
        values.put("url", url);
        values.put("visited_at", now);
        db.insert("history", null, values);
    }

    public List<HistoryItem> getHistory(int limit) {
        List<HistoryItem> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("history",
                new String[]{"id", "title", "url", "visited_at"},
                null, null, null, null, "visited_at DESC, id DESC", String.valueOf(limit))) {
            while (c.moveToNext()) {
                result.add(new HistoryItem(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3)));
            }
        }
        return result;
    }

    public synchronized void clearHistory() {
        getWritableDatabase().delete("history", null, null);
    }

    public synchronized void deleteHistory(long id) {
        getWritableDatabase().delete("history", "id=?", new String[]{String.valueOf(id)});
    }

    // ------------------------------------------------------------ downloads

    public synchronized long insertDownload(DownloadItem item) {
        ContentValues values = downloadValues(item);
        long id = getWritableDatabase().insert("downloads", null, values);
        item.id = id;
        return id;
    }

    public synchronized void updateDownload(DownloadItem item) {
        if (item == null || item.id <= 0) return;
        item.updatedAt = System.currentTimeMillis();
        getWritableDatabase().update("downloads", downloadValues(item), "id=?", new String[]{String.valueOf(item.id)});
    }

    public DownloadItem getDownload(long id) {
        try (Cursor c = getReadableDatabase().query("downloads", null, "id=?", new String[]{String.valueOf(id)}, null, null, null)) {
            return c.moveToFirst() ? readDownload(c) : null;
        }
    }

    public List<DownloadItem> getDownloads() {
        List<DownloadItem> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("downloads", null, null, null, null, null, "created_at DESC, id DESC")) {
            while (c.moveToNext()) result.add(readDownload(c));
        }
        return result;
    }

    public synchronized DownloadItem nextQueuedDownload() {
        try (Cursor c = getReadableDatabase().query("downloads", null,
                "status=?", new String[]{DownloadItem.STATUS_QUEUED}, null, null, "id ASC", "1")) {
            return c.moveToFirst() ? readDownload(c) : null;
        }
    }

    /** Downloads that were mid-flight when the process died are re-queued on service restart. */
    public synchronized void requeueRunningDownloads() {
        ContentValues values = new ContentValues();
        values.put("status", DownloadItem.STATUS_QUEUED);
        values.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("downloads", values, "status=?", new String[]{DownloadItem.STATUS_RUNNING});
    }

    public synchronized void deleteDownloadRow(long id) {
        getWritableDatabase().delete("downloads", "id=?", new String[]{String.valueOf(id)});
    }

    public int countUnfinishedDownloads() {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM downloads WHERE status IN (?,?,?)",
                new String[]{DownloadItem.STATUS_QUEUED, DownloadItem.STATUS_RUNNING, DownloadItem.STATUS_PAUSED})) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    private ContentValues downloadValues(DownloadItem d) {
        ContentValues v = new ContentValues();
        v.put("url", d.url == null ? "" : d.url);
        v.put("page_url", d.pageUrl);
        v.put("title", d.title);
        v.put("kind", d.kind);
        v.put("mime", d.mime);
        v.put("status", d.status);
        v.put("total_bytes", d.totalBytes);
        v.put("downloaded_bytes", d.downloadedBytes);
        v.put("segments_done", d.segmentsDone);
        v.put("segments_total", d.segmentsTotal);
        v.put("file_path", d.filePath);
        v.put("public_uri", d.publicUri);
        v.put("created_at", d.createdAt);
        v.put("updated_at", d.updatedAt);
        v.put("error", d.error);
        return v;
    }

    private DownloadItem readDownload(Cursor c) {
        DownloadItem d = new DownloadItem();
        d.id = c.getLong(c.getColumnIndexOrThrow("id"));
        d.url = c.getString(c.getColumnIndexOrThrow("url"));
        d.pageUrl = c.getString(c.getColumnIndexOrThrow("page_url"));
        d.title = c.getString(c.getColumnIndexOrThrow("title"));
        d.kind = c.getString(c.getColumnIndexOrThrow("kind"));
        d.mime = c.getString(c.getColumnIndexOrThrow("mime"));
        d.status = c.getString(c.getColumnIndexOrThrow("status"));
        d.totalBytes = c.getLong(c.getColumnIndexOrThrow("total_bytes"));
        d.downloadedBytes = c.getLong(c.getColumnIndexOrThrow("downloaded_bytes"));
        d.segmentsDone = c.getInt(c.getColumnIndexOrThrow("segments_done"));
        d.segmentsTotal = c.getInt(c.getColumnIndexOrThrow("segments_total"));
        d.filePath = c.getString(c.getColumnIndexOrThrow("file_path"));
        d.publicUri = c.getString(c.getColumnIndexOrThrow("public_uri"));
        d.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
        d.updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"));
        d.error = c.getString(c.getColumnIndexOrThrow("error"));
        return d;
    }
}
