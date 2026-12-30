package com.floflorean.snag.engine

import com.floflorean.snag.data.ExtractedPost
import com.floflorean.snag.data.ExtractionResult
import com.floflorean.snag.data.MediaType
import com.floflorean.snag.data.ParsedMediaLink
import com.floflorean.snag.data.Platform
import com.floflorean.snag.data.RemoteMediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.math.PI
import kotlin.math.roundToLong

/**
 * 3-tier keyless X (Twitter) media extractor:
 * 1. FxTwitter API (api.fxtwitter.com)
 * 2. VxTwitter API (api.vxtwitter.com)
 * 3. Twitter Syndication API (cdn.syndication.twimg.com)
 */
class TwitterExtractor(private val client: OkHttpClient) {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun extract(initialLink: ParsedMediaLink): ExtractionResult = withContext(Dispatchers.IO) {
        val link = if (initialLink.needsRedirect) {
            val resolved = resolveRedirect(initialLink.originalUrl)
            val reparsed = UrlParser.parseUrl(resolved)
            if (reparsed == null || reparsed.platform != Platform.TWITTER || reparsed.tweetId == null) {
                return@withContext ExtractionResult.Failure("Could not resolve X link.")
            }
            reparsed
        } else {
            initialLink
        }

        val tweetId = link.tweetId
            ?: return@withContext ExtractionResult.Failure("No post ID found in this X link.")

        val errors = mutableListOf<String>()

        // Tier 1: FxTwitter
        val fxUrl = "https://api.fxtwitter.com/status/$tweetId"
        fetchText(fxUrl)?.let { body ->
            val parsed = parseFxTwitterJson(body, tweetId, link.originalUrl)
            if (parsed != null && parsed.items.isNotEmpty()) {
                return@withContext ExtractionResult.Success(parsed)
            }
            errors += "FxTwitter returned no downloadable media"
        } ?: run { errors += "FxTwitter request failed" }

        // Tier 2: VxTwitter
        val vxUrl = "https://api.vxtwitter.com/Twitter/status/$tweetId"
        fetchText(vxUrl)?.let { body ->
            val parsed = parseVxTwitterJson(body, tweetId, link.originalUrl)
            if (parsed != null && parsed.items.isNotEmpty()) {
                return@withContext ExtractionResult.Success(parsed)
            }
            errors += "VxTwitter returned no downloadable media"
        } ?: run { errors += "VxTwitter request failed" }

        // Tier 3: Twitter Syndication API
        val token = computeSyndicationToken(tweetId)
        val synUrl = "https://cdn.syndication.twimg.com/tweet-result?id=$tweetId&token=$token"
        fetchText(synUrl)?.let { body ->
            val parsed = parseSyndicationJson(body, tweetId, link.originalUrl)
            if (parsed != null && parsed.items.isNotEmpty()) {
                return@withContext ExtractionResult.Success(parsed)
            }
            errors += "Syndication API returned no downloadable media"
        } ?: run { errors += "Syndication API request failed" }

        ExtractionResult.Failure(
            "No photos or videos found in this X post. (${errors.firstOrNull() ?: "Unknown error"})"
        )
    }

