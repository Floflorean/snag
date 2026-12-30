package com.floflorean.snag.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GifBox
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.floflorean.snag.data.DownloadHistoryItem
import com.floflorean.snag.data.DownloadJobState
import com.floflorean.snag.data.ExtractedPost
import com.floflorean.snag.data.MediaType
import com.floflorean.snag.data.Platform
import com.floflorean.snag.data.RemoteMediaItem
import com.floflorean.snag.engine.UrlParser
import com.floflorean.snag.ui.SnagUiState
import com.floflorean.snag.ui.components.rememberAppHaptics
import com.floflorean.snag.ui.components.tactileScale
import com.floflorean.snag.ui.theme.SnagTheme
import com.floflorean.snag.ui.theme.SnagType
import kotlin.math.roundToInt

@Composable
fun DownloadScreen(
    uiState: SnagUiState,
    onUrlChange: (String) -> Unit,
    onPasteAndFetch: () -> Unit,
    onSubmitUrl: (String) -> Unit,
    onToggleSelectItem: (String) -> Unit,
    onDownloadSelected: () -> Unit,
    onConfirmGifChoice: (Boolean) -> Unit,
    onCancelJob: () -> Unit,
    onResetJob: () -> Unit,
    onInstagramSignIn: () -> Unit,
    onOpenMedia: (DownloadHistoryItem) -> Unit,
    onShareMedia: (List<DownloadHistoryItem>) -> Unit,
    onSeeAllHistory: () -> Unit,
    bottomContentPadding: Dp
) {
    val colors = SnagTheme.colors
    val haptics = rememberAppHaptics()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 16.dp,
            bottom = bottomContentPadding
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Borderless tonal URL input card
        item(key = "url_card") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (colors.isDark) colors.surfaceCard else colors.surfaceCard)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surfaceHigh)
                        .padding(start = 14.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (uiState.urlInput.isEmpty()) {
                            Text(
                                text = "Paste X or Instagram link",
                                color = colors.textTertiary,
                                style = SnagType.Body,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = uiState.urlInput,
                            onValueChange = onUrlChange,
                            singleLine = true,
                            textStyle = SnagType.Body.copy(color = colors.textPrimary),
                            cursorBrush = SolidColor(colors.accent),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Go
                            ),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    haptics.confirm()
                                    onSubmitUrl(uiState.urlInput)
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (uiState.urlInput.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable {
                                    haptics.tick()
                                    onUrlChange("")
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear URL",
                                tint = colors.textTertiary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(CircleShape)
                                .background(if (colors.isDark) colors.surfaceCard else colors.surfaceCard)
                                .clickable {
                                    haptics.tick()
                                    onPasteAndFetch()
                                }
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentPaste,
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "Paste",
                                    color = colors.textPrimary,
                                    style = SnagType.Caption.copy(fontWeight = FontWeight.SemiBold)
                                )
                            }
                        }
                    }
                }

                val ctaEnabled = uiState.urlInput.isNotBlank() &&
                    uiState.jobState !is DownloadJobState.Resolving &&
                    uiState.jobState !is DownloadJobState.Downloading
                val ctaInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .tactileScale(ctaInteraction, pressedScale = 0.97f)
                        .clip(CircleShape)
                        .background(
                            if (ctaEnabled) colors.accentSolid else colors.surfaceHigh
                        )
                        .clickable(
                            enabled = ctaEnabled,
                            interactionSource = ctaInteraction,
                            indication = null
                        ) {
                            haptics.confirm()
                            onSubmitUrl(uiState.urlInput)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            tint = if (ctaEnabled) colors.onAccentSolid else colors.textTertiary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Download Media",
                            color = if (ctaEnabled) colors.onAccentSolid else colors.textTertiary,
                            style = SnagType.SectionTitle
                        )
                    }
                }
            }
        }

        // Active job state card
        if (uiState.jobState !is DownloadJobState.Idle) {
            item(key = "active_job") {
                AnimatedContent(
                    targetState = uiState.jobState,
                    transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) },
                    label = "jobStateTransition"
                ) { job ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(colors.surfaceCard)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        when (job) {
                            is DownloadJobState.Resolving -> ResolvingCardContent(platform = job.platform)
                            is DownloadJobState.Ready -> {
                                MediaSelectionContent(
                                    items = job.post.items,
                                    selectedIds = job.selectedIds,
                                    onToggleItem = onToggleSelectItem,
                                    onDownloadSelected = onDownloadSelected
                                )
                            }
                            is DownloadJobState.ConfirmGif -> {
                                ConfirmGifCardContent(
                                    post = job.post,
                                    selectedIds = job.selectedIds,
                                    onSaveAsMp4 = { onConfirmGifChoice(false) },
                                    onConvertToGif = { onConfirmGifChoice(true) }
                                )
                            }
                            is DownloadJobState.Downloading -> DownloadingCardContent(
                                job = job,
                                onCancel = onCancelJob
                            )
                            is DownloadJobState.Completed -> CompletedCardContent(
                                items = job.items,
                                errors = job.errors,
                                onOpen = { job.items.firstOrNull()?.let(onOpenMedia) },
                                onShare = { onShareMedia(job.items) },
                                onDone = onResetJob
                            )
                            is DownloadJobState.NeedsLogin -> NeedsLoginCardContent(
                                message = job.message,
                                onSignIn = onInstagramSignIn,
                                onDismiss = onResetJob
                            )
                            is DownloadJobState.Failed -> FailedCardContent(
                                message = job.message,
                                retryable = job.retryable,
                                onRetry = { onSubmitUrl(uiState.urlInput) },
                                onDismiss = onResetJob
                            )
                            is DownloadJobState.Idle -> Unit
                        }
                    }
                }
            }
        }

        // Recent downloads OR quiet Share Sheet cue
        val recent = uiState.history.take(5)
        if (recent.isNotEmpty()) {
            item(key = "recent_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Recent",
                        color = colors.textSecondary,
                        style = SnagType.Caption.copy(fontWeight = FontWeight.SemiBold)
                    )
                    if (uiState.history.size > 5) {
                        Text(
                            text = "See all",
                            color = colors.accent,
                            style = SnagType.Caption.copy(fontWeight = FontWeight.SemiBold),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    haptics.tick()
                                    onSeeAllHistory()
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            item(key = "recent_group") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.surfaceCard)
                ) {
                    recent.forEachIndexed { idx, item ->
                        HistoryRow(
                            item = item,
                            onOpen = { onOpenMedia(item) },
                            onShare = { onShareMedia(listOf(item)) }
                        )
                        if (idx < recent.lastIndex) {
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = colors.divider,
                                modifier = Modifier.padding(start = 66.dp)
                            )
                        }
                    }
                }
            }
        } else if (uiState.jobState is DownloadJobState.Idle) {
            item(key = "share_hint") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(colors.surfaceCard)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PlatformBadgePill(label = "X", accent = true)
                        PlatformBadgePill(label = "IG", accent = false)
                    }
                    Text(
                        text = "Share straight from X or Instagram",
                        color = colors.textPrimary,
                        style = SnagType.SectionTitle
                    )
                    Text(
                        text = "Tap Share on any post, reel, GIF, or photo, then choose Download with Snag to save it instantly to your gallery.",
                        color = colors.textSecondary,
                        style = SnagType.Body
                    )
                }
            }
        }
    }
}

