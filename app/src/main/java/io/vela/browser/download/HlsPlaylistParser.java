package io.vela.browser.download;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Small, dependency-free HLS (M3U8) parser. It understands master playlists, VOD media
 * playlists, AES-128 keys, byte ranges, and EXT-X-MAP init segments. It deliberately
 * does not try to be a full RFC 8216 implementation; live playlists are rejected by the
 * downloader because there is no finite file to save.
 */
public final class HlsPlaylistParser {

    private static final Pattern ATTRIBUTE = Pattern.compile("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)");
    private static final Pattern BYTERANGE = Pattern.compile("^(\\d+)(?:@(\\d+))?$");

    private HlsPlaylistParser() {
    }

    public static class PlaylistException extends Exception {
        public PlaylistException(String message) {
            super(message);
        }
    }

    public static final class MasterVariant {
        public final String url;
        public final long bandwidth;
        public final String resolution;

        public MasterVariant(String url, long bandwidth, String resolution) {
            this.url = url;
            this.bandwidth = bandwidth;
            this.resolution = resolution;
        }
    }

    public static final class Key {
        public final String method;
        public final String uri;
        public final String ivHex;

        public Key(String method, String uri, String ivHex) {
            this.method = method;
            this.uri = uri;
            this.ivHex = ivHex;
        }
    }

    public static final class ByteRange {
        public final long offset;
        public final long length;

        public ByteRange(long offset, long length) {
            this.offset = offset;
            this.length = length;
        }
    }

    public static final class MapInfo {
        public final String url;
        public final ByteRange byteRange;

        public MapInfo(String url, ByteRange byteRange) {
            this.url = url;
            this.byteRange = byteRange;
        }
    }

    public static final class Segment {
        public final String url;
        public final int sequence;
        public final double duration;
        public final ByteRange byteRange;
        public final Key key;
        public final MapInfo map;

        public Segment(String url, int sequence, double duration, ByteRange byteRange, Key key, MapInfo map) {
            this.url = url;
            this.sequence = sequence;
            this.duration = duration;
            this.byteRange = byteRange;
            this.key = key;
            this.map = map;
        }
    }

    public static final class MediaPlaylist {
        public final List<Segment> segments;
        public final double totalDuration;
        public final boolean endList;
        public final int targetDuration;
        public final int mediaSequence;
        public final boolean encrypted;
        public final boolean fmp4;

        MediaPlaylist(List<Segment> segments, double totalDuration, boolean endList, int targetDuration,
                      int mediaSequence, boolean encrypted, boolean fmp4) {
            this.segments = segments;
            this.totalDuration = totalDuration;
            this.endList = endList;
            this.targetDuration = targetDuration;
            this.mediaSequence = mediaSequence;
            this.encrypted = encrypted;
            this.fmp4 = fmp4;
        }
    }

    public static boolean isMasterPlaylist(String text) {
        return text != null && text.contains("#EXT-X-STREAM-INF");
    }

