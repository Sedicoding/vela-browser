package io.vela.browser.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class HlsPlaylistParserTest {

    private static final String BASE = "https://cdn.example.com/videos/movie/master.m3u8?token=abc";

    @Test
    public void picksHighestBandwidthVariantAndResolvesRelativeUrls() throws Exception {
        String master = "#EXTM3U\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360\n"
                + "low/index.m3u8\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=4500000,RESOLUTION=1920x1080\n"
                + "high/index.m3u8?q=hd\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=1800000,RESOLUTION=1280x720\n"
                + "mid/index.m3u8\n";
        assertTrue(HlsPlaylistParser.isMasterPlaylist(master));
        List<HlsPlaylistParser.MasterVariant> variants = HlsPlaylistParser.parseMaster(master, BASE);
        assertEquals(3, variants.size());
        HlsPlaylistParser.MasterVariant best = HlsPlaylistParser.pickBestVariant(variants);
        assertEquals(4500000, best.bandwidth);
        assertEquals("https://cdn.example.com/videos/movie/high/index.m3u8?q=hd", best.url);
        assertEquals("1920x1080", best.resolution);
    }

    @Test
    public void absoluteAndSchemeRelativeUrisArePreservedOrResolved() {
        assertEquals("https://other.cdn/seg.ts", HlsPlaylistParser.resolve(BASE, "https://other.cdn/seg.ts"));
        assertEquals("https://other.cdn/seg.ts", HlsPlaylistParser.resolve(BASE, "//other.cdn/seg.ts"));
        assertEquals("https://cdn.example.com/videos/movie/seg-1.ts", HlsPlaylistParser.resolve(BASE, "seg-1.ts"));
    }

    @Test
    public void parsesVodPlaylistWithKeysMapAndByteRanges() throws Exception {
        String media = "#EXTM3U\n"
                + "#EXT-X-VERSION:7\n"
                + "#EXT-X-TARGETDURATION:6\n"
                + "#EXT-X-MEDIA-SEQUENCE:10\n"
                + "#EXT-X-PLAYLIST-TYPE:VOD\n"
                + "#EXT-X-KEY:METHOD=AES-128,URI=\"keys/key.bin\",IV=0x0000000000000000000000000000000A\n"
                + "#EXT-X-MAP:URI=\"init.mp4\",BYTERANGE=\"720@0\"\n"
                + "#EXTINF:4.5,\n"
                + "#EXT-X-BYTERANGE:1000@720\n"
                + "media.mp4\n"
                + "#EXTINF:5.5,\n"
                + "#EXT-X-BYTERANGE:1200\n"
                + "media.mp4\n"
                + "#EXT-X-ENDLIST\n";
        HlsPlaylistParser.MediaPlaylist playlist = HlsPlaylistParser.parseMedia(media, "https://cdn.example.com/videos/movie/index.m3u8");
        assertEquals(2, playlist.segments.size());
        assertEquals(10.0, playlist.totalDuration, 0.001);
        assertEquals(10, playlist.mediaSequence);
        assertTrue(playlist.endList);
        assertTrue(playlist.encrypted);
        assertTrue(playlist.fmp4);

        HlsPlaylistParser.Segment first = playlist.segments.get(0);
        assertEquals("https://cdn.example.com/videos/movie/media.mp4", first.url);
        assertEquals(10, first.sequence);
        assertEquals(4.5, first.duration, 0.001);
        assertNotNull(first.byteRange);
        assertEquals(720, first.byteRange.offset);
        assertEquals(1000, first.byteRange.length);
        assertEquals("AES-128", first.key.method);
        assertEquals("https://cdn.example.com/videos/movie/keys/key.bin", first.key.uri);
        assertEquals("0x0000000000000000000000000000000A", first.key.ivHex);
        assertEquals("https://cdn.example.com/videos/movie/init.mp4", first.map.url);
        assertEquals(0, first.map.byteRange.offset);
        assertEquals(720, first.map.byteRange.length);

        HlsPlaylistParser.Segment second = playlist.segments.get(1);
        assertEquals(11, second.sequence);
        assertEquals(1720, second.byteRange.offset);
        assertEquals(1200, second.byteRange.length);
        assertEquals(first.key.method, second.key.method);
    }

    @Test
    public void parsesTsPlaylistAndLiveFlag() throws Exception {
        String media = "#EXTM3U\n"
                + "#EXT-X-TARGETDURATION:10\n"
                + "#EXTINF:9.9,\n"
                + "seg0.ts\n"
                + "#EXTINF:9.9,\n"
                + "seg1.ts\n";
        HlsPlaylistParser.MediaPlaylist playlist = HlsPlaylistParser.parseMedia(media, BASE);
        assertEquals(2, playlist.segments.size());
        assertFalse(playlist.endList);
        assertFalse(playlist.encrypted);
        assertFalse(playlist.fmp4);
        assertEquals("https://cdn.example.com/videos/movie/seg0.ts", playlist.segments.get(0).url);
        assertEquals("https://cdn.example.com/videos/movie/seg1.ts", playlist.segments.get(1).url);
        assertNull(playlist.segments.get(0).key);
        assertNull(playlist.segments.get(0).map);
    }

    @Test
    public void methodNoneClearsPreviousKey() throws Exception {
        String media = "#EXTM3U\n"
                + "#EXT-X-KEY:METHOD=AES-128,URI=\"k1\"\n"
                + "#EXTINF:2,\n"
                + "a.ts\n"
                + "#EXT-X-KEY:METHOD=NONE\n"
                + "#EXTINF:2,\n"
                + "b.ts\n"
                + "#EXT-X-ENDLIST\n";
        HlsPlaylistParser.MediaPlaylist playlist = HlsPlaylistParser.parseMedia(media, BASE);
        assertEquals("AES-128", playlist.segments.get(0).key.method);
        assertNull(playlist.segments.get(1).key);
        assertEquals("https://cdn.example.com/videos/movie/k1", playlist.segments.get(0).key.uri);
    }

    @Test(expected = HlsPlaylistParser.PlaylistException.class)
    public void emptyPlaylistIsRejected() throws Exception {
        HlsPlaylistParser.parseMedia("#EXTM3U\n#EXT-X-ENDLIST\n", BASE);
    }
}