@Composable
fun PlatformBadgePill(label: String, accent: Boolean, modifier: Modifier = Modifier) {
    val colors = SnagTheme.colors
    Box(
        modifier = modifier
            .height(26.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (accent) colors.accentSoft else colors.neutralBadgeBg)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (accent) colors.accentOnSoft else colors.neutralBadgeFg,
            style = SnagType.Micro.copy(fontWeight = FontWeight.Bold)
        )
    }
}

@Composable
fun ResolvingCardContent(platform: Platform?) {
    val colors = SnagTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CircularProgressIndicator(
            color = colors.accent,
            modifier = Modifier.size(22.dp),
            strokeWidth = 2.5.dp
        )
        Column {
            Text(
                text = when (platform) {
                    Platform.TWITTER -> "Fetching X media..."
                    Platform.INSTAGRAM -> "Fetching Instagram media..."
                    null -> "Resolving link..."
                },
                color = colors.textPrimary,
                style = SnagType.RowTitle
            )
            Text(
                text = "Finding highest quality stream",
                color = colors.textSecondary,
                style = SnagType.Caption
            )
        }
    }
}

@Composable
fun DownloadingCardContent(
    job: DownloadJobState.Downloading,
    onCancel: () -> Unit
) {
    val colors = SnagTheme.colors
    val haptics = rememberAppHaptics()
    val percent = (job.overallProgress * 100f).roundToInt().coerceIn(0, 100)
    val subtitle = buildString {
        if (job.totalCount > 1) {
            append("${job.currentIndex + 1} of ${job.totalCount}")
        } else {
            append(job.post.platform.displayName)
        }
        if (job.totalBytes > 0L) {
            append(" · ")
            append(UrlParser.formatBytes(job.bytesRead))
            append(" / ")
            append(UrlParser.formatBytes(job.totalBytes))
        } else if (job.bytesRead > 0L) {
            append(" · ")
            append(UrlParser.formatBytes(job.bytesRead))
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${job.statusLabel ?: "Downloading"} · $percent%",
                    color = colors.textPrimary,
                    style = SnagType.SectionTitle.copy(fontFeatureSettings = "tnum")
                )
                Text(
                    text = subtitle,
                    color = colors.textSecondary,
                    style = SnagType.Caption
                )
            }
            Box(
                modifier = Modifier
                    .height(32.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceHigh)
                    .clickable {
                        haptics.tick()
                        onCancel()
                    }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Cancel",
                    color = colors.textSecondary,
                    style = SnagType.Caption.copy(fontWeight = FontWeight.Medium)
                )
            }
        }
        LinearProgressIndicator(
            progress = { job.overallProgress.coerceIn(0f, 1f) },
            color = colors.accentSolid,
            trackColor = colors.surfaceHigh,
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
        )
    }
}

