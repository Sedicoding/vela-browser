package io.vela.browser.util;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Pure-Java address bar and URL helpers. Kept free of Android imports so the rules
 * can be exercised by fast JVM unit tests.
 */
public final class UrlHelper {

    private static final Pattern SCHEME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*:.*");
    private static final Pattern IPV4 = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?(/.*)?$");
    private static final Pattern LOCAL_HOST = Pattern.compile("^(localhost|127\\.0\\.0\\.1|\\[::1\\])(:\\d+)?(/.*)?$", Pattern.CASE_INSENSITIVE);

    private UrlHelper() {
    }

    /**
     * Converts whatever the user typed into the address pill into a URL to load.
     * Returns null for blank input.
     */
    public static String toNavigableUrl(String input, String searchTemplate) {
        if (input == null) return null;
        String value = input.trim();
        if (value.isEmpty()) return null;

        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return value;
        }

        boolean hasWhitespace = false;
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) {
                hasWhitespace = true;
                break;
            }
        }

        if (!hasWhitespace && looksLikeHost(value)) {
            if (LOCAL_HOST.matcher(value).matches() || IPV4.matcher(value).matches()) {
                return "http://" + value;
            }
            return "https://" + value;
        }

        if (!hasWhitespace && SCHEME.matcher(value).matches()) {
            if (lower.startsWith("about:")) {
                return null;
            }
            return searchUrl(searchTemplate, value);
        }

        return searchUrl(searchTemplate, value);
    }

    public static String searchUrl(String template, String query) {
        String encoded;
        try {
            encoded = URLEncoder.encode(query, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            encoded = query;
        }
        return String.format(Locale.ROOT, template, encoded);
    }

    private static boolean looksLikeHost(String value) {
        if (LOCAL_HOST.matcher(value).matches()) return true;
        if (IPV4.matcher(value).matches()) return true;
        if (value.startsWith("[")) return true;
        int slash = value.indexOf('/');
        String authority = slash >= 0 ? value.substring(0, slash) : value;
        int colon = authority.indexOf(':');
        String host = colon >= 0 ? authority.substring(0, colon) : authority;
        return host.contains(".") && !host.startsWith(".") && !host.endsWith(".");
    }

    public static boolean isHttpUrl(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    public static boolean isHomeUrl(String url) {
        return url == null || url.isEmpty() || "about:blank".equals(url) || "vela://home".equals(url);
    }

    /** Returns a compact host label for display, e.g. "m.youtube.com" or "example.com". */
    public static String host(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if (host != null && !host.isEmpty()) {
                return stripWww(host);
            }
        } catch (Exception ignored) {
            // Fall through to the regex-free manual parser below.
        }
        String rest = url;
        int scheme = rest.indexOf("://");
        if (scheme >= 0) rest = rest.substring(scheme + 3);
        int slash = rest.indexOf('/');
        if (slash >= 0) rest = rest.substring(0, slash);
        int query = rest.indexOf('?');
        if (query >= 0) rest = rest.substring(0, query);
        int at = rest.indexOf('@');
        if (at >= 0) rest = rest.substring(at + 1);
        return stripWww(rest);
    }

    private static String stripWww(String host) {
        String lower = host.toLowerCase(Locale.ROOT);
        if (lower.startsWith("www.")) return host.substring(4);
        return host;
    }

    /** Decodes a percent-encoded URL component for the rare cases where the result is shown to the user. */
    public static String safeDecode(String value) {
        if (value == null) return "";
        try {
            return java.net.URLDecoder.decode(value, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return value;
        }
    }
}
