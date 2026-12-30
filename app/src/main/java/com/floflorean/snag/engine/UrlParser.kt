package com.floflorean.snag.engine

import com.floflorean.snag.data.ParsedMediaLink
import com.floflorean.snag.data.Platform
import java.math.BigInteger
import java.net.URI
import java.util.Locale

/**
 * Pure Kotlin URL extractor and parser for X (Twitter) and Instagram links.
 */
object UrlParser {

    private const val INSTAGRAM_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    private val URL_REGEX = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)

    private val TWITTER_HOSTS = setOf(
        "x.com",
        "www.x.com",
        "mobile.x.com",
        "twitter.com",
        "www.twitter.com",
        "mobile.twitter.com",
        "fxtwitter.com",
        "www.fxtwitter.com",
        "vxtwitter.com",
        "www.vxtwitter.com",
        "fixupx.com",
        "fixvx.com",
        "nitter.net"
    )

    private val INSTAGRAM_HOSTS = setOf(
        "instagram.com",
        "www.instagram.com",
        "m.instagram.com",
        "ddinstagram.com",
        "vxinstagram.com",
        "kkinstagram.com",
        "instagr.am",
        "www.instagr.am"
    )

    private val TWITTER_STATUS_REGEX = Regex("""/(?:[^/]+/)?status(?:es)?/(\d+)""")
    private val TWITTER_AUTHOR_REGEX = Regex("""^/([A-Za-z0-9_]{1,30})/status(?:es)?/\d+""")
    private val INSTAGRAM_POST_REGEX = Regex("""^/(?:[^/]+/)?(p|reel|reels|tv)/([A-Za-z0-9_-]+)""")
    private val INSTAGRAM_STORY_REGEX = Regex("""^/stories/([^/]+)/(\d+)""")
    private val INSTAGRAM_SHARE_REGEX = Regex("""^/share/(?:p|reel|reels|s|tv)?/?[A-Za-z0-9_-]+""")

    fun extractFirstUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        val match = URL_REGEX.find(rawText) ?: return null
        return match.value.trimEnd('.', ',', ';', ':', '!', '?', ')', '"', '\'', ']', '}')
    }

    fun parseUrl(rawUrl: String?): ParsedMediaLink? {
        val cleaned = extractFirstUrl(rawUrl) ?: rawUrl?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: return null
        val uri = runCatching { URI(cleaned) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val path = uri.path.orEmpty()

        // X / Twitter short link (t.co)
        if (host == "t.co" || host == "www.t.co") {
            return if (path.length > 1) {
                ParsedMediaLink(
                    originalUrl = cleaned,
                    platform = Platform.TWITTER,
                    needsRedirect = true
                )
            } else {
                null
            }
        }

        // X / Twitter status link
        if (host in TWITTER_HOSTS) {
            val statusMatch = TWITTER_STATUS_REGEX.find(path) ?: return null
            val tweetId = statusMatch.groupValues[1]
            val author = TWITTER_AUTHOR_REGEX.find(path)?.groupValues?.get(1)
                ?.takeUnless { it.equals("i", ignoreCase = true) || it.equals("web", ignoreCase = true) }
            return ParsedMediaLink(
                originalUrl = cleaned,
                platform = Platform.TWITTER,
                tweetId = tweetId,
                authorHint = author
            )
        }

        // Instagram links
        if (host in INSTAGRAM_HOSTS) {
            // Shortened instagr.am or /share/ URLs require redirect resolution
            if (host == "instagr.am" || host == "www.instagr.am") {
                val postMatch = INSTAGRAM_POST_REGEX.find(path)
                if (postMatch != null) {
                    return ParsedMediaLink(
                        originalUrl = cleaned,
                        platform = Platform.INSTAGRAM,
                        shortcode = postMatch.groupValues[2]
                    )
                }
                return if (path.length > 1) {
                    ParsedMediaLink(
                        originalUrl = cleaned,
                        platform = Platform.INSTAGRAM,
                        needsRedirect = true
                    )
                } else {
                    null
                }
            }

            if (INSTAGRAM_SHARE_REGEX.containsMatchIn(path)) {
                return ParsedMediaLink(
                    originalUrl = cleaned,
                    platform = Platform.INSTAGRAM,
                    needsRedirect = true
                )
            }

            val storyMatch = INSTAGRAM_STORY_REGEX.find(path)
            if (storyMatch != null) {
                return ParsedMediaLink(
                    originalUrl = cleaned,
                    platform = Platform.INSTAGRAM,
                    storyId = storyMatch.groupValues[2],
                    authorHint = storyMatch.groupValues[1],
                    isStory = true
                )
            }

            val postMatch = INSTAGRAM_POST_REGEX.find(path)
            if (postMatch != null) {
                return ParsedMediaLink(
                    originalUrl = cleaned,
                    platform = Platform.INSTAGRAM,
                    shortcode = postMatch.groupValues[2]
                )
            }
        }

        return null
    }

    /**
     * Converts an Instagram URL shortcode (base64url alphabet) to its decimal numeric media ID.
     */
    fun shortcodeToMediaId(shortcode: String): String {
        val base = BigInteger.valueOf(64L)
        var result = BigInteger.ZERO
        for (ch in shortcode.trim()) {
            val idx = INSTAGRAM_ALPHABET.indexOf(ch)
            if (idx < 0) continue
            result = result.multiply(base).add(BigInteger.valueOf(idx.toLong()))
        }
        return result.toString()
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        var value = bytes.toDouble()
        var idx = 0
        while (value >= 1024.0 && idx < units.lastIndex) {
            value /= 1024.0
            idx++
        }
        return if (idx == 0) {
            "$bytes B"
        } else {
            String.format(Locale.US, "%.1f %s", value, units[idx])
        }
    }

    fun formatDuration(durationMs: Long): String {
        val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%d:%02d", mins, secs)
        }
    }

    fun sanitizeFileStem(raw: String, fallback: String): String {
        val cleaned = raw
            .replace(Regex("""[^A-Za-z0-9._-]+"""), "_")
            .trim('_', '.', '-')
            .take(48)
        return cleaned.ifBlank { fallback }
    }
}
