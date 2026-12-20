package io.vela.browser.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class FileNameSanitizerTest {

    @Test
    public void stripsPathTraversalAndIllegalCharacters() {
        assertEquals("etc passwd", FileNameSanitizer.sanitize("../../etc/passwd", "fallback"));
        assertEquals("a b c", FileNameSanitizer.sanitize("a:b*c?\"<>|", "fallback"));
        assertEquals("clip name", FileNameSanitizer.sanitize("  clip   name  ", "fallback"));
    }

    @Test
    public void emptyOrDotsOnlyFallsBack() {
        assertEquals("vela-video", FileNameSanitizer.sanitize("...", "vela-video"));
        assertEquals("vela-video", FileNameSanitizer.sanitize("   ", "vela-video"));
        assertEquals("vela-download", FileNameSanitizer.sanitize(null, "vela-download"));
    }

    @Test
    public void windowsReservedNamesArePrefixed() {
        assertEquals("_CON", FileNameSanitizer.sanitize("CON", "x"));
        assertEquals("_nul.txt", FileNameSanitizer.sanitize("nul.txt", "x"));
    }

    @Test
    public void longNamesAreTruncatedButKeepExtensionWhenAppended() {
        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 250; i++) longName.append('a');
        String withExt = FileNameSanitizer.withExtension(longName.toString(), "mp4", "x");
        assertEquals("mp4", withExt.substring(withExt.length() - 3));
        assertEquals(94, withExt.length());
    }

    @Test
    public void duplicateExtensionIsNotRepeated() {
        assertEquals("My clip.mp4", FileNameSanitizer.withExtension("My clip.mp4", "mp4", "x"));
        assertEquals("My clip.mp4", FileNameSanitizer.withExtension("My clip", ".MP4", "x"));
        assertEquals("Holiday.ts", FileNameSanitizer.withExtension("Holiday", "ts", "x"));
        assertEquals("fallback.webm", FileNameSanitizer.withExtension("", "webm", "fallback"));
        assertEquals("notes.txt", FileNameSanitizer.withExtension("notes.txt", "txt", "x"));
        assertEquals("data.json", FileNameSanitizer.withExtension("data.json", "json", "x"));
    }

    @Test
    public void contentDispositionFilenameIsParsed() {
        assertEquals("holiday.mp4", FileNameSanitizer.fromContentDisposition("attachment; filename=\"holiday.mp4\""));
        assertEquals("my video.mp4", FileNameSanitizer.fromContentDisposition("attachment; filename*=UTF-8''my%20video.mp4"));
        assertEquals("plain.mp4", FileNameSanitizer.fromContentDisposition("attachment; filename=plain.mp4; size=10"));
        assertNull(FileNameSanitizer.fromContentDisposition("inline"));
    }

    @Test
    public void extensionComesFromUrlPath() {
        assertEquals("mp4", FileNameSanitizer.extensionFromUrl("https://cdn.example.com/a/b/clip.mp4?token=1", "bin"));
        assertEquals("m3u8", FileNameSanitizer.extensionFromUrl("https://cdn.example.com/live/master.m3u8", "bin"));
        assertEquals("bin", FileNameSanitizer.extensionFromUrl("https://cdn.example.com/watch.php?file=a.mp4", "bin"));
        assertEquals("bin", FileNameSanitizer.extensionFromUrl("https://cdn.example.com/", "bin"));
    }
}
