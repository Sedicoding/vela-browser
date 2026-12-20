package io.vela.browser.data;

public class DownloadItem {
    public static final String STATUS_QUEUED = "queued";
    public static final String STATUS_RUNNING = "running";
    public static final String STATUS_PAUSED = "paused";
    public static final String STATUS_COMPLETED = "completed";
    public static final String STATUS_FAILED = "failed";

    public long id;
    public String url;
    public String pageUrl;
    public String title;
    public String kind;
    public String mime;
    public String status = STATUS_QUEUED;
    public long totalBytes;
    public long downloadedBytes;
    public int segmentsDone;
    public int segmentsTotal;
    public String filePath;
    public String publicUri;
    public long createdAt;
    public long updatedAt;
    public String error;

    public boolean isActive() {
        return STATUS_RUNNING.equals(status) || STATUS_QUEUED.equals(status);
    }

    public boolean isUnfinished() {
        return STATUS_RUNNING.equals(status) || STATUS_QUEUED.equals(status) || STATUS_PAUSED.equals(status);
    }

    public boolean isTerminal() {
        return STATUS_COMPLETED.equals(status) || STATUS_FAILED.equals(status);
    }
}
