package com.floflorean.snag

import com.floflorean.snag.data.MediaType
import com.floflorean.snag.data.Platform
import com.floflorean.snag.engine.InstagramExtractor
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class InstagramExtractorParserTest {

    private val extractor = InstagramExtractor(OkHttpClient(), cookieProvider = { null })

    @Test
    fun parseInstagramGraphQlJson_handlesCarouselWithVideoAndPhoto() {
        val sample = """
            {
              "data": {
                "xdt_shortcode_media": {
                  "owner": { "username": "natgeo", "full_name": "National Geographic" },
                  "edge_media_to_caption": {
                    "edges": [{ "node": { "text": "Sunset over Rio" } }]
                  },
                  "edge_sidecar_to_children": {
                    "edges": [
                      {
                        "node": {
                          "is_video": true,
                          "video_url": "https://scontent.cdninstagram.com/reel1.mp4",
                          "display_url": "https://scontent.cdninstagram.com/thumb1.jpg",
                          "dimensions": { "width": 1080, "height": 1920 }
                        }
                      },
                      {
                        "node": {
                          "is_video": false,
                          "display_url": "https://scontent.cdninstagram.com/low.jpg",
                          "display_resources": [
                            { "src": "https://scontent.cdninstagram.com/small.jpg", "config_width": 640 },
                            { "src": "https://scontent.cdninstagram.com/full.jpg", "config_width": 1080 }
                          ],
                          "dimensions": { "width": 1080, "height": 1350 }
                        }
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        val post = extractor.parseInstagramGraphQlJson(sample, "C8abc", "https://instagram.com/p/C8abc/")
        assertNotNull(post)
        assertEquals(Platform.INSTAGRAM, post!!.platform)
        assertEquals("natgeo", post.authorHandle)
        assertEquals(2, post.items.size)
        assertEquals(MediaType.VIDEO, post.items[0].type)
        assertEquals("https://scontent.cdninstagram.com/reel1.mp4", post.items[0].url)
        assertEquals(MediaType.PHOTO, post.items[1].type)
        assertEquals("https://scontent.cdninstagram.com/full.jpg", post.items[1].url)
    }

    @Test
    fun parseInstagramV1MediaJson_picksHighestResolutionVideo() {
        val sample = """
            {
              "items": [
                {
                  "user": { "username": "nasa", "full_name": "NASA" },
                  "caption": { "text": "Orbit view" },
                  "video_duration": 15.2,
                  "video_versions": [
                    { "width": 480, "height": 854, "url": "https://cdn.example/480.mp4" },
                    { "width": 1080, "height": 1920, "url": "https://cdn.example/1080.mp4" }
                  ],
                  "image_versions2": {
                    "candidates": [
                      { "width": 720, "height": 1280, "url": "https://cdn.example/cover.jpg" }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val post = extractor.parseInstagramV1MediaJson(sample, "ABC", "https://instagram.com/reel/ABC/")
        assertNotNull(post)
        assertEquals("nasa", post!!.authorHandle)
        assertEquals(1, post.items.size)
        assertEquals(MediaType.VIDEO, post.items[0].type)
        assertEquals("https://cdn.example/1080.mp4", post.items[0].url)
        assertEquals(15_200L, post.items[0].durationMs)
    }

    @Test
    fun parseInstagramEmbedHtml_extractsFallbackVideoUrlAndHandle() {
        val html = """
            <html>
              <body>
                <span class="UsernameText">design_daily</span>
                <script>
                  var data = {"video_url":"https:\/\/scontent.cdninstagram.com\/v.mp4\u0026oe=123","display_url":"https:\/\/scontent.cdninstagram.com\/p.jpg"};
                </script>
              </body>
            </html>
        """.trimIndent()

        val post = extractor.parseInstagramEmbedHtml(html, "XYZ", "https://instagram.com/p/XYZ/")
        assertNotNull(post)
        assertEquals("design_daily", post!!.authorHandle)
        assertEquals(1, post.items.size)
        assertEquals(MediaType.VIDEO, post.items[0].type)
        assertEquals("https://scontent.cdninstagram.com/v.mp4&oe=123", post.items[0].url)
    }
}
