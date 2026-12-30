package com.floflorean.snag.data

import kotlinx.serialization.Serializable

@Serializable
enum class Platform(val badge: String, val displayName: String) {
    TWITTER("X", "X (Twitter)"),
    INSTAGRAM("IG", "Instagram")
}

@Serializable
enum class MediaType(val label: String, val defaultExtension: String, val defaultMime: String) {
    VIDEO("Video", "mp4", "video/mp4"),
    PHOTO("Photo", "jpg", "image/jpeg"),
    GIF("GIF", "mp4", "video/mp4")
}

data class ParsedMediaLink(
    val originalUrl: String,
    val platform: Platform,
    val tweetId: String? = null,
    val shortcode: String? = null,
    val storyId: String? = null,
    val authorHint: String? = null,
    val isStory: Boolean = false,
    val needsRedirect: Boolean = false
)

data class RemoteMediaItem(
    val id: String,
    val url: String,
    val type: MediaType,
    val extension: String,
    val mimeType: String,
    val thumbnailUrl: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    val referer: String? = null
)

data class ExtractedPost(
    val platform: Platform,
    val postId: String,
    val sourceUrl: String,
    val authorHandle: String? = null,
    val authorName: String? = null,
    val caption: String? = null,
    val items: List<RemoteMediaItem>,
    val extractorName: String
)

sealed interface ExtractionResult {
    data class Success(val post: ExtractedPost) : ExtractionResult
    data class LoginRequired(val platform: Platform, val message: String) : ExtractionResult
    data class Failure(val message: String) : ExtractionResult
}

@Serializable
data class DownloadHistoryItem(
    val id: String,
    val platform: Platform,
    val mediaType: MediaType,
    val fileName: String,
    val savedUri: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sourceUrl: String,
    val authorHandle: String? = null,
    val caption: String? = null,
    val locationLabel: String,
    val downloadedAtMs: Long
)

@Serializable
data class SnagState(
    val isDarkAmoled: Boolean = true,
    val autoDownloadOnShare: Boolean = true,
    val saveToGallery: Boolean = true,
    val convertGifsToGif: Boolean = true,
    val history: List<DownloadHistoryItem> = emptyList()
)

sealed interface DownloadJobState {
    data object Idle : DownloadJobState
    data class Resolving(val url: String, val platform: Platform?) : DownloadJobState
    data class Ready(val post: ExtractedPost, val selectedIds: Set<String>) : DownloadJobState
    data class ConfirmGif(val post: ExtractedPost, val selectedIds: Set<String>) : DownloadJobState
    data class Downloading(
        val post: ExtractedPost,
        val currentIndex: Int,
        val totalCount: Int,
        val bytesRead: Long,
        val totalBytes: Long,
        val overallProgress: Float,
        val statusLabel: String? = null
    ) : DownloadJobState
    data class Completed(
        val post: ExtractedPost,
        val items: List<DownloadHistoryItem>,
        val errors: List<String> = emptyList()
    ) : DownloadJobState
    data class NeedsLogin(
        val platform: Platform,
        val url: String,
        val message: String
    ) : DownloadJobState
    data class Failed(val message: String, val retryable: Boolean = true) : DownloadJobState
}

enum class HistoryFilter(val label: String) {
    ALL("All"),
    TWITTER("X"),
    INSTAGRAM("Instagram")
}