    private fun resolveRedirect(url: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            resp.request.url.toString()
        }
    }.getOrNull()

    private fun fetchText(url: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string()
        }
    }.getOrNull()

    internal fun parseFxTwitterJson(raw: String, tweetId: String, sourceUrl: String): ExtractedPost? {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val tweet = root.obj("tweet") ?: return null
        val author = tweet.obj("author")
        val handle = author?.str("screen_name")
        val name = author?.str("name")
        val caption = tweet.str("text")

        val mediaItems = mutableListOf<RemoteMediaItem>()
        extractFxMediaNode(tweet.obj("media"), tweetId, mediaItems)
        if (mediaItems.isEmpty()) {
            extractFxMediaNode(tweet.obj("quote")?.obj("media"), tweetId, mediaItems)
        }
        if (mediaItems.isEmpty()) return null

        return ExtractedPost(
            platform = Platform.TWITTER,
            postId = tweetId,
            sourceUrl = sourceUrl,
            authorHandle = handle,
            authorName = name,
            caption = caption,
            items = mediaItems,
            extractorName = "FxTwitter"
        )
    }

    private fun extractFxMediaNode(
        media: JsonObject?,
        tweetId: String,
        out: MutableList<RemoteMediaItem>
    ) {
        if (media == null) return
        val allArray = media.arr("all")
        if (allArray != null && allArray.isNotEmpty()) {
            allArray.forEachIndexed { idx, el ->
                val obj = el as? JsonObject ?: return@forEachIndexed
                parseFxMediaItem(obj, "${tweetId}_${idx + 1}")?.let(out::add)
            }
            if (out.isNotEmpty()) return
        }

        val photos = media.arr("photos").orEmpty()
        photos.forEachIndexed { idx, el ->
            val obj = el as? JsonObject ?: return@forEachIndexed
            val url = obj.str("url") ?: return@forEachIndexed
            val upgraded = upgradeTwitterPhotoUrl(url)
            val ext = guessImageExtension(upgraded)
            out += RemoteMediaItem(
                id = "${tweetId}_p_${idx + 1}",
                url = upgraded,
                type = MediaType.PHOTO,
                extension = ext,
                mimeType = if (ext == "png") "image/png" else "image/jpeg",
                thumbnailUrl = url,
                width = obj.int("width"),
                height = obj.int("height")
            )
        }

        val videos = media.arr("videos").orEmpty()
        videos.forEachIndexed { idx, el ->
            val obj = el as? JsonObject ?: return@forEachIndexed
            val typeStr = obj.str("type").orEmpty().lowercase()
            val bestMp4 = pickBestVariantUrl(obj.arr("variants")) ?: obj.str("url") ?: return@forEachIndexed
            val isGif = typeStr == "gif" || typeStr == "animated_gif" || isTweetGifUrl(bestMp4) || isTweetGifUrl(obj.str("url"))
            val mediaType = if (isGif) MediaType.GIF else MediaType.VIDEO
            val durationMs = obj.double("duration")?.let { (it * 1000.0).roundToLong() }
            out += RemoteMediaItem(
                id = "${tweetId}_v_${idx + 1}",
                url = bestMp4,
                type = mediaType,
                extension = "mp4",
                mimeType = "video/mp4",
                thumbnailUrl = obj.str("thumbnail_url"),
                width = obj.int("width"),
                height = obj.int("height"),
                durationMs = durationMs
            )
        }
    }

    private fun parseFxMediaItem(obj: JsonObject, id: String): RemoteMediaItem? {
        val kind = obj.str("type").orEmpty().lowercase()
        return if (kind == "photo" || kind == "image") {
            val url = obj.str("url") ?: return null
            val upgraded = upgradeTwitterPhotoUrl(url)
            val ext = guessImageExtension(upgraded)
            RemoteMediaItem(
                id = id,
                url = upgraded,
                type = MediaType.PHOTO,
                extension = ext,
                mimeType = if (ext == "png") "image/png" else "image/jpeg",
                thumbnailUrl = url,
                width = obj.int("width"),
                height = obj.int("height")
            )
        } else if (kind == "video" || kind == "gif" || kind == "animated_gif" || obj.arr("variants") != null) {
            val bestMp4 = pickBestVariantUrl(obj.arr("variants")) ?: obj.str("url") ?: return null
            val isGif = kind == "gif" || kind == "animated_gif" || isTweetGifUrl(bestMp4) || isTweetGifUrl(obj.str("url"))
            val mediaType = if (isGif) MediaType.GIF else MediaType.VIDEO
            val durationMs = obj.double("duration")?.let { (it * 1000.0).roundToLong() }
            RemoteMediaItem(
                id = id,
                url = bestMp4,
                type = mediaType,
                extension = "mp4",
                mimeType = "video/mp4",
                thumbnailUrl = obj.str("thumbnail_url"),
                width = obj.int("width"),
                height = obj.int("height"),
                durationMs = durationMs
            )
        } else {
            null
        }
    }

    internal fun parseVxTwitterJson(raw: String, tweetId: String, sourceUrl: String): ExtractedPost? {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val handle = root.str("user_screen_name")
        val name = root.str("user_name")
        val caption = root.str("text")

        val items = mutableListOf<RemoteMediaItem>()
        val extended = root.arr("media_extended").orEmpty()
        extended.forEachIndexed { idx, el ->
            val obj = el as? JsonObject ?: return@forEachIndexed
            val url = obj.str("url") ?: return@forEachIndexed
            val typeStr = obj.str("type").orEmpty().lowercase()
            val size = obj.obj("size")
            val width = size?.int("width")
            val height = size?.int("height")
            val durationMs = obj.long("duration_millis")

            when (typeStr) {
                "image", "photo" -> {
                    val upgraded = upgradeTwitterPhotoUrl(url)
                    val ext = guessImageExtension(upgraded)
                    items += RemoteMediaItem(
                        id = "${tweetId}_vx_${idx + 1}",
                        url = upgraded,
                        type = MediaType.PHOTO,
                        extension = ext,
                        mimeType = if (ext == "png") "image/png" else "image/jpeg",
                        thumbnailUrl = obj.str("thumbnail_url") ?: url,
                        width = width,
                        height = height
                    )
                }
                "gif" -> {
                    items += RemoteMediaItem(
                        id = "${tweetId}_vx_${idx + 1}",
                        url = url,
                        type = MediaType.GIF,
                        extension = "mp4",
                        mimeType = "video/mp4",
                        thumbnailUrl = obj.str("thumbnail_url"),
                        width = width,
                        height = height,
                        durationMs = durationMs
                    )
                }
                "video", "animated_gif" -> {
                    val isGif = typeStr == "animated_gif" || isTweetGifUrl(url)
                    items += RemoteMediaItem(
                        id = "${tweetId}_vx_${idx + 1}",
                        url = url,
                        type = if (isGif) MediaType.GIF else MediaType.VIDEO,
                        extension = "mp4",
                        mimeType = "video/mp4",
                        thumbnailUrl = obj.str("thumbnail_url"),
                        width = width,
                        height = height,
                        durationMs = durationMs
                    )
                }
            }
        }

        if (items.isEmpty()) {
            val urls = root.arr("mediaURLs").orEmpty()
            urls.forEachIndexed { idx, el ->
                val url = (el as? JsonPrimitive)?.contentOrNull ?: return@forEachIndexed
                val isGif = isTweetGifUrl(url)
                val isVideo = isGif || url.contains(".mp4", ignoreCase = true) || url.contains("video.twimg.com", ignoreCase = true)
                val finalUrl = if (isVideo) url else upgradeTwitterPhotoUrl(url)
                val ext = if (isVideo) "mp4" else guessImageExtension(finalUrl)
                items += RemoteMediaItem(
                    id = "${tweetId}_vxu_${idx + 1}",
                    url = finalUrl,
                    type = when {
                        isGif -> MediaType.GIF
                        isVideo -> MediaType.VIDEO
                        else -> MediaType.PHOTO
                    },
                    extension = ext,
                    mimeType = when (ext) {
                        "mp4" -> "video/mp4"
                        "png" -> "image/png"
                        else -> "image/jpeg"
                    }
                )
            }
        }

        if (items.isEmpty()) return null
        return ExtractedPost(
            platform = Platform.TWITTER,
            postId = tweetId,
            sourceUrl = sourceUrl,
            authorHandle = handle,
            authorName = name,
            caption = caption,
            items = items,
            extractorName = "VxTwitter"
        )
    }

    internal fun parseSyndicationJson(raw: String, tweetId: String, sourceUrl: String): ExtractedPost? {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val user = root.obj("user")
        val handle = user?.str("screen_name")
        val name = user?.str("name")
        val caption = root.str("text")

        val details = root.arr("mediaDetails").orEmpty()
        val items = mutableListOf<RemoteMediaItem>()
        details.forEachIndexed { idx, el ->
            val obj = el as? JsonObject ?: return@forEachIndexed
            val typeStr = obj.str("type").orEmpty().lowercase()
            val origInfo = obj.obj("original_info")
            val width = origInfo?.int("width")
            val height = origInfo?.int("height")
            val thumb = obj.str("media_url_https")

            if (typeStr == "video" || typeStr == "animated_gif" || typeStr == "gif") {
                val videoInfo = obj.obj("video_info")
                val bestUrl = pickBestVariantUrl(videoInfo?.arr("variants")) ?: return@forEachIndexed
                val isGif = typeStr == "animated_gif" || typeStr == "gif" || isTweetGifUrl(bestUrl)
                val durationMs = videoInfo?.long("duration_millis")
                items += RemoteMediaItem(
                    id = "${tweetId}_syn_${idx + 1}",
                    url = bestUrl,
                    type = if (isGif) MediaType.GIF else MediaType.VIDEO,
                    extension = "mp4",
                    mimeType = "video/mp4",
                    thumbnailUrl = thumb,
                    width = width,
                    height = height,
                    durationMs = durationMs
                )
            } else if (thumb != null) {
                val upgraded = upgradeTwitterPhotoUrl(thumb)
                val ext = guessImageExtension(upgraded)
                items += RemoteMediaItem(
                    id = "${tweetId}_syn_${idx + 1}",
                    url = upgraded,
                    type = MediaType.PHOTO,
                    extension = ext,
                    mimeType = if (ext == "png") "image/png" else "image/jpeg",
                    thumbnailUrl = thumb,
                    width = width,
                    height = height
                )
            }
        }

        if (items.isEmpty()) return null
        return ExtractedPost(
            platform = Platform.TWITTER,
            postId = tweetId,
            sourceUrl = sourceUrl,
            authorHandle = handle,
            authorName = name,
            caption = caption,
            items = items,
            extractorName = "Syndication"
        )
    }

    private fun pickBestVariantUrl(variants: JsonArray?): String? {
        if (variants == null || variants.isEmpty()) return null
        return variants
            .mapNotNull { it as? JsonObject }
            .filter { obj ->
                val ct = obj.str("content_type").orEmpty()
                val u = obj.str("url").orEmpty()
                ct.equals("video/mp4", ignoreCase = true) || u.contains(".mp4", ignoreCase = true)
            }
            .maxByOrNull { it.long("bitrate") ?: 0L }
            ?.str("url")
    }

    private fun upgradeTwitterPhotoUrl(url: String): String {
        if (!url.contains("pbs.twimg.com/media/", ignoreCase = true)) return url
        return if (url.contains("name=")) {
            url.replace(Regex("""name=[A-Za-z0-9_]+"""), "name=orig")
        } else {
            val sep = if (url.contains("?")) "&" else "?"
            "$url${sep}name=orig"
        }
    }

    private fun guessImageExtension(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains("format=png") || lower.substringBefore('?').endsWith(".png") -> "png"
            else -> "jpg"
        }
    }

    private fun isTweetGifUrl(url: String?): Boolean =
        url?.contains("/tweet_video/", ignoreCase = true) == true

    private fun computeSyndicationToken(tweetId: String): String {
        val num = tweetId.toDoubleOrNull() ?: return "0"
        val raw = ((num / 1e15) * PI).toString()
        return raw.replace(".", "").replace("0", "").take(12).ifBlank { "1" }
    }

    companion object {
        private const val USER_AGENT = "SnagAndroid/1.0 (+https://github.com/Floflorean/snag)"
    }
}

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
private fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
