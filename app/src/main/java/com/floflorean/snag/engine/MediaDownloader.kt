package com.floflorean.snag.engine

import android.content.Context
import android.os.SystemClock
import com.floflorean.snag.data.DownloadHistoryItem
import com.floflorean.snag.data.ExtractedPost
import com.floflorean.snag.data.MediaType
import com.floflorean.snag.data.RemoteMediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.UUID
import kotlin.math.abs

data class DownloadBatchProgress(
    val currentIndex: Int,
    val totalCount: Int,
    val bytesRead: Long,
    val totalBytes: Long,
    val overallProgress: Float,
    val statusLabel: String? = null
)

data class DownloadBatchResult(
    val saved: List<DownloadHistoryItem>,
    val errors: List<String>
)

/**
 * Streams remote media items into staging files with throttled progress updates,
 * then commits each completed file via [MediaStorage].
 */
class MediaDownloader(
    private val context: Context,
    private val client: OkHttpClient
) {

    suspend fun downloadAll(
        post: ExtractedPost,
        items: List<RemoteMediaItem>,
        saveToGallery: Boolean,
        convertVideosToGif: Boolean = false,
        onProgress: (DownloadBatchProgress) -> Unit
    ): DownloadBatchResult = withContext(Dispatchers.IO) {
        val stagingDir = MediaStorage.stagingDir(context)
        val savedItems = mutableListOf<DownloadHistoryItem>()
        val errors = mutableListOf<String>()
        val total = items.size.coerceAtLeast(1)
        val authorStem = UrlParser.sanitizeFileStem(
            post.authorHandle ?: post.platform.badge.lowercase(),
            post.platform.badge.lowercase()
        )
        val idStem = UrlParser.sanitizeFileStem(post.postId, "media").take(20)

        items.forEachIndexed { index, item ->
            val shouldConvertGif = convertVideosToGif &&
                (item.type == MediaType.GIF || item.type == MediaType.VIDEO) &&
                item.extension.equals("mp4", ignoreCase = true)
            val suffix = if (items.size > 1) "_${index + 1}" else ""
            val baseFileName = "${post.platform.badge.lowercase()}_${authorStem}_${idStem}${suffix}"
            val tempFile = File(stagingDir, "dl_${UUID.randomUUID()}.${item.extension}")
            val gifTempFile = if (shouldConvertGif) File(stagingDir, "gif_${UUID.randomUUID()}.gif") else null
            var lastEmitMs = 0L
            var lastOverall = -1f

            try {
                val requestBuilder = Request.Builder()
                    .url(item.url)
                    .header("User-Agent", DOWNLOAD_UA)
                    .get()
                item.referer?.let { requestBuilder.header("Referer", it) }

                client.newCall(requestBuilder.build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        errors += "HTTP ${response.code} downloading item ${index + 1}"
                        return@use
                    }
                    val body = response.body ?: run {
                        errors += "Empty response body for item ${index + 1}"
                        return@use
                    }
                    val totalBytes = body.contentLength().coerceAtLeast(0L)
                    val buffer = ByteArray(16 * 1024)
                    var readTotal = 0L
                    val dlWeight = if (shouldConvertGif) 0.45f else 1f

                    body.byteStream().use { input ->
                        tempFile.outputStream().use { output ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                readTotal += read

                                val fileFraction = if (totalBytes > 0L) {
                                    (readTotal.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    0.5f
                                }
                                val overall = ((index + fileFraction * dlWeight) / total.toFloat()).coerceIn(0f, 1f)
                                val now = SystemClock.elapsedRealtime()
                                if (overall >= 1f || abs(overall - lastOverall) >= 0.01f || (now - lastEmitMs) >= 60L) {
                                    lastEmitMs = now
                                    lastOverall = overall
                                    onProgress(
                                        DownloadBatchProgress(
                                            currentIndex = index,
                                            totalCount = total,
                                            bytesRead = readTotal,
                                            totalBytes = totalBytes,
                                            overallProgress = overall
                                        )
                                    )
                                }
                            }
                            output.flush()
                        }
                    }

                    if (!tempFile.exists() || tempFile.length() <= 0L) {
                        errors += "Downloaded file was empty for item ${index + 1}"
                        return@use
                    }

                    var fileToSave = tempFile
                    var outExtension = item.extension
                    var outMimeType = item.mimeType
                    var savedMediaType = item.type

                    if (shouldConvertGif && gifTempFile != null) {
                        onProgress(
                            DownloadBatchProgress(
                                currentIndex = index,
                                totalCount = total,
                                bytesRead = 0L,
                                totalBytes = 0L,
                                overallProgress = ((index + 0.45f) / total.toFloat()).coerceIn(0f, 1f),
                                statusLabel = "Converting to GIF"
                            )
                        )
                        val convResult = Mp4ToGifConverter.convert(tempFile, gifTempFile) { convFrac ->
                            val overall = ((index + 0.45f + convFrac * 0.55f) / total.toFloat()).coerceIn(0f, 1f)
                            val now = SystemClock.elapsedRealtime()
                            if (convFrac >= 1f || abs(overall - lastOverall) >= 0.02f || (now - lastEmitMs) >= 80L) {
                                lastEmitMs = now
                                lastOverall = overall
                                onProgress(
                                    DownloadBatchProgress(
                                        currentIndex = index,
                                        totalCount = total,
                                        bytesRead = 0L,
                                        totalBytes = 0L,
                                        overallProgress = overall,
                                        statusLabel = "Converting to GIF"
                                    )
                                )
                            }
                        }
                        if (convResult.success && gifTempFile.exists() && gifTempFile.length() > 0L) {
                            fileToSave = gifTempFile
                            outExtension = "gif"
                            outMimeType = "image/gif"
                            savedMediaType = MediaType.GIF
                        } else {
                            errors += "GIF conversion skipped (${convResult.error ?: "fallback"}), saved as MP4"
                            savedMediaType = MediaType.VIDEO
                        }
                    }

                    val fileName = "$baseFileName.$outExtension"
                    val persisted = MediaStorage.saveToDevice(
                        context = context,
                        sourceFile = fileToSave,
                        displayName = fileName,
                        mimeType = outMimeType,
                        mediaType = savedMediaType,
                        saveToGallery = saveToGallery
                    )
                    if (persisted == null) {
                        errors += "Could not save $fileName to storage"
                        return@use
                    }

                    savedItems += DownloadHistoryItem(
                        id = UUID.randomUUID().toString(),
                        platform = post.platform,
                        mediaType = savedMediaType,
                        fileName = persisted.fileName,
                        savedUri = persisted.uriString,
                        mimeType = outMimeType,
                        sizeBytes = persisted.sizeBytes,
                        sourceUrl = post.sourceUrl,
                        authorHandle = post.authorHandle,
                        caption = post.caption?.take(220),
                        locationLabel = persisted.locationLabel,
                        downloadedAtMs = System.currentTimeMillis()
                    )

                    onProgress(
                        DownloadBatchProgress(
                            currentIndex = index,
                            totalCount = total,
                            bytesRead = persisted.sizeBytes,
                            totalBytes = persisted.sizeBytes,
                            overallProgress = ((index + 1).toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        )
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                errors += t.message ?: "Download failed for item ${index + 1}"
            } finally {
                if (tempFile.exists()) {
                    runCatching { tempFile.delete() }
                }
                if (gifTempFile != null && gifTempFile.exists()) {
                    runCatching { gifTempFile.delete() }
                }
            }
        }

        DownloadBatchResult(saved = savedItems, errors = errors)
    }

    companion object {
        private const val DOWNLOAD_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
