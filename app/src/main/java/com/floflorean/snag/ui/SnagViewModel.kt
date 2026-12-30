package com.floflorean.snag.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.floflorean.snag.data.DownloadHistoryItem
import com.floflorean.snag.data.DownloadJobState
import com.floflorean.snag.data.ExtractedPost
import com.floflorean.snag.data.ExtractionResult
import com.floflorean.snag.data.HistoryFilter
import com.floflorean.snag.data.MediaType
import com.floflorean.snag.data.Platform
import com.floflorean.snag.data.SnagRepository
import com.floflorean.snag.engine.InstagramExtractor
import com.floflorean.snag.engine.MediaDownloader
import com.floflorean.snag.engine.TwitterExtractor
import com.floflorean.snag.engine.UrlParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

enum class SnagTab(val label: String) {
    DOWNLOAD("Download"),
    HISTORY("History")
}

data class SnagNotice(
    val message: String,
    val allowUndo: Boolean = false
)

data class SnagUiState(
    val isLoading: Boolean = true,
    val isDarkAmoled: Boolean = true,
    val autoDownloadOnShare: Boolean = true,
    val saveToGallery: Boolean = true,
    val convertGifsToGif: Boolean = true,
    val hasInstagramSession: Boolean = false,
    val activeTab: SnagTab = SnagTab.DOWNLOAD,
    val historyFilter: HistoryFilter = HistoryFilter.ALL,
    val urlInput: String = "",
    val jobState: DownloadJobState = DownloadJobState.Idle,
    val history: List<DownloadHistoryItem> = emptyList()
)

object SnagHttpClient {
    val shared: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}

class SnagViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = SnagRepository(application)
    private val twitterExtractor = TwitterExtractor(SnagHttpClient.shared)
    private val instagramExtractor = InstagramExtractor(SnagHttpClient.shared)
    private val downloader = MediaDownloader(application, SnagHttpClient.shared)

    private val _uiState = MutableStateFlow(SnagUiState())
    val uiState: StateFlow<SnagUiState> = _uiState.asStateFlow()

    private val _notices = MutableSharedFlow<SnagNotice>(extraBufferCapacity = 4)
    val notices: SharedFlow<SnagNotice> = _notices.asSharedFlow()

    private val _haptics = MutableSharedFlow<Boolean>(extraBufferCapacity = 2)
    val haptics: SharedFlow<Boolean> = _haptics.asSharedFlow()

    private var activeJob: Job? = null
    private var undoHistorySnapshot: List<DownloadHistoryItem>? = null
    private var lastSubmittedUrl: String? = null

    init {
        viewModelScope.launch {
            val loaded = repository.load()
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isDarkAmoled = loaded.isDarkAmoled,
                    autoDownloadOnShare = loaded.autoDownloadOnShare,
                    saveToGallery = loaded.saveToGallery,
                    convertGifsToGif = loaded.convertGifsToGif,
                    hasInstagramSession = InstagramExtractor.hasSessionCookie(),
                    history = loaded.history
                )
            }
        }
    }

    fun refreshFromDisk() {
        viewModelScope.launch {
            val loaded = repository.load()
            _uiState.update {
                it.copy(
                    isDarkAmoled = loaded.isDarkAmoled,
                    autoDownloadOnShare = loaded.autoDownloadOnShare,
                    saveToGallery = loaded.saveToGallery,
                    convertGifsToGif = loaded.convertGifsToGif,
                    hasInstagramSession = InstagramExtractor.hasSessionCookie(),
                    history = loaded.history
                )
            }
        }
    }

    fun setTab(tab: SnagTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun setHistoryFilter(filter: HistoryFilter) {
        _uiState.update { it.copy(historyFilter = filter) }
    }

    fun updateUrlInput(value: String) {
        _uiState.update { it.copy(urlInput = value) }
    }

    fun clearJob() {
        activeJob?.cancel()
        activeJob = null
        _uiState.update { it.copy(jobState = DownloadJobState.Idle) }
    }

    fun toggleTheme(darkAmoled: Boolean) {
        _uiState.update { it.copy(isDarkAmoled = darkAmoled) }
        viewModelScope.launch {
            runCatching { repository.update { it.copy(isDarkAmoled = darkAmoled) } }
        }
    }

    fun toggleAutoDownloadOnShare(enabled: Boolean) {
        _uiState.update { it.copy(autoDownloadOnShare = enabled) }
        viewModelScope.launch {
            runCatching { repository.update { it.copy(autoDownloadOnShare = enabled) } }
        }
    }

    fun toggleSaveToGallery(enabled: Boolean) {
        _uiState.update { it.copy(saveToGallery = enabled) }
        viewModelScope.launch {
            runCatching { repository.update { it.copy(saveToGallery = enabled) } }
        }
    }

    fun toggleConvertGifsToGif(enabled: Boolean) {
        _uiState.update { it.copy(convertGifsToGif = enabled) }
        viewModelScope.launch {
            runCatching { repository.update { it.copy(convertGifsToGif = enabled) } }
        }
    }

    fun onInstagramSessionChanged(signedIn: Boolean) {
        _uiState.update { it.copy(hasInstagramSession = signedIn) }
        if (signedIn) {
            val pending = (_uiState.value.jobState as? DownloadJobState.NeedsLogin)?.url
                ?: lastSubmittedUrl
            if (!pending.isNullOrBlank()) {
                fetchAndDownload(pending, autoDownload = true)
            } else {
                notify("Instagram connected")
            }
        }
    }

    fun signOutInstagram() {
        InstagramExtractor.clearSessionCookies()
        _uiState.update { it.copy(hasInstagramSession = false) }
        notify("Signed out of Instagram")
    }

    fun notify(message: String, allowUndo: Boolean = false) {
        _notices.tryEmit(SnagNotice(message, allowUndo))
    }

    fun submitUrl(rawText: String, autoDownload: Boolean = true) {
        val url = UrlParser.extractFirstUrl(rawText) ?: rawText.trim()
        if (url.isBlank()) {
            notify("Paste an X or Instagram link first")
            return
        }
        _uiState.update { it.copy(urlInput = url, activeTab = SnagTab.DOWNLOAD) }
        fetchAndDownload(url, autoDownload = autoDownload)
    }

    fun toggleSelectedItem(itemId: String) {
        _uiState.update { state ->
            val job = state.jobState as? DownloadJobState.Ready ?: return@update state
            val next = if (itemId in job.selectedIds) job.selectedIds - itemId else job.selectedIds + itemId
            state.copy(jobState = job.copy(selectedIds = next))
        }
    }

    fun downloadSelected() {
        val ready = _uiState.value.jobState as? DownloadJobState.Ready ?: return
        val items = ready.post.items.filter { it.id in ready.selectedIds }
        if (items.isEmpty()) {
            notify("Select at least one item")
            return
        }
        val selectedIds = items.map { it.id }.toSet()
        if (items.any { it.type == MediaType.VIDEO || it.type == MediaType.GIF }) {
            _uiState.update {
                it.copy(jobState = DownloadJobState.ConfirmGif(ready.post, selectedIds))
            }
            return
        }
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            runDownload(ready.post, selectedIds, convertVideosToGif = false)
        }
    }

    fun confirmGifChoice(convertToGif: Boolean) {
        val confirm = _uiState.value.jobState as? DownloadJobState.ConfirmGif ?: return
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            runDownload(confirm.post, confirm.selectedIds, convertVideosToGif = convertToGif)
        }
    }

    fun cancelActiveJob() {
        activeJob?.cancel()
        activeJob = null
        _uiState.update { it.copy(jobState = DownloadJobState.Idle) }
    }

    private fun fetchAndDownload(rawText: String, autoDownload: Boolean) {
        val parsed = UrlParser.parseUrl(rawText)
        if (parsed == null) {
            _haptics.tryEmit(false)
            _uiState.update {
                it.copy(
                    jobState = DownloadJobState.Failed(
                        "Unsupported link. Paste an X (Twitter) or Instagram post, reel, or story URL.",
                        retryable = false
                    )
                )
            }
            return
        }
        lastSubmittedUrl = parsed.originalUrl
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(jobState = DownloadJobState.Resolving(parsed.originalUrl, parsed.platform))
            }
            try {
                val result = when (parsed.platform) {
                    Platform.TWITTER -> twitterExtractor.extract(parsed)
                    Platform.INSTAGRAM -> instagramExtractor.extract(parsed)
                }
                when (result) {
                    is ExtractionResult.Success -> {
                        val post = result.post
                        val allIds = post.items.map { it.id }.toSet()
                        if (autoDownload) {
                            if (post.items.any { it.type == MediaType.VIDEO || it.type == MediaType.GIF }) {
                                _uiState.update {
                                    it.copy(jobState = DownloadJobState.ConfirmGif(post, allIds))
                                }
                            } else {
                                runDownload(post, allIds, convertVideosToGif = false)
                            }
                        } else {
                            _uiState.update {
                                it.copy(
                                    jobState = DownloadJobState.Ready(
                                        post = post,
                                        selectedIds = allIds
                                    )
                                )
                            }
                        }
                    }
                    is ExtractionResult.LoginRequired -> {
                        _haptics.tryEmit(false)
                        _uiState.update {
                            it.copy(
                                jobState = DownloadJobState.NeedsLogin(
                                    platform = result.platform,
                                    url = parsed.originalUrl,
                                    message = result.message
                                )
                            )
                        }
                    }
                    is ExtractionResult.Failure -> {
                        _haptics.tryEmit(false)
                        _uiState.update {
                            it.copy(jobState = DownloadJobState.Failed(result.message))
                        }
                    }
                }
            } catch (_: CancellationException) {
                _uiState.update { it.copy(jobState = DownloadJobState.Idle) }
            } catch (t: Throwable) {
                _haptics.tryEmit(false)
                _uiState.update {
                    it.copy(jobState = DownloadJobState.Failed(t.message ?: "Failed to fetch media"))
                }
            }
        }
    }

    private suspend fun runDownload(
        post: ExtractedPost,
        selectedIds: Set<String>,
        convertVideosToGif: Boolean
    ) {
        val chosen = post.items.filter { it.id in selectedIds }
        if (chosen.isEmpty()) return

        _uiState.update {
            it.copy(
                jobState = DownloadJobState.Downloading(
                    post = post,
                    currentIndex = 0,
                    totalCount = chosen.size,
                    bytesRead = 0L,
                    totalBytes = 0L,
                    overallProgress = 0f
                )
            )
        }

        val batch = downloader.downloadAll(
            post = post,
            items = chosen,
            saveToGallery = _uiState.value.saveToGallery,
            convertVideosToGif = convertVideosToGif
        ) { p ->
            _uiState.update {
                it.copy(
                    jobState = DownloadJobState.Downloading(
                        post = post,
                        currentIndex = p.currentIndex,
                        totalCount = p.totalCount,
                        bytesRead = p.bytesRead,
                        totalBytes = p.totalBytes,
                        overallProgress = p.overallProgress,
                        statusLabel = p.statusLabel
                    )
                )
            }
        }

        if (batch.saved.isEmpty()) {
            _haptics.tryEmit(false)
            _uiState.update {
                it.copy(jobState = DownloadJobState.Failed(batch.errors.firstOrNull() ?: "Download failed"))
            }
            return
        }

        _haptics.tryEmit(true)
        val updated = runCatching {
            repository.update { current ->
                current.copy(history = (batch.saved + current.history).take(200))
            }
        }.getOrNull()

        _uiState.update {
            it.copy(
                history = updated?.history ?: (batch.saved + it.history).take(200),
                jobState = DownloadJobState.Completed(
                    post = post,
                    items = batch.saved,
                    errors = batch.errors
                )
            )
        }
    }

    fun deleteHistoryItem(item: DownloadHistoryItem) {
        undoHistorySnapshot = _uiState.value.history
        val next = _uiState.value.history.filterNot { it.id == item.id }
        _uiState.update { it.copy(history = next) }
        viewModelScope.launch {
            runCatching { repository.update { it.copy(history = next) } }
        }
        notify("Removed from history", allowUndo = true)
    }

    fun clearHistory() {
        if (_uiState.value.history.isEmpty()) return
        undoHistorySnapshot = _uiState.value.history
        _uiState.update { it.copy(history = emptyList()) }
        viewModelScope.launch {
            runCatching { repository.update { it.copy(history = emptyList()) } }
        }
        notify("History cleared", allowUndo = true)
    }

    fun undo() {
        val snapshot = undoHistorySnapshot ?: return
        undoHistorySnapshot = null
        _uiState.update { it.copy(history = snapshot) }
        viewModelScope.launch {
            runCatching { repository.update { it.copy(history = snapshot) } }
        }
    }

    fun onNoticeDismissedWithoutUndo() {
        undoHistorySnapshot = null
    }
}
