package io.vela.browser.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class UrlHelperTest {

    private static final String DDG = "https://duckduckgo.com/?q=%s";

    @Test
    public void blankInputReturnsNull() {
        assertNull(UrlHelper.toNavigableUrl(null, DDG));
        assertNull(UrlHelper.toNavigableUrl("   ", DDG));
    }

    @Test
    public void explicitHttpUrlsArePreserved() {
        assertEquals("https://example.com/watch?v=1", UrlHelper.toNavigableUrl("https://example.com/watch?v=1", DDG));
        assertEquals("http://example.com/", UrlHelper.toNavigableUrl("  http://example.com/  ", DDG));
    }

    @Test
    public void bareDomainGetsHttps() {
        assertEquals("https://vimeo.com", UrlHelper.toNavigableUrl("vimeo.com", DDG));
        assertEquals("https://www.youtube.com/watch?v=abc", UrlHelper.toNavigableUrl("www.youtube.com/watch?v=abc", DDG));
    }

    @Test
    public void localhostAndIpUseHttp() {
        assertEquals("http://localhost:8080/test", UrlHelper.toNavigableUrl("localhost:8080/test", DDG));
        assertEquals("http://192.168.1.10:8000", UrlHelper.toNavigableUrl("192.168.1.10:8000", DDG));
    }

    @Test
    public void searchQueriesAreEncoded() {
        assertEquals("https://duckduckgo.com/?q=how%20to%20download%20videos",
                UrlHelper.toNavigableUrl("how to download videos", DDG));
        assertEquals("https://duckduckgo.com/?q=blade%20runner%20trailer",
                UrlHelper.toNavigableUrl("blade runner trailer", DDG));
    }

    @Test
    public void unknownSchemesBecomeSearchesInsteadOfNavigating() {
        assertEquals("https://duckduckgo.com/?q=javascript%3Aalert%281%29",
                UrlHelper.toNavigableUrl("javascript:alert(1)", DDG));
        assertNull(UrlHelper.toNavigableUrl("about:blank", DDG));
    }

    @Test
    public void hostStripsWwwAndKeepsSubdomains() {
        assertEquals("youtube.com", UrlHelper.host("https://www.youtube.com/watch?v=1"));
        assertEquals("m.youtube.com", UrlHelper.host("https://m.youtube.com/watch?v=1"));
        assertEquals("", UrlHelper.host(""));
    }

    @Test
    public void homeUrlsAreRecognised() {
        assertTrue(UrlHelper.isHomeUrl(""));
        assertTrue(UrlHelper.isHomeUrl(null));
        assertTrue(UrlHelper.isHomeUrl("about:blank"));
        assertFalse(UrlHelper.isHomeUrl("https://example.com"));
    }

    @Test
    public void httpCheckRejectsOtherSchemes() {
        assertTrue(UrlHelper.isHttpUrl("https://example.com"));
        assertTrue(UrlHelper.isHttpUrl("http://example.com"));
        assertFalse(UrlHelper.isHttpUrl("ftp://example.com"));
        assertFalse(UrlHelper.isHttpUrl("about:blank"));
        assertFalse(UrlHelper.isHttpUrl(null));
    }
}