@Composable
fun MediaSelectionContent(
    items: List<RemoteMediaItem>,
    selectedIds: Set<String>,
    onToggleItem: (String) -> Unit,
    onDownloadSelected: () -> Unit
) {
    val colors = SnagTheme.colors
    val haptics = rememberAppHaptics()

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(colors.surfaceHigh)
        ) {
            items.forEachIndexed { idx, item ->
                val selected = item.id in selectedIds
                val meta = buildList {
                    add(item.type.label)
                    if (item.width != null && item.height != null && item.width > 0 && item.height > 0) {
                        add("${item.width}×${item.height}")
                    }
                    if (item.durationMs != null && item.durationMs > 0L) {
                        add(UrlParser.formatDuration(item.durationMs))
                    }
                }.joinToString(" · ")

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            haptics.tick()
                            onToggleItem(item.id)
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) colors.accentSoft else colors.surfaceCard),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = when (item.type) {
                                MediaType.VIDEO -> Icons.Rounded.PlayArrow
                                MediaType.GIF -> Icons.Rounded.GifBox
                                MediaType.PHOTO -> Icons.Rounded.Image
                            },
                            contentDescription = null,
                            tint = if (selected) colors.accent else colors.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (items.size > 1) "${item.type.label} ${idx + 1}" else item.type.label,
                            color = colors.textPrimary,
                            style = SnagType.RowTitle
                        )
                        Text(
                            text = meta,
                            color = colors.textSecondary,
                            style = SnagType.Caption
                        )
                    }
                    Icon(
                        imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (selected) colors.accent else colors.textTertiary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                if (idx < items.lastIndex) {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = colors.divider,
                        modifier = Modifier.padding(start = 60.dp)
                    )
                }
            }
        }

        val count = selectedIds.size
        val ctaInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .tactileScale(ctaInteraction, 0.97f)
                .clip(CircleShape)
                .background(if (count > 0) colors.accentSolid else colors.surfaceHigh)
                .clickable(
                    enabled = count > 0,
                    interactionSource = ctaInteraction,
                    indication = null
                ) {
                    haptics.confirm()
                    onDownloadSelected()
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (count <= 1) "Download" else "Download $count items",
                color = if (count > 0) colors.onAccentSolid else colors.textTertiary,
                style = SnagType.SectionTitle
            )
        }
    }
}

@Composable
fun CompletedCardContent(
    items: List<DownloadHistoryItem>,
    errors: List<String>,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onDone: (() -> Unit)? = null
) {
    val colors = SnagTheme.colors
    val haptics = rememberAppHaptics()
    val totalBytes = items.sumOf { it.sizeBytes }
    val first = items.firstOrNull()
    val title = if (items.size == 1 && first != null) {
        "Saved ${first.mediaType.label.lowercase()}"
    } else {
        "Saved ${items.size} items"
    }
    val sub = buildString {
        append(UrlParser.formatBytes(totalBytes))
        if (first != null) {
            append(" · ")
            append(first.locationLabel)
        }
        if (errors.isNotEmpty()) {
            append(" · ${errors.size} skipped")
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = colors.textPrimary,
                    style = SnagType.SectionTitle
                )
                Text(
                    text = sub,
                    color = colors.textSecondary,
                    style = SnagType.Caption
                )
            }
        }

        if (errors.isNotEmpty()) {
            Text(
                text = errors.first(),
                color = colors.amber,
                style = SnagType.Caption
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val openInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .tactileScale(openInteraction, 0.96f)
                    .clip(CircleShape)
                    .background(colors.surfaceHigh)
                    .clickable(interactionSource = openInteraction, indication = null) {
                        haptics.tick()
                        onOpen()
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Open",
                    color = colors.textPrimary,
                    style = SnagType.RowTitle.copy(fontWeight = FontWeight.SemiBold)
                )
            }

            val shareInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .tactileScale(shareInteraction, 0.96f)
                    .clip(CircleShape)
                    .background(colors.accentSolid)
                    .clickable(interactionSource = shareInteraction, indication = null) {
                        haptics.confirm()
                        onShare()
                    },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = null,
                        tint = colors.onAccentSolid,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Share",
                        color = colors.onAccentSolid,
                        style = SnagType.RowTitle.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }
        }

        if (onDone != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .clip(CircleShape)
                    .clickable {
                        haptics.tick()
                        onDone()
                    }
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "Done",
                    color = colors.textSecondary,
                    style = SnagType.Caption.copy(fontWeight = FontWeight.Medium)
                )
            }
        }
    }
}

