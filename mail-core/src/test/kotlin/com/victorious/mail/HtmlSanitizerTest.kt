package com.victorious.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins [HtmlSanitizer]: link protocols, enforced rel/target, stripped attributes, and the remote-image placeholder. */
class HtmlSanitizerTest {
    @Test fun linksKeepOnlyHttpHttpsAndMailtoAndAlwaysGetRelAndTarget() {
        val html = HtmlSanitizer.sanitize("""<a href="https://a.example">a</a><a href="mailto:x@y.example">m</a><a href="javascript:alert(1)">j</a><a href="data:text/html,x">d</a><a href="ftp://f.example">f</a>""").html
        assertTrue(html.contains("https://a.example")); assertTrue(html.contains("mailto:x@y.example"))
        assertFalse(html.contains("javascript:")); assertFalse(html.contains("data:text")); assertFalse(html.contains("ftp:"))
        assertTrue(html.contains("rel=\"noopener noreferrer nofollow\"")); assertTrue(html.contains("target=\"_blank\""))
    }

    @Test fun styleClassIdAndEventAttributesAreRemoved() {
        val html = HtmlSanitizer.sanitize("""<p style="color:red" class="c" id="i" onmouseover="x()">t</p>""").html
        assertFalse(html.contains("style")); assertFalse(html.contains("class")); assertFalse(html.contains(" id=")); assertFalse(html.contains("onmouseover"))
        assertTrue(html.contains("t"))
    }

    @Test fun activeContainersAreDroppedWithTheirContent() {
        val html = HtmlSanitizer.sanitize("""<p>keep</p><script>alert(1)</script><object data="x"></object><embed src="x"><iframe src="x"></iframe><form><input></form>""").html
        assertTrue(html.contains("keep"))
        for (t in listOf("script", "object", "embed", "iframe", "<form", "<input")) assertFalse(t, html.contains(t, true))
        assertFalse(html.contains("alert"))
    }

    @Test fun blockedRemoteImageShowsAltInPlaceholderAndIsCounted() {
        val r = HtmlSanitizer.sanitize("""<img src="https://t.example/a.gif" alt="logo"><img src="https://t.example/b.gif">""")
        assertEquals(2, r.blockedRemoteImages)
        assertTrue(r.html.contains("[remote image blocked: logo]")); assertTrue(r.html.contains("[remote image blocked]"))
        assertFalse(r.html.contains("t.example"))
    }

    @Test fun inlineCidImagesAreKeptAndNotCounted() {
        val r = HtmlSanitizer.sanitize("""<img src="CID:logo@x" alt="l">""")
        assertEquals(0, r.blockedRemoteImages); assertTrue(r.html.contains("<img")); assertTrue(r.html.contains("logo@x"))
    }

    @Test fun allowingRemoteImagesKeepsOnlyHttpsAndCountsTheBlockedPlainHttpOne() {
        val r = HtmlSanitizer.sanitize("""<img src="https://ok.example/a.gif"><img src="http://plain.example/b.gif">""", allowRemoteImages = true)
        assertTrue(r.html.contains("https://ok.example/a.gif")); assertFalse(r.html.contains("plain.example"))
        assertEquals(1, r.blockedRemoteImages)
    }

    @Test fun javascriptAndDataImageSourcesNeverSurvive() {
        val r = HtmlSanitizer.sanitize("""<img src="javascript:alert(1)"><img src="data:image/png;base64,AAAA">""", allowRemoteImages = true)
        assertFalse(r.html.contains("javascript:")); assertFalse(r.html.contains("data:image"))
    }
}
