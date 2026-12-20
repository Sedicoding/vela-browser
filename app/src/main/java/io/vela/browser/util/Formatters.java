package io.vela.browser.util;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

import io.vela.browser.data.DownloadItem;

public final class Formatters {

    private Formatters() {
    }

    public static String bytes(long bytes) {
        if (bytes <= 0) return "0 B";
        if (bytes < 1024) return bytes + " B";
        double value = bytes;
        String[] units = {"KB", "MB", "GB", "TB"};
        int unit = -1;
        do {
            value /= 1024.0;
            unit++;
        } while (value >= 1024 && unit < units.length - 1);
        if (unit == 0) return String.format(Locale.US, "%.0f %s", value, units[unit]);
        return String.format(Locale.US, "%.1f %s", value, units[unit]);
    }

    public static String speed(float rate) {
        BigDecimal decimal = BigDecimal.valueOf(rate).stripTrailingZeros();
        return decimal.toPlainString() + "×";
    }

    public static String duration(double seconds) {
        if (seconds <= 0 || Double.isNaN(seconds) || Double.isInfinite(seconds)) return "0:00";
        long total = Math.round(seconds);
        long hours = total / 3600;
        long minutes = (total % 3600) / 60;
        long secs = total % 60;
        if (hours > 0) return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs);
        return String.format(Locale.US, "%d:%02d", minutes, secs);
    }

    public static int progress(DownloadItem item) {
        if (item == null) return 0;
        if (DownloadItem.STATUS_COMPLETED.equals(item.status)) return 100;
        if (item.totalBytes > 0) {
            long done = Math.max(0, Math.min(item.downloadedBytes, item.totalBytes));
            return (int) Math.round(done * 100.0 / item.totalBytes);
        }
        if (item.segmentsTotal > 0) {
            long done = Math.max(0, Math.min(item.segmentsDone, item.segmentsTotal));
            return (int) Math.round(done * 100.0 / item.segmentsTotal);
        }
        return 0;
    }

    public static String percent(int value) {
        return Math.max(0, Math.min(100, value)) + "%";
    }

    public static String scaled(double value) {
        BigDecimal decimal = BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros();
        return decimal.toPlainString();
    }
}
