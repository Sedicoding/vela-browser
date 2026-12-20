package io.vela.browser.util;

import java.util.Locale;

/**
 * A single video/audio resource discovered on a page, assembled from the injected
 * JavaScript bridge and native request sniffing.
 */
public class MediaItem {
    public String url;
    public String kind;
    public String title;
    public String pageTitle;
    public String pageUrl;
    public String poster;
    public String mime;
    public int width;
    public int height;
    public double duration;
    public String origin = "page";
    public boolean downloadable;
    public boolean protectedStream;
    public String id;

    public MediaItem() {
    }

    public boolean downloadAllowed() {
        return !protectedStream && downloadable && MediaClassifier.isDownloadable(kind) && UrlHelper.isHttpUrl(url);
    }

    public boolean playable() {
        return !protectedStream && UrlHelper.isHttpUrl(url)
                && (MediaClassifier.HLS.equals(kind) || MediaClassifier.DIRECT.equals(kind) || MediaClassifier.DASH.equals(kind));
    }

    public String detailLine() {
        StringBuilder sb = new StringBuilder();
        sb.append(MediaClassifier.label(kind));
        if (width > 0 && height > 0) {
            sb.append(" • ").append(width).append("×").append(height);
        }
        if (duration > 0) {
            sb.append(" • ").append(Formatters.duration(duration));
        }
        sb.append(" • ").append("network".equals(origin) ? "detected in traffic" : "found in page");
        return sb.toString();
    }

    public String shortTitle() {
        String value = title != null && !title.trim().isEmpty() ? title.trim() : (pageTitle != null ? pageTitle.trim() : "");
        if (value.isEmpty()) {
            String path = url == null ? "" : url;
            int query = path.indexOf('?');
            if (query >= 0) path = path.substring(0, query);
            int slash = path.lastIndexOf('/');
            if (slash >= 0) path = path.substring(slash + 1);
            value = path.isEmpty() ? "Video" : path;
        }
        if (value.length() > 90) value = value.substring(0, 87) + "…";
        return value;
    }

    public static String keyFor(String url) {
        if (url == null) return "";
        return url.toLowerCase(Locale.ROOT).trim();
    }
}
