package io.vela.browser.util;

import java.util.Locale;

/**
 * Classifies URLs and MIME types into download/playback kinds. Pure Java so it can
 * be shared by the browser, the downloader and unit tests.
 */
public final class MediaClassifier {

    public static final String HLS = "hls";
    public static final String DIRECT = "direct";
    public static final String DASH = "dash";
    public static final String STREAM = "stream";

    private MediaClassifier() {
    }

    /** Returns HLS/DIRECT/DASH, or null when the URL does not look like media. */
    public static String classifyUrl(String url) {
        if (url == null || url.isEmpty()) return null;
        String path = pathOf(url);
        if (path.endsWith(".m3u8")) return HLS;
        if (path.endsWith(".mpd")) return DASH;
        if (path.endsWith(".mp4") || path.endsWith(".m4v") || path.endsWith(".webm")
                || path.endsWith(".mkv") || path.endsWith(".mov") || path.endsWith(".ogv")
                || path.endsWith(".3gp")) {
            return DIRECT;
        }
        return null;
    }

    /** Combines URL hints with a MIME type (for example from a server or a source tag). */
    public static String classify(String url, String mime) {
        String byUrl = classifyUrl(url);
        if (byUrl != null) return byUrl;
        String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        if (m.contains("mpegurl")) return HLS;
        if (m.contains("dash+xml")) return DASH;
        if (m.startsWith("video/")) return DIRECT;
        return null;
    }

    /** HLS/DASH media segments should never be offered as standalone downloads. */
    public static boolean isSegmentFile(String url) {
        if (url == null) return false;
        String path = pathOf(url);
        return path.endsWith(".ts") || path.endsWith(".m4s") || path.endsWith(".aac")
                || path.endsWith(".mp3") || path.endsWith(".key") || path.endsWith(".vtt");
    }

    public static boolean isDownloadable(String kind) {
        return HLS.equals(kind) || DIRECT.equals(kind);
    }

    public static String extension(String kind) {
        if (HLS.equals(kind)) return "ts";
        if (DASH.equals(kind)) return "mpd";
        return "mp4";
    }

    public static String label(String kind) {
        if (HLS.equals(kind)) return "HLS stream";
        if (DASH.equals(kind)) return "DASH manifest";
        if (STREAM.equals(kind)) return "Protected stream";
        if (DIRECT.equals(kind)) return "Video file";
        return "Media";
    }

    private static String pathOf(String url) {
        String value = url;
        int hash = value.indexOf('#');
        if (hash >= 0) value = value.substring(0, hash);
        int query = value.indexOf('?');
        if (query >= 0) value = value.substring(0, query);
        String lower = value.toLowerCase(Locale.ROOT);
        int scheme = lower.indexOf("://");
        if (scheme >= 0) {
            int slash = lower.indexOf('/', scheme + 3);
            lower = slash >= 0 ? lower.substring(slash) : "";
        }
        return lower;
    }
}
