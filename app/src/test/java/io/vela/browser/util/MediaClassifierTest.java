package io.vela.browser.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MediaClassifierTest {

    @Test
    public void directVideoExtensions() {
        assertEquals(MediaClassifier.DIRECT, MediaClassifier.classifyUrl("https://cdn.example.com/clip.mp4"));
        assertEquals(MediaClassifier.DIRECT, MediaClassifier.classifyUrl("https://cdn.example.com/clip.WEBM?token=abc"));
        assertEquals(MediaClassifier.DIRECT, MediaClassifier.classifyUrl("https://cdn.example.com/a/b/c.mov#t=3"));
        assertEquals(MediaClassifier.DIRECT, MediaClassifier.classifyUrl("https://cdn.example.com/movie.mkv"));
    }

    @Test
    public void manifestsAreClassified() {
        assertEquals(MediaClassifier.HLS, MediaClassifier.classifyUrl("https://cdn.example.com/master.m3u8?hd=1"));
        assertEquals(MediaClassifier.DASH, MediaClassifier.classifyUrl("https://cdn.example.com/stream.mpd"));
    }

    @Test
    public void mimeTypesHelpWhenExtensionIsMissing() {
        assertEquals(MediaClassifier.HLS, MediaClassifier.classify("https://cdn.example.com/play?id=4", "application/vnd.apple.mpegurl"));
        assertEquals(MediaClassifier.DASH, MediaClassifier.classify("https://cdn.example.com/play?id=4", "application/dash+xml"));
        assertEquals(MediaClassifier.DIRECT, MediaClassifier.classify("https://cdn.example.com/play?id=4", "video/mp4"));
        assertNull(MediaClassifier.classify("https://cdn.example.com/page", "text/html"));
    }

    @Test
    public void nonMediaUrlsAreIgnored() {
        assertNull(MediaClassifier.classifyUrl("https://example.com/watch?v=1"));
        assertNull(MediaClassifier.classifyUrl("https://example.com/mp4/info.html"));
        assertNull(MediaClassifier.classifyUrl(""));
        assertNull(MediaClassifier.classifyUrl(null));
    }

    @Test
    public void hlsSegmentsAreNotStandaloneDownloads() {
        assertTrue(MediaClassifier.isSegmentFile("https://cdn.example.com/seg-001.ts"));
        assertTrue(MediaClassifier.isSegmentFile("https://cdn.example.com/init.m4s?x=1"));
        assertFalse(MediaClassifier.isSegmentFile("https://cdn.example.com/movie.mp4"));
        assertNull(MediaClassifier.classifyUrl("https://cdn.example.com/seg-001.ts"));
    }

    @Test
    public void onlyHlsAndDirectAreDownloadable() {
        assertTrue(MediaClassifier.isDownloadable(MediaClassifier.HLS));
        assertTrue(MediaClassifier.isDownloadable(MediaClassifier.DIRECT));
        assertFalse(MediaClassifier.isDownloadable(MediaClassifier.DASH));
        assertFalse(MediaClassifier.isDownloadable(MediaClassifier.STREAM));
    }
}