    public static List<MasterVariant> parseMaster(String text, String playlistUrl) throws PlaylistException {
        if (text == null) throw new PlaylistException("Empty playlist");
        List<MasterVariant> variants = new ArrayList<>();
        String[] lines = text.split("\\r?\\n");
        long pendingBandwidth = -1;
        String pendingResolution = null;
        boolean expectingUri = false;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("#")) {
                if (line.startsWith("#EXT-X-STREAM-INF:")) {
                    Map<String, String> attrs = parseAttributes(line.substring(line.indexOf(':') + 1));
                    pendingBandwidth = parseLong(attrs.get("BANDWIDTH"), -1);
                    if (pendingBandwidth < 0) pendingBandwidth = parseLong(attrs.get("AVERAGE-BANDWIDTH"), -1);
                    pendingResolution = clean(attrs.get("RESOLUTION"));
                    expectingUri = true;
                }
                continue;
            }
            if (expectingUri) {
                variants.add(new MasterVariant(resolve(playlistUrl, line), pendingBandwidth, pendingResolution));
                pendingBandwidth = -1;
                pendingResolution = null;
                expectingUri = false;
            }
        }
        if (variants.isEmpty()) throw new PlaylistException("Master playlist has no variants");
        return variants;
    }

    public static MasterVariant pickBestVariant(List<MasterVariant> variants) {
        MasterVariant best = null;
        for (MasterVariant variant : variants) {
            if (best == null || variant.bandwidth > best.bandwidth) best = variant;
        }
        return best;
    }

    public static MediaPlaylist parseMedia(String text, String playlistUrl) throws PlaylistException {
        if (text == null) throw new PlaylistException("Empty playlist");
        List<Segment> segments = new ArrayList<>();
        Map<String, Long> lastRangeEnd = new HashMap<>();
        int mediaSequence = 0;
        int targetDuration = 0;
        boolean endList = false;
        boolean encrypted = false;
        boolean fmp4 = false;
        double pendingDuration = 0;
        boolean hasPendingDuration = false;
        ByteRange pendingRange = null;
        MapInfo currentMap = null;
        Key currentKey = null;
        double totalDuration = 0;

        String[] lines = text.split("\\r?\\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("#")) {
                if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                    mediaSequence = (int) parseLong(line.substring(line.indexOf(':') + 1), 0);
                } else if (line.startsWith("#EXT-X-TARGETDURATION:")) {
                    targetDuration = (int) parseLong(line.substring(line.indexOf(':') + 1), 0);
                } else if (line.startsWith("#EXT-X-ENDLIST")) {
                    endList = true;
                } else if (line.startsWith("#EXTINF:")) {
                    String value = line.substring("#EXTINF:".length());
                    int comma = value.indexOf(',');
                    if (comma >= 0) value = value.substring(0, comma);
                    pendingDuration = parseDouble(value, 0);
                    hasPendingDuration = true;
                } else if (line.startsWith("#EXT-X-BYTERANGE:")) {
                    pendingRange = parseByteRange(line.substring("#EXT-X-BYTERANGE:".length()));
                } else if (line.startsWith("#EXT-X-KEY:")) {
                    Map<String, String> attrs = parseAttributes(line.substring(line.indexOf(':') + 1));
                    String method = clean(attrs.get("METHOD"));
                    if (method == null || "NONE".equalsIgnoreCase(method)) {
                        currentKey = null;
                    } else {
                        String uri = clean(attrs.get("URI"));
                        String iv = clean(attrs.get("IV"));
                        if (uri != null) uri = resolve(playlistUrl, uri);
                        currentKey = new Key(method.toUpperCase(Locale.ROOT), uri, iv);
                        encrypted = true;
                    }
                } else if (line.startsWith("#EXT-X-MAP:")) {
                    Map<String, String> attrs = parseAttributes(line.substring(line.indexOf(':') + 1));
                    String uri = clean(attrs.get("URI"));
                    if (uri != null) {
                        ByteRange range = parseByteRange(clean(attrs.get("BYTERANGE")));
                        currentMap = new MapInfo(resolve(playlistUrl, uri), range);
                        fmp4 = true;
                    }
                }
                continue;
            }

            String url = resolve(playlistUrl, line);
            ByteRange range = pendingRange;
            if (range != null && pendingRange.offset < 0) {
                long inferred = lastRangeEnd.getOrDefault(url, 0L);
                range = new ByteRange(inferred, pendingRange.length);
            }
            if (range != null) lastRangeEnd.put(url, range.offset + range.length);

            int sequence = mediaSequence + segments.size();
            double duration = hasPendingDuration ? pendingDuration : 0;
            segments.add(new Segment(url, sequence, duration, range, currentKey, currentMap));
            totalDuration += duration;
            if (currentMap != null) fmp4 = true;
            if (url.toLowerCase(Locale.ROOT).contains(".m4s")) fmp4 = true;

            pendingDuration = 0;
            hasPendingDuration = false;
            pendingRange = null;
        }

        if (segments.isEmpty()) throw new PlaylistException("Playlist has no media segments");
        return new MediaPlaylist(segments, totalDuration, endList, targetDuration, mediaSequence, encrypted, fmp4);
    }

    public static String resolve(String baseUrl, String reference) {
        if (reference == null) return "";
        String ref = reference.trim();
        if (ref.startsWith("http://") || ref.startsWith("https://")) return ref;
        if (ref.startsWith("//")) {
            if (baseUrl != null && baseUrl.startsWith("https://")) return "https:" + ref;
            return "http:" + ref;
        }
        try {
            URI base = URI.create(baseUrl.replace(" ", "%20"));
            return base.resolve(ref.replace(" ", "%20")).toString();
        } catch (Exception ignored) {
            // Fall back to a simple directory join for malformed base URLs.
            if (baseUrl == null) return ref;
            int slash = baseUrl.lastIndexOf('/');
            if (slash < 0) return ref;
            return baseUrl.substring(0, slash + 1) + ref;
        }
    }

    private static ByteRange parseByteRange(String value) {
        if (value == null) return null;
        Matcher matcher = BYTERANGE.matcher(value.trim());
        if (!matcher.matches()) return null;
        long length = parseLong(matcher.group(1), 0);
        long offset = matcher.group(2) != null ? parseLong(matcher.group(2), 0) : -1;
        return new ByteRange(offset, length);
    }

    private static Map<String, String> parseAttributes(String value) {
        Map<String, String> attrs = new HashMap<>();
        Matcher matcher = ATTRIBUTE.matcher(value);
        while (matcher.find()) {
            String key = matcher.group(1);
            String raw = matcher.group(2);
            if (raw == null) raw = "";
            attrs.put(key, raw.trim());
        }
        return attrs;
    }

    private static String clean(String value) {
        if (value == null) return null;
        String v = value.trim();
        if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
            v = v.substring(1, v.length() - 1);
        }
        return v.isEmpty() ? null : v;
    }

    private static long parseLong(String value, long fallback) {
        if (value == null) return fallback;
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double parseDouble(String value, double fallback) {
        if (value == null) return fallback;
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
