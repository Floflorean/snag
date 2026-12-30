package com.floflorean.snag

import com.floflorean.snag.data.Platform
import com.floflorean.snag.engine.UrlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlParserTest {

    @Test
    fun extractFirstUrl_stripsSurroundingTextAndPunctuation() {
        val shared = "Check this out! https://x.com/nasa/status/1876543210987654321?s=20, amazing!"
        assertEquals(
            "https://x.com/nasa/status/1876543210987654321?s=20",
            UrlParser.extractFirstUrl(shared)
        )
    }

    @Test
    fun parseUrl_twitterVariants() {
        val xLink = UrlParser.parseUrl("https://x.com/jack/status/20?s=46")
        assertNotNull(xLink)
        assertEquals(Platform.TWITTER, xLink!!.platform)
        assertEquals("20", xLink.tweetId)
        assertEquals("jack", xLink.authorHint)
        assertFalse(xLink.needsRedirect)

        val mobileTwitter = UrlParser.parseUrl("https://mobile.twitter.com/i/status/1234567890123456")
        assertNotNull(mobileTwitter)
        assertEquals(Platform.TWITTER, mobileTwitter!!.platform)
        assertEquals("1234567890123456", mobileTwitter.tweetId)
        assertNull(mobileTwitter.authorHint)

        val fxLink = UrlParser.parseUrl("https://fxtwitter.com/nasa/status/999999999")
        assertNotNull(fxLink)
        assertEquals("999999999", fxLink!!.tweetId)

        val tcoLink = UrlParser.parseUrl("https://t.co/AbCdEf123")
        assertNotNull(tcoLink)
        assertEquals(Platform.TWITTER, tcoLink!!.platform)
        assertTrue(tcoLink.needsRedirect)
    }

    @Test
    fun parseUrl_instagramVariants() {
        val reel = UrlParser.parseUrl("https://www.instagram.com/reel/C8xYz12_Abc/?igsh=foo")
        assertNotNull(reel)
        assertEquals(Platform.INSTAGRAM, reel!!.platform)
        assertEquals("C8xYz12_Abc", reel.shortcode)
        assertFalse(reel.isStory)

        val post = UrlParser.parseUrl("https://instagram.com/p/B1234567890/")
        assertNotNull(post)
        assertEquals("B1234567890", post!!.shortcode)

        val story = UrlParser.parseUrl("https://www.instagram.com/stories/natgeo/3456789012345678901/")
        assertNotNull(story)
        assertTrue(story!!.isStory)
        assertEquals("natgeo", story.authorHint)
        assertEquals("3456789012345678901", story.storyId)

        val share = UrlParser.parseUrl("https://www.instagram.com/share/reel/BAcDeFg123/")
        assertNotNull(share)
        assertEquals(Platform.INSTAGRAM, share!!.platform)
        assertTrue(share.needsRedirect)
    }

    @Test
    fun parseUrl_rejectsUnsupportedUrls() {
        assertNull(UrlParser.parseUrl("https://example.com/hello"))
        assertNull(UrlParser.parseUrl("https://x.com/explore"))
        assertNull(UrlParser.parseUrl("not a url"))
    }

    @Test
    fun shortcodeToMediaId_matchesKnownInstagramValue() {
        assertEquals("1", UrlParser.shortcodeToMediaId("B"))
        assertEquals("3267718609", UrlParser.shortcodeToMediaId("DCxW3R"))
        assertEquals("3400608309281818332", UrlParser.shortcodeToMediaId("C8xYz12_Abc"))
    }

    @Test
    fun formatters_produceCleanReadableOutput() {
        assertEquals("0 B", UrlParser.formatBytes(0))
        assertEquals("512 B", UrlParser.formatBytes(512))
        assertEquals("2.0 KB", UrlParser.formatBytes(2048))
        assertEquals("4.5 MB", UrlParser.formatBytes((4.5 * 1024 * 1024).toLong()))
        assertEquals("0:42", UrlParser.formatDuration(42_000L))
        assertEquals("1:05:09", UrlParser.formatDuration(3_909_000L))
    }
}