@Composable
fun ConfirmGifCardContent(
    post: ExtractedPost,
    selectedIds: Set<String>,
    onSaveAsMp4: () -> Unit,
    onConvertToGif: () -> Unit
) {
    val colors = SnagTheme.colors
    val haptics = rememberAppHaptics()
    val videoItems = post.items.filter {
        it.id in selectedIds && (it.type == MediaType.VIDEO || it.type == MediaType.GIF)
    }
    val durationMs = videoItems.firstOrNull()?.durationMs
    val subtitle = buildString {
        if (durationMs != null && durationMs > 0L) {
            append(UrlParser.formatDuration(durationMs))
            append(" · ")
        }
        append("Convert to looping .gif or save as MP4")
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Is this a GIF?",
                color = colors.textPrimary,
                style = SnagType.SectionTitle
            )
            Text(
                text = subtitle,
                color = colors.textSecondary,
                style = SnagType.Caption
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val mp4Interaction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .tactileScale(mp4Interaction, 0.96f)
                    .clip(CircleShape)
                    .background(colors.surfaceHigh)
                    .clickable(interactionSource = mp4Interaction, indication = null) {
                        haptics.tick()
                        onSaveAsMp4()
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No, MP4",
                    color = colors.textPrimary,
                    style = SnagType.RowTitle.copy(fontWeight = FontWeight.SemiBold)
                )
            }

            val gifInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .tactileScale(gifInteraction, 0.96f)
                    .clip(CircleShape)
                    .background(colors.accentSolid)
                    .clickable(interactionSource = gifInteraction, indication = null) {
                        haptics.confirm()
                        onConvertToGif()
                    },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GifBox,
                        contentDescription = null,
                        tint = colors.onAccentSolid,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Yes, GIF",
                        color = colors.onAccentSolid,
                        style = SnagType.RowTitle.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }
        }
    }
}

@Composable
fun NeedsLoginCardContent(
    message: String,
    onSignIn: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = SnagTheme.colors
    val haptics = rememberAppHaptics()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.LockOpen,
                contentDescription = null,
                tint = colors.amber,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Instagram sign-in needed",
                    color = colors.textPrimary,
                    style = SnagType.SectionTitle
                )
                Text(
                    text = message,
                    color = colors.textSecondary,
                    style = SnagType.Body
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceHigh)
                    .clickable {
                        haptics.tick()
                        onDismiss()
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("Dismiss", color = colors.textPrimary, style = SnagType.RowTitle)
            }
            Box(
                modifier = Modifier
                    .weight(1.4f)
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(colors.accentSolid)
                    .clickable {
                        haptics.confirm()
                        onSignIn()
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Sign in to Instagram",
                    color = colors.onAccentSolid,
                    style = SnagType.RowTitle.copy(fontWeight = FontWeight.SemiBold)
                )
            }
        }
    }
}

@Composable
fun FailedCardContent(
    message: String,
    retryable: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = SnagTheme.colors
    val haptics = rememberAppHaptics()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = colors.coral,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(20.dp)
            )
            Text(
                text = message,
                color = colors.textPrimary,
                style = SnagType.Body,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceHigh)
                    .clickable {
                        haptics.tick()
                        onDismiss()
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("Close", color = colors.textPrimary, style = SnagType.RowTitle)
            }
            if (retryable) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(CircleShape)
                        .background(colors.accentSolid)
                        .clickable {
                            haptics.confirm()
                            onRetry()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Retry",
                        color = colors.onAccentSolid,
                        style = SnagType.RowTitle.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }
        }
    }
}
