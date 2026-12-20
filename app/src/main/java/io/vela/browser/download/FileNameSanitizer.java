package io.vela.browser.download;

import java.util.Locale;

/** Makes user-controlled titles and URL paths safe to use as device file names. */
public final class FileNameSanitizer {

    private static final int MAX_BASE_LENGTH = 90;

    private FileNameSanitizer() {
    }

    public static String sanitize(String input, String fallback) {
        String value = input == null ? "" : input;
        StringBuilder out = new StringBuilder(value.length());
        boolean lastWasSpace = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean illegal = c < 32 || c == 127 || c == '\\' || c == '/' || c == ':' || c == '*'
                    || c == '?' || c == '"' || c == '<' || c == '>' || c == '|';
            if (illegal) c = ' ';
            if (Character.isWhitespace(c)) {
                if (!lastWasSpace && out.length() > 0) out.append(' ');
                lastWasSpace = true;
            } else {
                out.append(c);
                lastWasSpace = false;
            }
        }
        String cleaned = out.toString().trim();
        while (cleaned.startsWith(".")) cleaned = cleaned.substring(1).trim();
        if (cleaned.toLowerCase(Locale.ROOT).matches("(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?")) {
            cleaned = "_" + cleaned;
        }
        if (cleaned.codePointCount(0, cleaned.length()) > MAX_BASE_LENGTH) {
            int end = cleaned.offsetByCodePoints(0, MAX_BASE_LENGTH);
            cleaned = cleaned.substring(0, end).trim();
        }
        while (cleaned.endsWith(".") || cleaned.endsWith(" ")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        }
        if (cleaned.isEmpty()) cleaned = fallback == null || fallback.isEmpty() ? "vela-download" : fallback;
        return cleaned;
    }

    /**
     * Returns a sanitized base name without a duplicate media extension. "My clip.mp4" + "mp4"
     * becomes "My clip", while "My clip" stays "My clip".
     */
    public static String baseName(String title, String fallback) {
        String safe = sanitize(title, fallback);
        String lower = safe.toLowerCase(Locale.ROOT);
        String[] known = {".mp4", ".m4v", ".webm", ".mkv", ".mov", ".ogv", ".3gp", ".ts", ".m3u8", ".mpd", ".mp3", ".m4a"};
        for (String ext : known) {
            if (lower.endsWith(ext) && safe.length() > ext.length() + 1) {
                return safe.substring(0, safe.length() - ext.length()).trim();
            }
        }
        return safe;
    }

    public static String withExtension(String title, String extension, String fallback) {
        String base = baseName(title, fallback);
        String ext = sanitize(extension == null ? "" : extension, "bin").replace(" ", "").toLowerCase(Locale.ROOT);
        if (ext.startsWith(".")) ext = ext.substring(1);
        if (ext.isEmpty()) ext = "bin";
        // Avoid "notes.txt.txt" when a server-supplied title already ends with the target extension.
        String suffix = "." + ext;
        if (base.toLowerCase(Locale.ROOT).endsWith(suffix) && base.length() > suffix.length()) {
            base = base.substring(0, base.length() - suffix.length()).trim();
        }
        if (base.isEmpty()) base = sanitize(fallback, "vela-download");
        return base + "." + ext;
    }

    /** Extracts a filename from a Content-Disposition header, or returns null. */
    public static String fromContentDisposition(String header) {
        if (header == null || header.isEmpty()) return null;
        String lower = header.toLowerCase(Locale.ROOT);
        int star = lower.indexOf("filename*=");
        if (star >= 0) {
            String part = header.substring(star + "filename*=".length());
            int semi = part.indexOf(';');
            if (semi >= 0) part = part.substring(0, semi);
            part = part.trim().replace("\"", "");
            int quote = part.indexOf("''");
            if (quote >= 0) part = part.substring(quote + 2);
            try {
                String decoded = java.net.URLDecoder.decode(part, "UTF-8");
                if (!decoded.trim().isEmpty()) return sanitize(decoded, null);
            } catch (Exception ignored) {
                // fall through to the plain filename parameter
            }
        }
        int plain = lower.indexOf("filename=");
        if (plain >= 0) {
            String part = header.substring(plain + "filename=".length()).trim();
            int semi = part.indexOf(';');
            if (semi >= 0) part = part.substring(0, semi);
            part = part.trim();
            if (part.length() >= 2 && part.startsWith("\"") && part.endsWith("\"")) {
                part = part.substring(1, part.length() - 1);
            }
            if (!part.trim().isEmpty()) return sanitize(part, null);
        }
        return null;
    }

    /** Best-effort extension lookup from a URL path, or the supplied fallback. */
    public static String extensionFromUrl(String url, String fallback) {
        if (url == null) return fallback;
        String value = url;
        int hash = value.indexOf('#');
        if (hash >= 0) value = value.substring(0, hash);
        int query = value.indexOf('?');
        if (query >= 0) value = value.substring(0, query);
        int slash = value.lastIndexOf('/');
        String last = slash >= 0 ? value.substring(slash + 1) : value;
        int dot = last.lastIndexOf('.');
        if (dot > 0 && dot < last.length() - 1) {
            String ext = last.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (ext.matches("[a-z0-9]{1,5}") && !ext.equals("php") && !ext.equals("html") && !ext.equals("jsp") && !ext.equals("asp")) {
                return ext;
            }
        }
        return fallback;
    }
}
