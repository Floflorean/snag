package com.floflorean.snag.engine

import android.webkit.CookieManager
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.math.roundToLong

/**
 * 4-tier Instagram media extractor:
 * 1. Authenticated Mobile v1 API (when optional WebView sessionid cookie exists; supports Stories & private posts)
 * 2. Keyless GraphQL persisted query (rotates known doc_ids)
 * 3. Keyless /embed/captioned/ HTML parser
 * 4. Direct page HTML / OpenGraph fallback
 */
class InstagramExtractor(
    private val client: OkHttpClient,
    private val cookieProvider: () -> String? = { defaultCookieProvider() }
) {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun extract(initialLink: ParsedMediaLink): ExtractionResult = withContext(Dispatchers.IO) {
        val cookie = runCatching { cookieProvider() }.getOrNull()?.takeIf { it.isNotBlank() }
        val hasSession = cookie?.contains("sessionid=") == true

        val link = if (initialLink.needsRedirect) {
            val resolved = resolveRedirect(initialLink.originalUrl, cookie)
            val reparsed = UrlParser.parseUrl(resolved)
            if (reparsed == null || reparsed.platform != Platform.INSTAGRAM ||
                (reparsed.shortcode == null && reparsed.storyId == null)
            ) {
                return@withContext ExtractionResult.Failure("Could not resolve Instagram share link.")
            }
            reparsed
        } else {
            initialLink
        }

        if (link.isStory && !hasSession) {
            return@withContext ExtractionResult.LoginRequired(
                platform = Platform.INSTAGRAM,
                message = "Instagram requires signing in to download Stories."
            )
        }

        val mediaId = link.storyId ?: link.shortcode?.let(UrlParser::shortcodeToMediaId)
        val shortcode = link.shortcode
        var sawLoginWall = false

        // Tier 1: Authenticated v1 media info API (handles Stories, Reels, carousels, private accounts)
        if (hasSession && mediaId != null && cookie != null) {
            val apiUrl = "https://i.instagram.com/api/v1/media/$mediaId/info/"
            val (code, body) = executeGet(
                url = apiUrl,
                headers = mapOf(
                    "User-Agent" to IG_MOBILE_UA,
                    "x-ig-app-id" to IG_APP_ID,
                    "Cookie" to cookie,
                    "Accept" to "*/*"
                )
            )
            if (code in 200..299 && body != null) {
                val parsed = parseInstagramV1MediaJson(body, shortcode ?: mediaId, link.originalUrl)
                if (parsed != null && parsed.items.isNotEmpty()) {
                    return@withContext ExtractionResult.Success(parsed)
                }
            } else if (code == 401 || code == 403 || body?.contains("login_required", ignoreCase = true) == true) {
                sawLoginWall = true
            }
        }

        if (shortcode == null) {
            return@withContext if (sawLoginWall || link.isStory) {
                ExtractionResult.LoginRequired(
                    platform = Platform.INSTAGRAM,
                    message = "Your Instagram session expired. Sign in again to download Stories."
                )
            } else {
                ExtractionResult.Failure("Could not extract media ID from this Instagram link.")
            }
        }

        // Tier 2: GraphQL persisted query with known doc_ids
        for (docId in GRAPHQL_DOC_IDS) {
            val (code, body) = executeGraphQl(shortcode, docId, cookie)
            if (code in 200..299 && body != null) {
                if (body.contains("login_required", ignoreCase = true)) {
                    sawLoginWall = true
                }
                val parsed = parseInstagramGraphQlJson(body, shortcode, link.originalUrl)
                if (parsed != null && parsed.items.isNotEmpty()) {
                    return@withContext ExtractionResult.Success(parsed)
                }
            } else if (code == 401 || code == 403) {
                sawLoginWall = true
            }
        }

        // Tier 3: /embed/captioned/ HTML page
        val embedUrl = "https://www.instagram.com/p/$shortcode/embed/captioned/"
        val (_, embedHtml) = executeGet(
            url = embedUrl,
            headers = buildMap {
                put("User-Agent", CHROME_UA)
                put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                put("Accept-Language", "en-US,en;q=0.9")
                if (cookie != null) put("Cookie", cookie)
            }
        )
        if (embedHtml != null) {
            if (isLoginWallHtml(embedHtml)) sawLoginWall = true
            val parsed = parseInstagramEmbedHtml(embedHtml, shortcode, link.originalUrl)
            if (parsed != null && parsed.items.isNotEmpty()) {
                return@withContext ExtractionResult.Success(parsed)
            }
        }

        // Tier 4: Direct post HTML / OpenGraph fallback
        val directUrl = "https://www.instagram.com/p/$shortcode/"
        val (_, pageHtml) = executeGet(
            url = directUrl,
            headers = buildMap {
                put("User-Agent", CHROME_UA)
                put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                put("Accept-Language", "en-US,en;q=0.9")
                if (cookie != null) put("Cookie", cookie)
            }
        )
        if (pageHtml != null) {
            if (isLoginWallHtml(pageHtml)) sawLoginWall = true
            val parsed = parseInstagramEmbedHtml(pageHtml, shortcode, link.originalUrl, extractorName = "Instagram Web")
            if (parsed != null && parsed.items.isNotEmpty()) {
                return@withContext ExtractionResult.Success(parsed)
            }
        }

        if (sawLoginWall || !hasSession) {
            ExtractionResult.LoginRequired(
                platform = Platform.INSTAGRAM,
                message = "Instagram blocked anonymous access for this post. Sign in once to fetch it."
            )
        } else {
            ExtractionResult.Failure("No downloadable media found in this Instagram post.")
        }
    }

    private fun resolveRedirect(url: String, cookie: String?): String? = runCatching {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", CHROME_UA)
            .header("Accept", "text/html,application/xhtml+xml")
            .get()
        if (cookie != null) builder.header("Cookie", cookie)
        client.newCall(builder.build()).execute().use { resp ->
            resp.request.url.toString()
        }
    }.getOrNull()

    private fun executeGet(url: String, headers: Map<String, String>): Pair<Int, String?> = runCatching {
        val builder = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> builder.header(k, v) }
        client.newCall(builder.build()).execute().use { resp ->
            resp.code to resp.body?.string()
        }
    }.getOrElse { -1 to null }

    private fun executeGraphQl(shortcode: String, docId: String, cookie: String?): Pair<Int, String?> = runCatching {
        val body = FormBody.Builder()
            .add("variables", """{"shortcode":"$shortcode"}""")
            .add("doc_id", docId)
            .build()
        val builder = Request.Builder()
            .url("https://www.instagram.com/graphql/query")
            .post(body)
            .header("User-Agent", CHROME_UA)
            .header("x-ig-app-id", IG_APP_ID)
            .header("x-fb-lsd", "AVqbxe3J_YA")
            .header("Sec-Fetch-Site", "same-origin")
            .header("Accept", "*/*")
            .header("Origin", "https://www.instagram.com")
            .header("Referer", "https://www.instagram.com/p/$shortcode/")
        if (cookie != null) builder.header("Cookie", cookie)
        client.newCall(builder.build()).execute().use { resp ->
            resp.code to resp.body?.string()
        }
    }.getOrElse { -1 to null }

    internal fun parseInstagramV1MediaJson(
        raw: String,
        postId: String,
        sourceUrl: String
    ): ExtractedPost? {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val item = root.arr("items")?.firstOrNull() as? JsonObject ?: return null
        val user = item.obj("user")
        val handle = user?.str("username")
        val name = user?.str("full_name")
        val caption = item.obj("caption")?.str("text")

        val results = mutableListOf<RemoteMediaItem>()
        val carousel = item.arr("carousel_media")
        if (carousel != null && carousel.isNotEmpty()) {
            carousel.forEachIndexed { idx, el ->
                val child = el as? JsonObject ?: return@forEachIndexed
                extractV1MediaNode(child, "${postId}_c_${idx + 1}")?.let(results::add)
            }
        } else {
            extractV1MediaNode(item, "${postId}_1")?.let(results::add)
        }

        if (results.isEmpty()) return null
        return ExtractedPost(
            platform = Platform.INSTAGRAM,
            postId = postId,
            sourceUrl = sourceUrl,
            authorHandle = handle,
            authorName = name,
            caption = caption,
            items = results,
            extractorName = "Instagram API"
        )
    }

    private fun extractV1MediaNode(node: JsonObject, id: String): RemoteMediaItem? {
        val videoVersions = node.arr("video_versions")
            ?.mapNotNull { it as? JsonObject }
            ?.filter { !it.str("url").isNullOrBlank() }
        val thumb = node.obj("image_versions2")?.arr("candidates")
            ?.mapNotNull { it as? JsonObject }
            ?.maxByOrNull { it.int("width") ?: 0 }
            ?.str("url")

        if (!videoVersions.isNullOrEmpty()) {
            val best = videoVersions.maxByOrNull { (it.int("width") ?: 0) * (it.int("height") ?: 0) }!!
            val durationMs = node.double("video_duration")?.let { (it * 1000.0).roundToLong() }
            return RemoteMediaItem(
                id = id,
                url = best.str("url")!!,
                type = MediaType.VIDEO,
                extension = "mp4",
                mimeType = "video/mp4",
                thumbnailUrl = thumb,
                width = best.int("width"),
                height = best.int("height"),
                durationMs = durationMs
            )
        }

        val candidates = node.obj("image_versions2")?.arr("candidates")
            ?.mapNotNull { it as? JsonObject }
            ?.filter { !it.str("url").isNullOrBlank() }
        if (!candidates.isNullOrEmpty()) {
            val best = candidates.maxByOrNull { it.int("width") ?: 0 }!!
            return RemoteMediaItem(
                id = id,
                url = best.str("url")!!,
                type = MediaType.PHOTO,
                extension = "jpg",
                mimeType = "image/jpeg",
                thumbnailUrl = best.str("url"),
                width = best.int("width"),
                height = best.int("height")
            )
        }
        return null
    }

    internal fun parseInstagramGraphQlJson(
        raw: String,
        shortcode: String,
        sourceUrl: String
    ): ExtractedPost? {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val data = root.obj("data") ?: return null
        val media = data.obj("xdt_shortcode_media") ?: data.obj("shortcode_media") ?: return null
        return parseShortcodeMediaObject(media, shortcode, sourceUrl, "Instagram GraphQL")
    }

    private fun parseShortcodeMediaObject(
        media: JsonObject,
        shortcode: String,
        sourceUrl: String,
        extractorName: String
    ): ExtractedPost? {
        val owner = media.obj("owner")
        val handle = owner?.str("username")
        val name = owner?.str("full_name")
        val caption = media.obj("edge_media_to_caption")
            ?.arr("edges")
            ?.firstOrNull()
            ?.let { it as? JsonObject }
            ?.obj("node")
            ?.str("text")

        val results = mutableListOf<RemoteMediaItem>()
        val sidecar = media.obj("edge_sidecar_to_children")?.arr("edges")
        if (sidecar != null && sidecar.isNotEmpty()) {
            sidecar.forEachIndexed { idx, edge ->
                val node = (edge as? JsonObject)?.obj("node") ?: return@forEachIndexed
                extractGraphQlNode(node, "${shortcode}_s_${idx + 1}")?.let(results::add)
            }
        } else {
            extractGraphQlNode(media, "${shortcode}_1")?.let(results::add)
        }

        if (results.isEmpty()) return null
        return ExtractedPost(
            platform = Platform.INSTAGRAM,
            postId = shortcode,
            sourceUrl = sourceUrl,
            authorHandle = handle,
            authorName = name,
            caption = caption,
            items = results,
            extractorName = extractorName
        )
    }

    private fun extractGraphQlNode(node: JsonObject, id: String): RemoteMediaItem? {
        val isVideo = node.bool("is_video") == true
        val videoUrl = node.str("video_url")
        val dims = node.obj("dimensions")
        val width = dims?.int("width")
        val height = dims?.int("height")
        val displayUrl = node.arr("display_resources")
            ?.mapNotNull { it as? JsonObject }
            ?.maxByOrNull { it.int("config_width") ?: 0 }
            ?.str("src")
            ?: node.str("display_url")

        if (isVideo && !videoUrl.isNullOrBlank()) {
            val durationMs = node.double("video_duration")?.let { (it * 1000.0).roundToLong() }
            return RemoteMediaItem(
                id = id,
                url = videoUrl,
                type = MediaType.VIDEO,
                extension = "mp4",
                mimeType = "video/mp4",
                thumbnailUrl = displayUrl,
                width = width,
                height = height,
                durationMs = durationMs
            )
        }

        if (!displayUrl.isNullOrBlank()) {
            return RemoteMediaItem(
                id = id,
                url = displayUrl,
                type = MediaType.PHOTO,
                extension = "jpg",
                mimeType = "image/jpeg",
                thumbnailUrl = displayUrl,
                width = width,
                height = height
            )
        }
        return null
    }

    internal fun parseInstagramEmbedHtml(
        html: String,
        shortcode: String,
        sourceUrl: String,
        extractorName: String = "Instagram Embed"
    ): ExtractedPost? {
        // 1. Try embedded gql_data / contextJSON blob containing shortcode_media
        val contextMatch = CONTEXT_JSON_REGEX.find(html)
        if (contextMatch != null) {
            val unescaped = unescapeJsString(contextMatch.groupValues[1])
            val ctxObj = runCatching { json.parseToJsonElement(unescaped).jsonObject }.getOrNull()
            val gqlMedia = ctxObj?.obj("gql_data")?.obj("shortcode_media")
                ?: ctxObj?.obj("gql_data")?.obj("xdt_shortcode_media")
            if (gqlMedia != null) {
                parseShortcodeMediaObject(gqlMedia, shortcode, sourceUrl, extractorName)?.let { return it }
            }
        }

        // 2. Try direct unescaped/escaped shortcode_media fields via regex
        val videoUrl = VIDEO_URL_REGEX.find(html)?.groupValues?.get(1)?.let(::unescapeUrl)
            ?: OG_VIDEO_REGEX.find(html)?.groupValues?.get(1)?.let(::unescapeHtmlEntities)
        val imageUrl = EMBED_IMAGE_REGEX.find(html)?.groupValues?.get(1)?.let(::unescapeHtmlEntities)
            ?: DISPLAY_URL_REGEX.find(html)?.groupValues?.get(1)?.let(::unescapeUrl)
            ?: OG_IMAGE_REGEX.find(html)?.groupValues?.get(1)?.let(::unescapeHtmlEntities)

        val handle = EMBED_HANDLE_REGEX.find(html)?.groupValues?.get(1)
        val items = mutableListOf<RemoteMediaItem>()
        if (!videoUrl.isNullOrBlank() && videoUrl.startsWith("http")) {
            items += RemoteMediaItem(
                id = "${shortcode}_ev_1",
                url = videoUrl,
                type = MediaType.VIDEO,
                extension = "mp4",
                mimeType = "video/mp4",
                thumbnailUrl = imageUrl
            )
        } else if (!imageUrl.isNullOrBlank() && imageUrl.startsWith("http")) {
            items += RemoteMediaItem(
                id = "${shortcode}_ei_1",
                url = imageUrl,
                type = MediaType.PHOTO,
                extension = "jpg",
                mimeType = "image/jpeg",
                thumbnailUrl = imageUrl
            )
        }

        if (items.isEmpty()) return null
        return ExtractedPost(
            platform = Platform.INSTAGRAM,
            postId = shortcode,
            sourceUrl = sourceUrl,
            authorHandle = handle,
            caption = null,
            items = items,
            extractorName = extractorName
        )
    }

    private fun isLoginWallHtml(html: String): Boolean =
        html.contains("/accounts/login", ignoreCase = true) ||
            html.contains("loginForm", ignoreCase = true) ||
            html.contains("Log in to Instagram", ignoreCase = true)

    private fun unescapeJsString(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (c == '\\' && i + 1 < input.length) {
                val next = input[i + 1]
                when (next) {
                    '"' -> { sb.append('"'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    '/' -> { sb.append('/'); i += 2 }
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    'u' -> {
                        if (i + 5 < input.length) {
                            val hex = input.substring(i + 2, i + 6)
                            val code = hex.toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i += 6
                                continue
                            }
                        }
                        sb.append(c)
                        i++
                    }
                    else -> { sb.append(next); i += 2 }
                }
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    private fun unescapeUrl(input: String): String =
        input
            .replace("""\\u0026""", "&")
            .replace("""\u0026""", "&")
            .replace("""\u0025""", "%")
            .replace("""\u003d""", "=")
            .replace("""\/""", "/")
            .replace("&amp;", "&")

    private fun unescapeHtmlEntities(input: String): String =
        input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#x27;", "'")
            .replace("&#39;", "'")

    companion object {
        const val IG_ORIGIN = "https://www.instagram.com"
        private const val IG_APP_ID = "936619743392459"
        private const val CHROME_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val IG_MOBILE_UA =
            "Instagram 341.0.0.41.106 Android (34/14; 420dpi; 1080x2400; Google/google; Pixel 8; shiba; shiba; en_US; 624511203)"

        private val GRAPHQL_DOC_IDS = listOf(
            "8845758582119845",
            "10015901848480474",
            "24368985919464652"
        )

        private val CONTEXT_JSON_REGEX = Regex(""""contextJSON"\s*:\s*"((?:\\.|[^"\\])*)"""")
        private val VIDEO_URL_REGEX = Regex(""""video_url"\s*:\s*"((?:\\.|[^"\\])*)"""")
        private val DISPLAY_URL_REGEX = Regex(""""display_url"\s*:\s*"((?:\\.|[^"\\])*)"""")
        private val OG_VIDEO_REGEX = Regex("""<meta[^>]+property=["']og:video(?::secure_url)?["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val OG_IMAGE_REGEX = Regex("""<meta[^>]+property=["']og:image["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val EMBED_IMAGE_REGEX = Regex("""class=["']EmbeddedMediaImage["'][^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val EMBED_HANDLE_REGEX = Regex("""class=["']UsernameText["'][^>]*>([^<]+)<""", RegexOption.IGNORE_CASE)

        fun hasSessionCookie(): Boolean =
            defaultCookieProvider()?.contains("sessionid=") == true

        fun clearSessionCookies() {
            runCatching {
                val cm = CookieManager.getInstance()
                cm.removeAllCookies(null)
                cm.flush()
            }
        }

        private fun defaultCookieProvider(): String? = runCatching {
            CookieManager.getInstance().getCookie(IG_ORIGIN)
        }.getOrNull()
    }
}

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.double(key: String): Double? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
