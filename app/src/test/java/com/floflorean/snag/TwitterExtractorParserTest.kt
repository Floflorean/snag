package com.floflorean.snag

import com.floflorean.snag.data.MediaType
import com.floflorean.snag.data.Platform
import com.floflorean.snag.engine.TwitterExtractor
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TwitterExtractorParserTest {

    private val extractor = TwitterExtractor(OkHttpClient())

    @Test
    fun parseFxTwitterJson_prefersHighestBitrateMp4AndUpgradesPhotos() {
        val sample = """
            {
              "code": 200,
              "tweet": {
                "text": "Launch replay",
                "author": { "screen_name": "nasa", "name": "NASA" },
                "media": {
                  "photos": [
                    { "url": "https://pbs.twimg.com/media/ABC123.jpg?name=medium", "width": 1200, "height": 800 }
                  ],
                  "videos": [
                    {
                      "type": "video",
                      "url": "https://video.twimg.com/ext/low.mp4",
                      "thumbnail_url": "https://pbs.twimg.com/thumb.jpg",
                      "width": 1280,
                      "height": 720,
                      "duration": 12.5,
                      "variants": [
                        { "content_type": "application/x-mpegURL", "url": "https://video.twimg.com/master.m3u8" },
                        { "content_type": "video/mp4", "bitrate": 832000, "url": "https://video.twimg.com/ext/med.mp4" },
                        { "content_type": "video/mp4", "bitrate": 2176000, "url": "https://video.twimg.com/ext/high.mp4" }
                      ]
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val post = extractor.parseFxTwitterJson(sample, "12345", "https://x.com/nasa/status/12345")
        assertNotNull(post)
        assertEquals(Platform.TWITTER, post!!.platform)
        assertEquals("nasa", post.authorHandle)
        assertEquals(2, post.items.size)
        assertEquals(MediaType.PHOTO, post.items[0].type)
        assertTrue(post.items[0].url.contains("name=orig"))
        assertEquals(MediaType.VIDEO, post.items[1].type)
        assertEquals("https://video.twimg.com/ext/high.mp4", post.items[1].url)
        assertEquals(12_500L, post.items[1].durationMs)
    }

    @Test
    fun parseVxTwitterJson_extractsGifAndPhoto() {
        val sample = """
            {
              "user_screen_name": "cats",
              "user_name": "Cats",
              "text": "meow",
              "media_extended": [
                {
                  "type": "gif",
                  "url": "https://video.twimg.com/tweet_video/abc.mp4",
                  "thumbnail_url": "https://pbs.twimg.com/thumb.jpg",
                  "size": { "width": 480, "height": 480 }
                }
              ]
            }
        """.trimIndent()

        val post = extractor.parseVxTwitterJson(sample, "987", "https://twitter.com/cats/status/987")
        assertNotNull(post)
        assertEquals("cats", post!!.authorHandle)
        assertEquals(1, post.items.size)
        assertEquals(MediaType.GIF, post.items[0].type)
        assertEquals(480, post.items[0].width)
    }

    @Test
    fun parseSyndicationJson_picksBestVideoVariant() {
        val sample = """
            {
              "text": "clip",
              "user": { "screen_name": "esa", "name": "ESA" },
              "mediaDetails": [
                {
                  "type": "video",
                  "media_url_https": "https://pbs.twimg.com/thumb.jpg",
                  "original_info": { "width": 1920, "height": 1080 },
                  "video_info": {
                    "duration_millis": 8000,
                    "variants": [
                      { "content_type": "video/mp4", "bitrate": 256000, "url": "https://video.twimg.com/lo.mp4" },
                      { "content_type": "video/mp4", "bitrate": 5000000, "url": "https://video.twimg.com/hi.mp4" }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val post = extractor.parseSyndicationJson(sample, "555", "https://x.com/esa/status/555")
        assertNotNull(post)
        assertEquals("https://video.twimg.com/hi.mp4", post!!.items[0].url)
        assertEquals(8_000L, post.items[0].durationMs)
    }

    @Test
    fun parseFxTwitterJson_detectsTweetVideoUrlAsGifEvenIfTypeSaysVideo() {
        val sample = """
            {
              "code": 200,
              "tweet": {
                "text": "gif test",
                "author": { "screen_name": "catgifs", "name": "Cat GIFs" },
                "media": {
                  "videos": [
                    {
                      "type": "video",
                      "url": "https://video.twimg.com/tweet_video/Fxyz123.mp4",
                      "thumbnail_url": "https://pbs.twimg.com/tweet_video_thumb/Fxyz123.jpg",
                      "width": 498,
                      "height": 280
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val post = extractor.parseFxTwitterJson(sample, "777", "https://x.com/catgifs/status/777")
        assertNotNull(post)
        assertEquals(1, post!!.items.size)
        assertEquals(MediaType.GIF, post.items[0].type)
    }
}
