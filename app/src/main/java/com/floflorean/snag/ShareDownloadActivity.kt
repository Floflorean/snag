package com.floflorean.snag

import android.app.Application
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.floflorean.snag.data.DownloadJobState
import com.floflorean.snag.data.ExtractedPost
import com.floflorean.snag.data.ExtractionResult
import com.floflorean.snag.data.MediaType
import com.floflorean.snag.data.ParsedMediaLink
import com.floflorean.snag.data.Platform
import com.floflorean.snag.data.SnagRepository
import com.floflorean.snag.data.SnagState
import com.floflorean.snag.engine.InstagramExtractor
import com.floflorean.snag.engine.MediaDownloader
import com.floflorean.snag.engine.MediaStorage
import com.floflorean.snag.engine.TwitterExtractor
import com.floflorean.snag.engine.UrlParser
import com.floflorean.snag.ui.SnagHttpClient
import com.floflorean.snag.ui.components.rememberAppHaptics
import com.floflorean.snag.ui.screens.CompletedCardContent
import com.floflorean.snag.ui.screens.ConfirmGifCardContent
import com.floflorean.snag.ui.screens.DownloadingCardContent
import com.floflorean.snag.ui.screens.FailedCardContent
import com.floflorean.snag.ui.screens.MediaSelectionContent
import com.floflorean.snag.ui.screens.NeedsLoginCardContent
import com.floflorean.snag.ui.screens.PlatformBadgePill
import com.floflorean.snag.ui.screens.ResolvingCardContent
import com.floflorean.snag.ui.theme.SnagTheme
import com.floflorean.snag.ui.theme.SnagType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ShareDownloadUiState(
    val appState: SnagState = SnagState(),
    val parsedLink: ParsedMediaLink? = null,
    val rawUrl: String? = null,
    val headerTitle: String = "Snag",
    val headerSubtitle: String = "Share Sheet",
    val jobState: DownloadJobState = DownloadJobState.Idle
)

class ShareDownloadViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = SnagRepository(application)
    private val twitterExtractor = TwitterExtractor(SnagHttpClient.shared)
    private val instagramExtractor = InstagramExtractor(SnagHttpClient.shared)
    private val downloader = MediaDownloader(application, SnagHttpClient.shared)

    private val _uiState = MutableStateFlow(ShareDownloadUiState())
    val uiState: StateFlow<ShareDownloadUiState> = _uiState.asStateFlow()

    private val _haptics = MutableSharedFlow<Boolean>(extraBufferCapacity = 2)
    val haptics: SharedFlow<Boolean> = _haptics.asSharedFlow()

    private var initialized = false
    private var activeJob: Job? = null

    fun initWithSharedText(rawText: String) {
        if (initialized) return
        initialized = true
        val extractedUrl = UrlParser.extractFirstUrl(rawText) ?: rawText.trim()
        val parsed = UrlParser.parseUrl(extractedUrl)

        viewModelScope.launch {
            val loaded = repository.load()
            if (parsed == null) {
                _uiState.value = ShareDownloadUiState(
                    appState = loaded,
                    rawUrl = extractedUrl,
                    headerTitle = "Unsupported link",
                    headerSubtitle = "Snag supports X & Instagram",
                    jobState = DownloadJobState.Failed(
                        "Share an X (Twitter) or Instagram post, reel, GIF, or story link.",
                        retryable = false
                    )
                )
                return@launch
            }

            _uiState.value = ShareDownloadUiState(
                appState = loaded,
                parsedLink = parsed,
                rawUrl = parsed.originalUrl,
                headerTitle = parsed.authorHint?.let { "@$it" } ?: parsed.platform.displayName,
                headerSubtitle = "Snag · ${parsed.platform.displayName}",
                jobState = DownloadJobState.Resolving(parsed.originalUrl, parsed.platform)
            )
            startExtraction(parsed, loaded.autoDownloadOnShare, loaded.saveToGallery)
        }
    }

    fun retry(forceAutoDownload: Boolean? = null) {
        val st = _uiState.value
        val parsed = st.parsedLink ?: return
        val auto = forceAutoDownload ?: st.appState.autoDownloadOnShare
        startExtraction(parsed, auto, st.appState.saveToGallery)
    }

    fun toggleSelectedItem(itemId: String) {
        _uiState.update { state ->
            val job = state.jobState as? DownloadJobState.Ready ?: return@update state
            val next = if (itemId in job.selectedIds) job.selectedIds - itemId else job.selectedIds + itemId
            state.copy(jobState = job.copy(selectedIds = next))
        }
    }

    fun downloadSelected() {
        val st = _uiState.value
        val ready = st.jobState as? DownloadJobState.Ready ?: return
        val chosen = ready.post.items.filter { it.id in ready.selectedIds }
        if (chosen.isEmpty()) return
        if (chosen.any { it.type == MediaType.VIDEO || it.type == MediaType.GIF }) {
            _uiState.update {
                it.copy(jobState = DownloadJobState.ConfirmGif(ready.post, ready.selectedIds))
            }
            return
        }
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            runDownload(ready.post, ready.selectedIds, st.appState.saveToGallery, convertVideosToGif = false)
        }
    }

    fun confirmGifChoice(convertToGif: Boolean) {
        val st = _uiState.value
        val confirm = st.jobState as? DownloadJobState.ConfirmGif ?: return
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            runDownload(confirm.post, confirm.selectedIds, st.appState.saveToGallery, convertVideosToGif = convertToGif)
        }
    }

    fun cancelJob() {
        activeJob?.cancel()
        activeJob = null
    }

    private fun startExtraction(
        parsed: ParsedMediaLink,
        autoDownload: Boolean,
        saveToGallery: Boolean
    ) {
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
                        _uiState.update {
                            it.copy(
                                headerTitle = post.authorHandle?.let { h -> "@$h" }
                                    ?: post.authorName
                                    ?: post.platform.displayName,
                                headerSubtitle = "Snag · ${post.extractorName}"
                            )
                        }
                        if (autoDownload) {
                            if (post.items.any { it.type == MediaType.VIDEO || it.type == MediaType.GIF }) {
                                _uiState.update {
                                    it.copy(jobState = DownloadJobState.ConfirmGif(post, allIds))
                                }
                            } else {
                                runDownload(post, allIds, saveToGallery, convertVideosToGif = false)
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
        saveToGallery: Boolean,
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
            saveToGallery = saveToGallery,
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
        runCatching {
            repository.update { current ->
                current.copy(history = (batch.saved + current.history).take(200))
            }
        }
        _uiState.update {
            it.copy(
                jobState = DownloadJobState.Completed(
                    post = post,
                    items = batch.saved,
                    errors = batch.errors
                )
            )
        }
    }
}

/**
 * Translucent Quick Share Sheet overlay triggered from Android's system Share menu.
 * Mirrors Shift's zero-friction overlay UX for instant X & Instagram downloads.
 */
class ShareDownloadActivity : ComponentActivity() {

    private val viewModel: ShareDownloadViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        requestHighestRefreshRate()

        val sharedText = extractSharedText(intent)
        if (sharedText.isNullOrBlank()) {
            finish()
            return
        }
        viewModel.initWithSharedText(sharedText)

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val haptics = rememberAppHaptics()

            val igLoginLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartActivityForResult()
            ) { result ->
                if (result.resultCode == RESULT_OK) {
                    viewModel.retry(forceAutoDownload = true)
                }
            }

            LaunchedEffect(Unit) {
                viewModel.haptics.collectLatest { ok ->
                    if (ok) haptics.confirm() else haptics.reject()
                }
            }

            fun openInFullApp() {
                val url = state.rawUrl ?: return
                val fullIntent = Intent(this@ShareDownloadActivity, MainActivity::class.java).apply {
                    putExtra(MainActivity.EXTRA_HANDOFF_URL, url)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(fullIntent)
                finish()
            }

            SnagTheme(darkAmoled = state.appState.isDarkAmoled) {
                val colors = SnagTheme.colors
                val jobState = state.jobState
                val isRunning = jobState is DownloadJobState.Resolving || jobState is DownloadJobState.Downloading

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (!isRunning) finish()
                        },
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                            .background(if (colors.isDark) colors.surfaceCard else colors.surface)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { /* consume sheet clicks */ }
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .width(36.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(colors.dividerStrong)
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val platform = state.parsedLink?.platform
                            PlatformBadgePill(
                                label = platform?.badge ?: "?",
                                accent = platform != null
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = state.headerTitle,
                                    color = colors.textPrimary,
                                    style = SnagType.RowTitle.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = state.headerSubtitle,
                                    color = colors.textSecondary,
                                    style = SnagType.Caption,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (!isRunning) {
                                if (state.rawUrl != null) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .clickable {
                                                haptics.tick()
                                                openInFullApp()
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                            contentDescription = "Open in Snag",
                                            tint = colors.textSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .clickable { finish() },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Close",
                                        tint = colors.textTertiary,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        }

                        HorizontalDivider(thickness = 0.5.dp, color = colors.divider)

                        when (jobState) {
                            is DownloadJobState.Idle,
                            is DownloadJobState.Resolving -> ResolvingCardContent(
                                platform = state.parsedLink?.platform
                            )
                            is DownloadJobState.Ready -> MediaSelectionContent(
                                items = jobState.post.items,
                                selectedIds = jobState.selectedIds,
                                onToggleItem = viewModel::toggleSelectedItem,
                                onDownloadSelected = viewModel::downloadSelected
                            )
                            is DownloadJobState.ConfirmGif -> ConfirmGifCardContent(
                                post = jobState.post,
                                selectedIds = jobState.selectedIds,
                                onSaveAsMp4 = { viewModel.confirmGifChoice(false) },
                                onConvertToGif = { viewModel.confirmGifChoice(true) }
                            )
                            is DownloadJobState.Downloading -> DownloadingCardContent(
                                job = jobState,
                                onCancel = {
                                    viewModel.cancelJob()
                                    finish()
                                }
                            )
                            is DownloadJobState.Completed -> CompletedCardContent(
                                items = jobState.items,
                                errors = jobState.errors,
                                onOpen = {
                                    jobState.items.firstOrNull()?.let {
                                        MediaStorage.openMedia(this@ShareDownloadActivity, it)
                                    }
                                },
                                onShare = {
                                    MediaStorage.shareMedia(this@ShareDownloadActivity, jobState.items)
                                }
                            )
                            is DownloadJobState.NeedsLogin -> NeedsLoginCardContent(
                                message = jobState.message,
                                onSignIn = {
                                    igLoginLauncher.launch(
                                        Intent(this@ShareDownloadActivity, InstagramLoginActivity::class.java)
                                    )
                                },
                                onDismiss = { finish() }
                            )
                            is DownloadJobState.Failed -> FailedCardContent(
                                message = jobState.message,
                                retryable = jobState.retryable,
                                onRetry = { viewModel.retry() },
                                onDismiss = { finish() }
                            )
                        }

                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }
    }

    private fun extractSharedText(intent: Intent?): String? {
        if (intent == null) return null
        intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }?.let { return it }
        intent.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf { it.isNotBlank() }?.let { return it }
        val clip = intent.clipData ?: return null
        for (i in 0 until clip.itemCount) {
            val text = clip.getItemAt(i).coerceToText(this)?.toString()
            if (!text.isNullOrBlank()) return text
        }
        return null
    }

    private fun requestHighestRefreshRate() {
        runCatching {
            val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            }
            val currentMode = activeDisplay?.mode ?: return
            val bestMode = activeDisplay.supportedModes
                .filter {
                    it.physicalWidth == currentMode.physicalWidth &&
                        it.physicalHeight == currentMode.physicalHeight
                }
                .maxByOrNull { it.refreshRate }
            if (bestMode != null && bestMode.refreshRate > 60f) {
                val attrs = window.attributes
                attrs.preferredDisplayModeId = bestMode.modeId
                window.attributes = attrs
            }
        }
    }
}
