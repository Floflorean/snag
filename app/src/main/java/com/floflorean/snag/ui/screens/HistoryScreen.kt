package com.floflorean.snag.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.floflorean.snag.data.DownloadHistoryItem
import com.floflorean.snag.data.HistoryFilter
import com.floflorean.snag.data.Platform
import com.floflorean.snag.engine.UrlParser
import com.floflorean.snag.ui.SnagUiState
import com.floflorean.snag.ui.components.rememberAppHaptics
import com.floflorean.snag.ui.theme.SnagTheme
import com.floflorean.snag.ui.theme.SnagType

@Composable
fun HistoryScreen(
    uiState: SnagUiState,
    onSelectFilter: (HistoryFilter) -> Unit,
    onOpenItem: (DownloadHistoryItem) -> Unit,
    onShareItem: (DownloadHistoryItem) -> Unit,
    onDeleteItem: (DownloadHistoryItem) -> Unit,
    bottomContentPadding: Dp
) {
    val colors = SnagTheme.colors
    val haptics = rememberAppHaptics()

    val filtered = remember(uiState.history, uiState.historyFilter) {
        when (uiState.historyFilter) {
            HistoryFilter.ALL -> uiState.history
            HistoryFilter.TWITTER -> uiState.history.filter { it.platform == Platform.TWITTER }
            HistoryFilter.INSTAGRAM -> uiState.history.filter { it.platform == Platform.INSTAGRAM }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 14.dp,
            bottom = bottomContentPadding
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "filter_pills") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(HistoryFilter.entries, key = { it.name }) { filter ->
                    val active = uiState.historyFilter == filter
                    Box(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(CircleShape)
                            .background(if (active) colors.accentSolid else colors.surfaceCard)
                            .clickable {
                                haptics.tick()
                                onSelectFilter(filter)
                            }
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = filter.label,
                            color = if (active) colors.onAccentSolid else colors.textSecondary,
                            style = SnagType.Caption.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item(key = "empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 64.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = colors.textTertiary,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = if (uiState.history.isEmpty()) "No downloads yet" else "No matching downloads",
                        color = colors.textPrimary,
                        style = SnagType.SectionTitle
                    )
                    Text(
                        text = "Shared X and Instagram media will show up here.",
                        color = colors.textSecondary,
                        style = SnagType.Body
                    )
                }
            }
        } else {
            item(key = "history_group") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.surfaceCard)
                ) {
                    filtered.forEachIndexed { idx, item ->
                        HistoryRow(
                            item = item,
                            onOpen = { onOpenItem(item) },
                            onShare = { onShareItem(item) },
                            onDelete = { onDeleteItem(item) }
                        )
                        if (idx < filtered.lastIndex) {
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = colors.divider,
                                modifier = Modifier.padding(start = 66.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HistoryRow(
    item: DownloadHistoryItem,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onDelete: (() -> Unit)? = null
) {
    val colors = SnagTheme.colors
    val haptics = rememberAppHaptics()

    val title = item.authorHandle?.let { "@$it" } ?: item.fileName
    val subtitle = buildString {
        append(item.mediaType.label)
        append(" · ")
        append(UrlParser.formatBytes(item.sizeBytes))
        append(" · ")
        append(item.locationLabel)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                haptics.tick()
                onOpen()
            }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlatformBadgePill(
            label = item.platform.badge,
            accent = item.platform == Platform.TWITTER,
            modifier = Modifier.width(38.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = colors.textPrimary,
                style = SnagType.RowTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = colors.textSecondary,
                style = SnagType.Caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .clickable {
                    haptics.tick()
                    onShare()
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Share,
                contentDescription = "Share",
                tint = colors.textSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
        if (onDelete != null) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable {
                        haptics.tick()
                        onDelete()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Remove",
                    tint = colors.textTertiary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
